package org.uygar.postit.assistant;

import org.uygar.postit.integrations.ai.OllamaClient;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.Comparator;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

/**
 * Assistente › Testo da un'immagine: the text of a photo or a screenshot (JPG, PNG, WebP), read by a small vision
 * model in Ollama on this PC. The phone sends its photo here ({@code /api/ai/ocr}): Ollama is only called by the PC.
 * <p>
 * The model is {@code qwen2.5vl:3b}, or the one in the OCR_MODEL environment variable. Images are made at most
 * {@link #MAX_SIDE} px on the longest side first: without a graphics card a big image is very slow.
 */
public final class ImageText {

    public static final String DEFAULT_MODEL = "qwen2.5vl:3b";
    public static final String DEFAULT_PROMPT =
            "Extract all text from this image exactly as written. Preserve line breaks. Output only the text, no commentary.";
    /**
     * Longest side sent to the model. Measured on this PC without a graphics card (qwen2.5vl:3b, model loaded):
     * 800 px 58 s, 1024 px 114 s, 1200 px 174 s, same text read; 1600 px would take over 5 minutes.
     * The OCR_MAX_SIDE environment variable changes it.
     */
    public static final int MAX_SIDE = intEnv("OCR_MAX_SIDE", 1024, 320, 4000);
    public static final Duration TIMEOUT = Duration.ofSeconds(300);
    /** Bigger files are refused before reading them. */
    public static final int MAX_BYTES = 25 * 1024 * 1024;

    private final OllamaClient ollama;

    public ImageText(OllamaClient ollama) {
        this.ollama = ollama;
    }

    private static int intEnv(String name, int fallback, int min, int max) {
        try {
            return Math.max(min, Math.min(max, Integer.parseInt(System.getenv(name).strip())));
        } catch (Exception e) {
            return fallback;
        }
    }

    public static String model() {
        String model = System.getenv("OCR_MODEL");
        return model == null || model.isBlank() ? DEFAULT_MODEL : model.strip();
    }

    /**
     * The text in the image. {@code instruction}, when not blank, replaces the default request
     * (e.g. "come tabella markdown", "le voci dello scontrino in JSON"). Null when stopped.
     */
    public String read(byte[] image, String instruction, BooleanSupplier cancelled) throws IOException, InterruptedException {
        String prompt = instruction == null || instruction.isBlank() ? DEFAULT_PROMPT : instruction.strip();
        String base64 = Base64.getEncoder().encodeToString(prepare(image));
        String text = ollama.chatImage(model(), prompt, base64, TIMEOUT, "5m", cancelled);
        return text == null ? null : text.strip();
    }

    /** "JPG", "PNG", "WebP" from the first bytes, null for anything else. */
    public static String format(byte[] image) {
        if (image == null || image.length < 12) return null;
        if ((image[0] & 0xFF) == 0xFF && (image[1] & 0xFF) == 0xD8 && (image[2] & 0xFF) == 0xFF) return "JPG";
        if ((image[0] & 0xFF) == 0x89 && image[1] == 'P' && image[2] == 'N' && image[3] == 'G') return "PNG";
        if (image[0] == 'R' && image[1] == 'I' && image[2] == 'F' && image[3] == 'F'
                && image[8] == 'W' && image[9] == 'E' && image[10] == 'B' && image[11] == 'P') return "WebP";
        return null;
    }

    /**
     * The image as it goes to the model: checked, and made smaller when its longest side is over {@link #MAX_SIDE} px.
     * A small JPG or PNG goes as it is.
     */
    public static byte[] prepare(byte[] image) throws IOException {
        if (image == null || image.length == 0) throw new IOException("L'immagine è vuota.");
        if (image.length > MAX_BYTES) throw new IOException("L'immagine è troppo grande (più di 25 MB).");
        String format = format(image);
        if (format == null) throw new IOException("Formato non supportato: usa un'immagine JPG, PNG o WebP.");
        if (format.equals("WebP")) return webp(image);
        BufferedImage picture = ImageIO.read(new ByteArrayInputStream(image));
        if (picture == null) throw new IOException("Non riesco a leggere l'immagine (" + format + " rovinato?).");
        if (Math.max(picture.getWidth(), picture.getHeight()) <= MAX_SIDE) return image;
        return jpeg(scaled(picture));
    }

    /** The image from a JavaFX picture (pasted from the clipboard), as PNG, made smaller when needed. */
    public static byte[] fromFx(javafx.scene.image.Image fx) throws IOException {
        int w = (int) fx.getWidth(), h = (int) fx.getHeight();
        if (w <= 0 || h <= 0 || fx.getPixelReader() == null) throw new IOException("L'immagine negli appunti è vuota.");
        BufferedImage picture = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        int[] row = new int[w];
        for (int y = 0; y < h; y++) {
            fx.getPixelReader().getPixels(0, y, w, 1, javafx.scene.image.PixelFormat.getIntArgbInstance(), row, 0, w);
            picture.setRGB(0, y, w, 1, row, 0, w);
        }
        if (Math.max(w, h) > MAX_SIDE) return jpeg(scaled(picture));
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(picture, "png", png);
        return png.toByteArray();
    }

    /** Longest side {@link #MAX_SIDE} px, on white (a transparent PNG would turn black in a JPG). */
    private static BufferedImage scaled(BufferedImage picture) {
        double factor = (double) MAX_SIDE / Math.max(picture.getWidth(), picture.getHeight());
        int w = Math.max(1, (int) Math.round(picture.getWidth() * Math.min(1, factor)));
        int h = Math.max(1, (int) Math.round(picture.getHeight() * Math.min(1, factor)));
        BufferedImage small = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = small.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setColor(java.awt.Color.WHITE);
        g.fillRect(0, 0, w, h);
        g.drawImage(picture, 0, 0, w, h, null);
        g.dispose();
        return small;
    }

    /** JPG at high quality: small, and the letters stay sharp. */
    private static byte[] jpeg(BufferedImage picture) throws IOException {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpg").next();
        ImageWriteParam param = writer.getDefaultWriteParam();
        param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        param.setCompressionQuality(0.92f);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ImageOutputStream stream = ImageIO.createImageOutputStream(out)) {
            writer.setOutput(stream);
            writer.write(null, new IIOImage(picture, null, null), param);
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
    }

    /**
     * Java can't read WebP: ffmpeg (when installed) makes it a PNG of at most {@link #MAX_SIDE} px;
     * without ffmpeg the WebP goes as it is (Ollama reads it, only slower when it is big).
     */
    private static byte[] webp(byte[] image) {
        Path dir = null;
        try {
            dir = Files.createTempDirectory("post-manager-ocr");
            Path in = dir.resolve("in.webp"), out = dir.resolve("out.png");
            Files.write(in, image);
            Process ffmpeg = new ProcessBuilder("ffmpeg", "-v", "error", "-y", "-i", in.toString(),
                    "-vf", "scale='if(gt(iw,ih),min(" + MAX_SIDE + ",iw),-2)':'if(gt(iw,ih),-2,min(" + MAX_SIDE + ",ih))'",
                    "-frames:v", "1", out.toString())
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            if (ffmpeg.waitFor(30, TimeUnit.SECONDS) && ffmpeg.exitValue() == 0 && Files.size(out) > 0)
                return Files.readAllBytes(out);
            ffmpeg.destroyForcibly();
        } catch (Exception ignored) {
            // no ffmpeg: the WebP as it is
        } finally {
            if (dir != null) try (Stream<Path> files = Files.walk(dir)) {
                files.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            } catch (IOException ignored) {
            }
        }
        return image;
    }
}
