package org.uygar.postit.assistant;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.uygar.postit.system.AppPaths;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteOrder;
import java.nio.MappedByteBuffer;
import java.nio.ShortBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

/**
 * The marxist.com articles cut into passages, each with its vector (made on Colab with Qwen3-Embedding-0.6B).
 * Files in {@code <data>/marxist-ai/}:
 * <ul>
 *   <li>{@code embeddings.npy}: float16 matrix, one normalized row per passage (memory-mapped, not loaded in the heap)</li>
 *   <li>{@code passaggi.jsonl}: one JSON per line, same order (title, url, date, author, text...)</li>
 *   <li>{@code info.json}: the instruction the questions need before being turned into vectors</li>
 * </ul>
 * The search compares the question with every passage (about 150k): a fraction of a second.
 */
public final class MarxistIndex {

    public static final String DEFAULT_EMBEDDING_MODEL = "qwen3-embedding:0.6b";
    public static final String DEFAULT_QUERY_PREFIX =
            "Instruct: Given a question, retrieve passages from marxist.com articles that answer it\nQuery: ";

    public static Path folder() {
        return AppPaths.dataDir().resolve("marxist-ai");
    }

    /** One passage found by the search. */
    public static final class Passage {
        public final int row;
        public final float score;
        public final String title, url, date, author, text;

        Passage(int row, float score, JsonObject json) {
            this.row = row;
            this.score = score;
            // A chapter of a book is called "Book › Chapter": "Introduction" alone says nothing
            String book = str(json, "book"), chapter = str(json, "title");
            this.title = book.isBlank() || chapter.startsWith(book) ? chapter : book + " › " + chapter;
            this.url = str(json, "url");
            this.date = str(json, "date");
            this.author = str(json, "author");
            this.text = str(json, "text");
        }

        private static String str(JsonObject json, String key) {
            return json.has(key) && !json.get(key).isJsonNull() ? json.get(key).getAsString() : "";
        }
    }

    private static final float[] HALF = new float[65536];

    static {
        for (int i = 0; i < HALF.length; i++) HALF[i] = halfToFloat((short) i);
    }

    private final ShortBuffer vectors;
    private final int rows, dim;
    private final long[] lineStarts;
    private final Path passages;
    private final String queryPrefix, embeddingModel;

    private MarxistIndex(Path dir) throws IOException {
        Path npy = dir.resolve("embeddings.npy");
        passages = dir.resolve("passaggi.jsonl");
        JsonObject info = Files.exists(dir.resolve("info.json"))
                ? JsonParser.parseString(Files.readString(dir.resolve("info.json"))).getAsJsonObject() : new JsonObject();
        queryPrefix = info.has("query_prefix") ? info.get("query_prefix").getAsString() : DEFAULT_QUERY_PREFIX;
        embeddingModel = info.has("ollama_model") ? info.get("ollama_model").getAsString() : DEFAULT_EMBEDDING_MODEL;

        try (RandomAccessFile file = new RandomAccessFile(npy.toFile(), "r"); FileChannel channel = file.getChannel()) {
            byte[] magic = new byte[8];
            file.readFully(magic);
            if (magic[0] != (byte) 0x93 || !new String(magic, 1, 5, StandardCharsets.US_ASCII).equals("NUMPY"))
                throw new IOException(npy + " non è un file .npy");
            int headerLength;
            if (magic[6] == 1) headerLength = Short.toUnsignedInt(Short.reverseBytes(file.readShort()));
            else headerLength = Integer.reverseBytes(file.readInt());
            byte[] header = new byte[headerLength];
            file.readFully(header);
            String text = new String(header, StandardCharsets.ISO_8859_1);
            if (!text.contains("'<f2'") || text.contains("'fortran_order': True"))
                throw new IOException("embeddings.npy deve essere float16 (riga per riga): " + text.strip());
            Matcher shape = Pattern.compile("'shape':\\s*\\((\\d+),\\s*(\\d+)\\)").matcher(text);
            if (!shape.find()) throw new IOException("Forma non trovata in " + text.strip());
            rows = Integer.parseInt(shape.group(1));
            dim = Integer.parseInt(shape.group(2));
            long start = file.getFilePointer();
            MappedByteBuffer map = channel.map(FileChannel.MapMode.READ_ONLY, start, (long) rows * dim * 2);
            vectors = map.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        }

        lineStarts = new long[rows];
        int line = 0;
        try (var in = new java.io.BufferedInputStream(Files.newInputStream(passages), 1 << 20)) {
            long position = 0;
            boolean atStart = true;
            int b;
            while ((b = in.read()) != -1) {
                if (atStart) {
                    if (line == rows) throw new IOException("passaggi.jsonl ha più righe dei vettori (" + rows + ")");
                    lineStarts[line++] = position;
                    atStart = false;
                }
                if (b == '\n') atStart = true;
                position++;
            }
        }
        if (line != rows)
            throw new IOException("passaggi.jsonl ha " + line + " righe ma i vettori sono " + rows);
    }

