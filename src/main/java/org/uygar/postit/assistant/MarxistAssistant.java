package org.uygar.postit.assistant;

import org.uygar.postit.integrations.ai.OllamaClient;

import java.io.IOException;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Builds the prompts of the marxist.com assistant and runs them on a model in Ollama.
 * Two ways to bring in the knowledge of the site, to compare:
 * search in the articles (RAG: the best passages go in the prompt) and the model trained on the articles.
 */
public final class MarxistAssistant {

    /** The model trained on Colab (Qwen3-8B + LoRA on 3000 marxist.com articles), created in Ollama from the GGUF. */
    public static final String TRAINED_MODEL = "marxist-qwen3:8b";

    public enum Task {
        ANSWER("Rispondi a una domanda", "La tua domanda", 0.3),
        WRITE("Scrivi un articolo", "Titolo o argomento dell'articolo", 0.7),
        REWORK("Rielabora un testo", "Cosa fare col testo (es. \"rendilo più chiaro e aggiungi l'analisi di classe\")", 0.4),
        QUESTIONS("Fammi domande su un argomento", "L'argomento da approfondire", 0.6),
        LINK("Aggiungi link a un mio testo", "Facoltativo: su cosa mettere i link (es. \"solo sulla storia\")", 0),
        SUMMARY("Riassumi un post", "Facoltativo: su cosa concentrarsi (es. \"cosa devo ancora fare\")", 0.3),
        POST_ASK("Domande su un post", "La tua domanda sul post (es. \"cosa abbiamo deciso sul circolo?\")", 0.3),
        CHECK("Controlla un mio testo (errori e fonti)", "Facoltativo: cosa controllare (es. \"soprattutto le date\")", 0.2),
        IMAGE_TEXT("Testo da un'immagine (foto, screenshot)",
                "Facoltativo: un'istruzione diversa (es. \"come tabella markdown\", \"le voci dello scontrino in JSON\")", 0);

        public final String label, hint;

        /** Works on all the documents of a chosen post (the text is the name of the post). */
        public boolean onPost() {
            return this == SUMMARY || this == POST_ASK;
        }
        final double temperature;