    private static volatile MarxistIndex loaded;

    /** The index, loaded on first use; empty when its files are not in {@link #folder()}. */
    public static synchronized Optional<MarxistIndex> get() throws IOException {
        if (loaded == null && isInstalled()) loaded = new MarxistIndex(folder());
        return Optional.ofNullable(loaded);
    }

    public static boolean isInstalled() {
        Path dir = folder();
        return Files.isRegularFile(dir.resolve("embeddings.npy")) && Files.isRegularFile(dir.resolve("passaggi.jsonl"));
    }

    public int size() {
        return rows;
    }

    public String queryPrefix() {
        return queryPrefix;
    }

    public String embeddingModel() {
        return embeddingModel;
    }

    /**
     * The passages closest to the question vector, at most {@code perArticle} from the same article,
     * from at most {@code articles} different articles.
     */
    public List<Passage> search(float[] query, int articles, int perArticle) throws IOException {
        if (query.length != dim) throw new IOException("Il vettore della domanda ha " + query.length + " numeri, l'indice " + dim);
        float[] q = normalize(query);
        float[] scores = new float[rows];
        int blocks = Math.max(1, Runtime.getRuntime().availableProcessors());
        int perBlock = (rows + blocks - 1) / blocks;
        IntStream.range(0, blocks).parallel().forEach(block -> {
            ShortBuffer view = vectors.duplicate();
            int end = Math.min(rows, (block + 1) * perBlock);
            for (int r = block * perBlock; r < end; r++) {
                int base = r * dim;
                float sum = 0;
                for (int d = 0; d < dim; d++) sum += HALF[view.get(base + d) & 0xFFFF] * q[d];
                scores[r] = sum;
            }
        });

        // The best few hundred, then grouped by article
        int candidates = Math.min(rows, articles * perArticle * 20);
        PriorityQueue<Integer> best = new PriorityQueue<>(Comparator.comparingDouble(r -> scores[r]));
        for (int r = 0; r < rows; r++) {
            if (best.size() < candidates) best.add(r);
            else if (scores[r] > scores[best.peek()]) {
                best.poll();
                best.add(r);
            }
        }
        List<Integer> ordered = new ArrayList<>(best);
        ordered.sort((a, b) -> Float.compare(scores[b], scores[a]));

        Map<String, Integer> perUrl = new HashMap<>();
        List<Passage> found = new ArrayList<>();
        for (int r : ordered) {
            Passage passage = new Passage(r, scores[r], readLine(r));
            String key = passage.url.isEmpty() ? passage.title : passage.url;
            int already = perUrl.getOrDefault(key, 0);
            if (already >= perArticle) continue;
            if (already == 0 && perUrl.size() >= articles) continue;
            perUrl.put(key, already + 1);
            found.add(passage);
            if (perUrl.size() >= articles && perUrl.values().stream().allMatch(n -> n >= perArticle)) break;
        }
        return found;
    }

    private JsonObject readLine(int row) throws IOException {
        try (RandomAccessFile file = new RandomAccessFile(passages.toFile(), "r")) {
            long start = lineStarts[row];
            long end = row + 1 < rows ? lineStarts[row + 1] : file.length();
            byte[] bytes = new byte[(int) (end - start)];
            file.seek(start);
            file.readFully(bytes);
            return JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    static float[] normalize(float[] v) {
        double norm = 0;
        for (float x : v) norm += x * x;
        norm = Math.sqrt(norm);
        float[] out = new float[v.length];
        for (int i = 0; i < v.length; i++) out[i] = norm == 0 ? 0 : (float) (v[i] / norm);
        return out;
    }

    static float halfToFloat(short half) {
        int h = half & 0xFFFF;
        int sign = (h >>> 15) << 31;
        int exponent = (h >>> 10) & 0x1F;
        int mantissa = h & 0x3FF;
        if (exponent == 0) {
            if (mantissa == 0) return Float.intBitsToFloat(sign);
            float value = mantissa / 1024f * (float) Math.pow(2, -14);
            return sign != 0 ? -value : value;
        }
        if (exponent == 31) return Float.intBitsToFloat(sign | 0x7F800000 | (mantissa << 13));
        return Float.intBitsToFloat(sign | ((exponent - 15 + 127) << 23) | (mantissa << 13));
    }
}