        Task(String label, String hint, double temperature) {
            this.label = label;
            this.hint = hint;
            this.temperature = temperature;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    public enum Engine {
        RAG("Ricerca negli articoli + modello normale", true, false),
        PLAIN("Modello normale (senza ricerca)", false, false),
        TRAINED("Modello addestrato", false, true),
        TRAINED_RAG("Modello addestrato + ricerca negli articoli", true, true);

        public final String label;
        public final boolean search, trained;

        Engine(String label, boolean search, boolean trained) {
            this.label = label;
            this.search = search;
            this.trained = trained;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    private static final int PASSAGE_CHARS = 1200;

    private final OllamaClient ollama;

    public MarxistAssistant(OllamaClient ollama) {
        this.ollama = ollama;
    }

    public String modelOf(Engine engine) {
        return engine.trained ? TRAINED_MODEL : ollama.chatModel();
    }

    /** The text the passages are searched with. */
    public static String searchText(Task task, String request, String text) {
        if (task == Task.SUMMARY) return ((text == null ? "" : text) + " " + request).strip();
        if (task == Task.POST_ASK) return request.strip();
        if (task == Task.CHECK && text != null)
            return (request + "\n" + text.substring(0, Math.min(text.length(), 1500))).strip();
        if (task == Task.REWORK && text != null && !text.isBlank())
            return (request + "\n" + text.substring(0, Math.min(text.length(), 600))).strip();
        return request.strip();
    }

    /** The passages closest to the request (empty list when the index is not installed). */
    public List<MarxistIndex.Passage> search(Task task, String request, String text) throws IOException, InterruptedException {
        return search(task, request, text, 5, 1);
    }

    /** At most {@code perArticle} passages from each of at most {@code articles} articles. */
    public List<MarxistIndex.Passage> search(Task task, String request, String text, int articles, int perArticle)
            throws IOException, InterruptedException {
        var index = MarxistIndex.get();
        if (index.isEmpty()) return List.of();
        float[] query = ollama.embed(index.get().embeddingModel(),
                List.of(index.get().queryPrefix() + searchText(task, request, text))).get(0);
        return index.get().search(query, articles, perArticle);
    }

    /** The user's own documents for one request: the overview of every post and the closest passages. */
    public static final class Mine {
        public final String overview;
        public final List<MyDocumentsIndex.Passage> passages;

        public Mine(String overview, List<MyDocumentsIndex.Passage> passages) {
            this.overview = overview;
            this.passages = passages;
        }
    }

    /** The overview and the closest passages of the user's documents, brought up to date first. */
    public Mine mine(Task task, String request, String text, Consumer<String> progress) throws Exception {
        MyDocumentsIndex index = MyDocumentsIndex.get(ollama);
        index.update(progress);
        return new Mine(index.overview(), index.search(searchText(task, request, text), 4));
    }

    /** Runs one engine; {@code passages} is ignored by the engines that don't search, {@code mine} may be null. */
    public String run(Task task, Engine engine, String request, String text, List<MarxistIndex.Passage> passages,
                      Mine mine, String keepAlive, Consumer<String> onText, BooleanSupplier cancelled)
            throws IOException, InterruptedException {
        if (task.onPost()) {
            // the post's documents themselves: text holds the name of the post
            String content;
            try {
                content = MyDocumentsIndex.postContent(text, 12000);
            } catch (Exception e) {
                throw new IOException("Non riesco a leggere il post: " + e.getMessage(), e);
            }
            if (content.isBlank()) throw new IOException("Il post \"" + text + "\" non ha documenti");
            text = content;
            mine = null;
        }
        List<MarxistIndex.Passage> used = engine.search ? passages : List.of();
        String system = engine.trained && mine == null && !task.onPost() && task != Task.CHECK ? null : system(task, !used.isEmpty(), mine != null);
        String user = user(task, engine, request, text, used, mine);
        // 4096 tokens hold the 5 passages and the answer; the same size for every request keeps the model
        // in memory between one request and the next (a different size makes Ollama load it again)
        int context = user.length() / 3 + 2048 > 4096 + 2048 ? 8192 : 4096;
        return ollama.chatStream(modelOf(engine), system, user, task.temperature, context, keepAlive, onText, cancelled);
    }

    private static String system(Task task, boolean withPassages, boolean withMine) {
        String sources = withPassages
                ? " Base yourself on the numbered passages from marxist.com articles in the message and cite them like [1], [2]."
                + " If the passages don't cover something, say so instead of inventing facts."
                : "";
        if (withMine)
            sources += " The message also contains the user's own documents from their notes app (Post Manager): an overview of"
                    + " every post with the titles of its documents, and the most relevant passages marked [D1], [D2]."
                    + " Use them when the request is about the user's own work or notes, cite them like [D1], and never invent"
                    + " what is not in them.";
        String role = "You are an assistant for Marxist political education, close to the In Defence of Marxism website (marxist.com)."
                + sources + " Always write in the same language as the user's request.";
        switch (task) {
            case ANSWER:
                return role + " Start with a direct answer in a few sentences, then list the main points, each with its source.";
            case WRITE:
                return role + " Write a complete article in the style of marxist.com: a strong title, a clear argument, concrete facts, a conclusion that points to what is to be done.";
            case REWORK:
                return role + " Rework the user's text following their instruction. Keep its meaning and language; strengthen the analysis where the passages help.";
            case POST_ASK:
                return role + " Answer the user's question about one post of their notes app (Post Manager), using all its documents"
                        + " given in the message: say which document (by its title) each point comes from. If the documents don't"
                        + " answer it, say so clearly" + (withPassages ? "; the marxist.com passages are only for background." : ".")
                        + " Write in the language of the question.";
            case SUMMARY:
                return role + " Summarize one post of the user's notes app (Post Manager) from all its documents: first what the post"
                        + " is about in 2-3 sentences, then the key points of each document (one or two lines each), then what is still"
                        + " to do and the deadlines. Only what is in the documents. Write in Italian unless the user writes in another language.";
            case CHECK:
                return role + " Check the user's text; do not rewrite it. Answer in the language of the text, in three short sections:"
                        + " 1) Errori: spelling, grammar and wording mistakes, each as \"exact wrong words\" → correction (skip this if there are none)."
                        + " 2) Fatti da verificare: dates, names, numbers or events that are wrong or doubtful, saying why and citing the passage [n]"
                        + " that shows it; when the passages don't settle it, say it must be checked rather than guessing."
                        + " 3) Fonti: for the main claims of the text, which passage [n] supports it, so the user can add it as a source."
                        + " Quote the user's words exactly. Be brief.";
            case QUESTIONS:
            default:
                return role + " Ask the user 8 sharp questions on the topic for a study or discussion group, from basic to deep. After each, one short line saying where the answer can be found.";
        }
    }

    static String user(Task task, Engine engine, String request, String text, List<MarxistIndex.Passage> passages, Mine mine) {
        StringBuilder prompt = new StringBuilder();
        if (mine != null) {
            prompt.append("The user's own documents — overview of every post:\n").append(mine.overview.strip()).append("\n\n");
            for (int i = 0; i < mine.passages.size(); i++) {
                MyDocumentsIndex.Passage p = mine.passages.get(i);
                String body = p.text.length() > PASSAGE_CHARS ? p.text.substring(0, PASSAGE_CHARS) + "…" : p.text;
                prompt.append("[D").append(i + 1).append("] ").append(p.post).append(" › ").append(p.title).append('\n')
                        .append(body.strip()).append("\n\n");
            }
            prompt.append("---\n\n");
        }
        if (!passages.isEmpty()) {
            prompt.append("Passages from marxist.com:\n\n");
            for (int i = 0; i < passages.size(); i++) {
                MarxistIndex.Passage p = passages.get(i);
                String body = p.text.length() > PASSAGE_CHARS ? p.text.substring(0, PASSAGE_CHARS) + "…" : p.text;
                prompt.append('[').append(i + 1).append("] ").append(p.title);
                if (!p.date.isBlank()) prompt.append(" (").append(p.date).append(')');
                prompt.append('\n').append(body.strip()).append("\n\n");
            }
            prompt.append("---\n\n");
        }
        String req = request.strip();
        switch (task) {
            case WRITE:
                // The trained model learned exactly this request
                if (engine.trained) return prompt + "Write an article titled \"" + req + "\".";
                return prompt + "Write an article: " + req;
            case REWORK:
                return prompt + "Instruction: " + req + "\n\nText to rework:\n" + (text == null ? "" : text.strip());
            case QUESTIONS:
                return prompt + "Ask me 8 sharp questions to study this topic: " + req;
            case CHECK: {
                String body = text == null ? "" : text.strip();
                if (body.length() > 12000) body = body.substring(0, 12000) + " […tagliato]";
                return prompt + "Check this text of mine" + (req.isEmpty() ? "" : " (" + req + ")") + ":\n\n" + body;
            }
            case POST_ASK:
                return prompt + "The documents of my post:\n\n" + text + "\n---\n\nMy question about this post: " + req;
            case SUMMARY:
                return prompt + "Summarize this post" + (req.isEmpty() ? "" : ", focusing on: " + req) + ".\n\nIts documents:\n\n" + text;
            case ANSWER:
            default:
                return prompt + req;
        }
    }
}
