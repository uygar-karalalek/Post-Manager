package org.uygar.postit.assistant;

import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.uygar.postit.integrations.ai.OllamaClient;
import org.uygar.postit.system.AppPaths;
import org.uygar.postit.system.DesktopIntegration;
import org.uygar.postit.system.ThemeRegistry;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Servizi › Assistente marxist.com: answers, articles, reworked texts and study questions,
 * with the search in the marxist.com articles, the trained model, or both. "Confronta" runs all three
 * on the same request side by side, and keeps the result in {@code <data>/marxist-ai/confronti/}.
 */
public final class AssistantWindow {

    private static final String COMPARE = "Confronta tutti e tre";
    private static final String SEARCH_ONLY = "Solo ricerca negli articoli (subito, senza modello)";
    private static AssistantWindow open;

    private final Stage stage = new Stage();
    private final OllamaClient ollama;
    private final MarxistAssistant assistant;
    private final ComboBox<MarxistAssistant.Task> taskChoice = new ComboBox<>();
    private final ComboBox<String> engineChoice = new ComboBox<>();
    private final TextArea request = new TextArea(), text = new TextArea();
    private final Label textLabel = new Label("Testo da rielaborare");
    private final Button ask = new Button("Chiedi"), stop = new Button("Ferma");
    private final Label status = new Label();
    private final HBox outputs = new HBox(10);
    private final VBox sources = new VBox(4);
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private volatile boolean running;

    public static void show(Window owner, OllamaClient ollama) {
        if (open == null) open = new AssistantWindow(owner, ollama);
        open.stage.show();
        open.stage.toFront();
        open.request.requestFocus();
    }

    private AssistantWindow(Window owner, OllamaClient ollama) {
        this.ollama = ollama;
        this.assistant = new MarxistAssistant(ollama);

        Label title = new Label("Assistente marxist.com");
        title.getStyleClass().add("page-title");

        taskChoice.getItems().setAll(MarxistAssistant.Task.values());
        taskChoice.setValue(MarxistAssistant.Task.ANSWER);
        for (MarxistAssistant.Engine engine : MarxistAssistant.Engine.values()) engineChoice.getItems().add(engine.label);
        engineChoice.getItems().add(0, SEARCH_ONLY);
        engineChoice.getItems().add(COMPARE);
        engineChoice.setValue(COMPARE);
        HBox choices = new HBox(10, field("Compito", taskChoice), field("Con", engineChoice));

        request.setWrapText(true);
        request.setPrefRowCount(3);
        text.setWrapText(true);
        text.setPrefRowCount(6);
        text.setPromptText("Incolla qui il testo");
        taskChoice.valueProperty().addListener((obs, old, task) -> updateTask());
        updateTask();

        ask.getStyleClass().add("accent");
        ask.setDefaultButton(false);
        ask.setOnAction(e -> start());
        stop.setDisable(true);
        stop.setOnAction(e -> cancelled.set(true));
        Button folder = new Button("Cartella dell'indice");
        folder.setOnAction(e -> {
            try {
                Files.createDirectories(MarxistIndex.folder());
            } catch (Exception ignored) {
            }
            DesktopIntegration.open(MarxistIndex.folder());
        });
        status.getStyleClass().add("muted");
        status.setWrapText(true);
        HBox buttons = new HBox(10, ask, stop, folder, status);
        buttons.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(status, Priority.ALWAYS);

        VBox top = new VBox(8, title, choices, request, textLabel, text, buttons);

        outputs.setFillHeight(true);
        VBox.setVgrow(outputs, Priority.ALWAYS);
        Label sourcesTitle = new Label("Articoli trovati");
        sourcesTitle.getStyleClass().add("card-title");
        ScrollPane sourcesScroll = new ScrollPane(sources);
        sourcesScroll.setFitToWidth(true);
        sourcesScroll.setPrefHeight(130);
        VBox bottom = new VBox(6, sourcesTitle, sourcesScroll);

        VBox root = new VBox(10, top, outputs, bottom);
        root.setPadding(new Insets(14));
        root.getStyleClass().add("window-root");
        root.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ENTER && e.isShortcutDown()) {
                start();
                e.consume();
            }
        });
        ThemeRegistry.apply(root);

        stage.setTitle("Assistente marxist.com");
        stage.getIcons().addAll(new Image("org/uygar/images/app_icon_64.png"), new Image("org/uygar/images/app_icon_32.png"));
        if (owner != null) stage.initOwner(owner);
        stage.setScene(new Scene(root, 1150, 820));
        stage.setOnHidden(e -> cancelled.set(true));

        setPanes(List.of("Risposta"));
        showReadiness();
    }

    private static VBox field(String label, Control control) {
        Label name = new Label(label);
        name.getStyleClass().add("field-label");
        return new VBox(3, name, control);
    }

    private void updateTask() {
        MarxistAssistant.Task task = taskChoice.getValue();
        request.setPromptText(task.hint + "  (Ctrl+Invio per chiedere)");
        boolean rework = task == MarxistAssistant.Task.REWORK;
        text.setVisible(rework);
        text.setManaged(rework);
        textLabel.setVisible(rework);
        textLabel.setManaged(rework);
    }

    /** What is missing, said once when the window opens (read in background: Ollama may be slow to answer). */
    private void showReadiness() {
        Thread check = new Thread(() -> {
            List<String> models = ollama.models();
            List<String> notes = new ArrayList<>();
            if (models.isEmpty()) notes.add("Ollama non risponde: avvialo con \"ollama serve\".");
            else if (!models.contains(MarxistAssistant.TRAINED_MODEL))
                notes.add("Il modello addestrato non è in Ollama (" + MarxistAssistant.TRAINED_MODEL + ").");
            if (!MarxistIndex.isInstalled())
                notes.add("L'indice degli articoli non c'è ancora: servono embeddings.npy, passaggi.jsonl e info.json in "
                        + MarxistIndex.folder() + ".");
            String memory = memoryNote();
            if (memory != null) notes.add(memory);
            Platform.runLater(() -> status.setText(notes.isEmpty()
                    ? "Pronto. Il primo avvio di un modello lo carica in memoria: può volerci un minuto."
                    : String.join(" ", notes)));
        }, "assistant-check");
        check.setDaemon(true);
        check.start();
    }

    /** A warning when there is not enough free memory for an 8B model (about 6 GB), null otherwise. */
    static String memoryNote() {
        try {
            for (String line : Files.readAllLines(Path.of("/proc/meminfo")))
                if (line.startsWith("MemAvailable:")) {
                    double gb = Long.parseLong(line.replaceAll("\\D", "")) / 1024.0 / 1024.0;
                    if (gb < 6)
                        return String.format("Memoria libera: %.1f GB; un modello da 8B ne vuole circa 6. "
                                + "Chiudi qualche programma, altrimenti sarà lentissimo o Ollama rifiuterà.", gb);
                }
        } catch (Exception ignored) {
        }
        return null;
    }

    private List<TextArea> setPanes(List<String> titles) {
        outputs.getChildren().clear();
        List<TextArea> areas = new ArrayList<>();
        for (String title : titles) {
            Label header = new Label(title);
            header.getStyleClass().add("card-title");
            header.setWrapText(true);
            TextArea area = new TextArea();
            area.setEditable(false);
            area.setWrapText(true);
            VBox.setVgrow(area, Priority.ALWAYS);
            Button copy = new Button("Copia");
            copy.setOnAction(e -> {
                var content = new javafx.scene.input.ClipboardContent();
                content.putString(area.getText());
                javafx.scene.input.Clipboard.getSystemClipboard().setContent(content);
            });
            copy.setMinWidth(Region.USE_PREF_SIZE);
            header.setMaxWidth(Double.MAX_VALUE);
            HBox.setHgrow(header, Priority.ALWAYS);
            HBox head = new HBox(8, header, copy);
            head.setAlignment(Pos.CENTER_LEFT);
            VBox pane = new VBox(6, head, area);
            pane.getStyleClass().add("card");
            pane.setPadding(new Insets(8));
            HBox.setHgrow(pane, Priority.ALWAYS);
            pane.setPrefWidth(1);
            pane.setMaxWidth(Double.MAX_VALUE);
            outputs.getChildren().add(pane);
            areas.add(area);
        }
        return areas;
    }

    private Label header(int pane) {
        HBox head = (HBox) ((VBox) outputs.getChildren().get(pane)).getChildren().get(0);
        return (Label) head.getChildren().get(0);
    }

    private void start() {
        if (running) return;
        String req = request.getText() == null ? "" : request.getText().strip();
        MarxistAssistant.Task task = taskChoice.getValue();
        String body = text.getText();
        if (req.isEmpty()) {
            status.setText("Scrivi prima " + task.hint.toLowerCase() + ".");
            return;
        }
        if (task == MarxistAssistant.Task.REWORK && (body == null || body.isBlank())) {
            status.setText("Incolla il testo da rielaborare.");
            return;
        }
        if (SEARCH_ONLY.equals(engineChoice.getValue())) {
            TextArea area = setPanes(List.of("Passaggi più vicini, dagli articoli di marxist.com")).get(0);
            sources.getChildren().clear();
            running = true;
            ask.setDisable(true);
            Thread worker = new Thread(() -> searchOnly(task, req, body, area), "marxist-search");
            worker.setDaemon(true);
            worker.start();
            return;
        }
        List<MarxistAssistant.Engine> engines = new ArrayList<>();
        if (COMPARE.equals(engineChoice.getValue())) engines.addAll(List.of(MarxistAssistant.Engine.values()));
        else for (MarxistAssistant.Engine engine : MarxistAssistant.Engine.values())
            if (engine.label.equals(engineChoice.getValue())) engines.add(engine);

        List<String> titles = new ArrayList<>();
        for (MarxistAssistant.Engine engine : engines) titles.add(engine.label + " — " + assistant.modelOf(engine));
        List<TextArea> areas = setPanes(titles);
        sources.getChildren().clear();
        cancelled.set(false);
        running = true;
        ask.setDisable(true);
        stop.setDisable(false);

        Thread worker = new Thread(() -> work(task, req, body, engines, areas), "marxist-assistant");
        worker.setDaemon(true);
        worker.start();
    }

    /** Only the search: the passages themselves, at once, with no model to load. */
    private void searchOnly(MarxistAssistant.Task task, String req, String body, TextArea area) {
        try {
            if (!MarxistIndex.isInstalled()) {
                ui(() -> status.setText("L'indice degli articoli non c'è: metti embeddings.npy, passaggi.jsonl e info.json in "
                        + MarxistIndex.folder() + "."));
                return;
            }
            ui(() -> status.setText("Cerco negli articoli…"));
            long t = System.nanoTime();
            List<MarxistIndex.Passage> found = assistant.search(task, req, body, 10, 2);
            double seconds = (System.nanoTime() - t) / 1e9;
            // Numbered by article, as in the list below; a second passage of the same article follows the first
            List<String> urls = new ArrayList<>();
            List<MarxistIndex.Passage> articles = new ArrayList<>();
            for (MarxistIndex.Passage p : found)
                if (!urls.contains(p.url)) {
                    urls.add(p.url);
                    articles.add(p);
                }
            StringBuilder out = new StringBuilder();
            for (int n = 0; n < urls.size(); n++) {
                MarxistIndex.Passage first = articles.get(n);
                out.append('[').append(n + 1).append("] ").append(first.title);
                if (!first.date.isBlank()) out.append(" — ").append(first.date);
                if (!first.author.isBlank()) out.append(" — ").append(first.author);
                out.append('\n').append(first.url).append("\n\n");
                for (MarxistIndex.Passage p : found)
                    if (p.url.equals(urls.get(n))) out.append(p.text.strip()).append("\n\n");
                out.append("――――――――\n\n");
            }
            ui(() -> {
                showSources(articles, seconds);
                area.setText(out.toString());
                area.positionCaret(0);
                area.setScrollTop(0);
            });
        } catch (Exception e) {
            ui(() -> status.setText("Errore: " + e.getMessage()));
        } finally {
            ui(() -> {
                running = false;
                ask.setDisable(false);
            });
        }
    }

    private void work(MarxistAssistant.Task task, String req, String body, List<MarxistAssistant.Engine> engines, List<TextArea> areas) {
        List<MarxistIndex.Passage> passages = List.of();
        String[] answers = new String[engines.size()];
        String[] times = new String[engines.size()];
        try {
            boolean search = engines.stream().anyMatch(e -> e.search);
            if (search && !MarxistIndex.isInstalled()) {
                ui(() -> status.setText("L'indice degli articoli non c'è: le colonne con la ricerca restano vuote. "
                        + "Metti embeddings.npy, passaggi.jsonl e info.json in " + MarxistIndex.folder() + "."));
            } else if (search) {
                ui(() -> status.setText("Cerco negli articoli…"));
                long t = System.nanoTime();
                passages = assistant.search(task, req, body);
                List<MarxistIndex.Passage> found = passages;
                double seconds = (System.nanoTime() - t) / 1e9;
                ui(() -> showSources(found, seconds));
            }
            for (int i = 0; i < engines.size() && !cancelled.get(); i++) {
                MarxistAssistant.Engine engine = engines.get(i);
                TextArea area = areas.get(i);
                int pane = i;
                if (engine.search && passages.isEmpty()) {
                    answers[i] = "(senza indice degli articoli)";
                    ui(() -> area.setText(answers[pane]));
                    continue;
                }
                String model = assistant.modelOf(engine);
                // When comparing, a model that is not needed next leaves the memory at once
                boolean nextSameModel = i + 1 < engines.size() && assistant.modelOf(engines.get(i + 1)).equals(model);
                String keepAlive = engines.size() > 1 && !nextSameModel ? "0" : "10m";
                long t = System.nanoTime();
                // Until the first word the model loads and reads the prompt (with the passages: 1-2 minutes
                // on a computer without a graphics card): say so in the empty box, with the seconds going by
                boolean reads = engine.search && !passages.isEmpty();
                int read = passages.size();
                AtomicBoolean started = new AtomicBoolean();
                javafx.animation.Timeline waiting = new javafx.animation.Timeline(new javafx.animation.KeyFrame(
                        javafx.util.Duration.seconds(1), e -> {
                    long seconds = (System.nanoTime() - t) / 1_000_000_000L;
                    area.setPromptText((reads ? "⏳ Legge i " + read + " passaggi degli articoli prima di scrivere: "
                            + "senza scheda grafica ci vuole 1–2 minuti."
                            : "⏳ Carica il modello e prepara la risposta…") + "\n\n" + seconds + " s");
                }));
                waiting.setCycleCount(javafx.animation.Animation.INDEFINITE);
                ui(() -> {
                    status.setText("Scrive " + model + "…");
                    area.setPromptText(reads ? "⏳ Legge i " + read + " passaggi degli articoli prima di scrivere…" : "⏳ Carica il modello…");
                    waiting.play();
                });
                try {
                    answers[i] = assistant.run(task, engine, req, body, passages, keepAlive, piece -> ui(() -> {
                        if (started.compareAndSet(false, true)) {
                            waiting.stop();
                            area.setPromptText("");
                        }
                        area.appendText(piece);
                    }), cancelled::get);
                } catch (Exception e) {
                    String hint = String.valueOf(e.getMessage()).toLowerCase().contains("memory")
                            ? "\n\nNon c'è abbastanza memoria libera: chiudi qualche programma e riprova." : "";
                    answers[i] = "Errore: " + e.getMessage() + hint;
                    ui(() -> area.appendText("\n\n" + answers[pane]));
                }
                ui(() -> {
                    waiting.stop();
                    area.setPromptText("");
                });
                times[i] = String.format("%.0f s", (System.nanoTime() - t) / 1e9);
                ui(() -> header(pane).setText(header(pane).getText() + "  (" + times[pane] + ")"));
            }
            String saved = engines.size() > 1 && !cancelled.get() ? saveComparison(task, req, body, engines, answers, times, passages) : null;
            ui(() -> status.setText(cancelled.get() ? "Fermato." : saved != null ? "Fatto. Confronto salvato in " + saved : "Fatto."));
        } catch (Exception e) {
            ui(() -> status.setText("Errore: " + e.getMessage()));
        } finally {
            ui(() -> {
                running = false;
                ask.setDisable(false);
                stop.setDisable(true);
            });
        }
    }

    private void showSources(List<MarxistIndex.Passage> found, double seconds) {
        sources.getChildren().clear();
        for (int i = 0; i < found.size(); i++) {
            MarxistIndex.Passage p = found.get(i);
            Hyperlink link = new Hyperlink("[" + (i + 1) + "] " + p.title
                    + (p.date.isBlank() ? "" : " — " + p.date) + (p.author.isBlank() ? "" : " — " + p.author));
            link.setTooltip(new Tooltip(p.url + "\n\n" + (p.text.length() > 500 ? p.text.substring(0, 500) + "…" : p.text)));
            link.setOnAction(e -> DesktopIntegration.openUrl(p.url));
            sources.getChildren().add(link);
        }
        if (found.isEmpty()) sources.getChildren().add(new Label("Nessun articolo trovato."));
        status.setText(String.format("Trovati %d articoli in %.1f s.", found.size(), seconds));
    }

    private static String saveComparison(MarxistAssistant.Task task, String req, String body, List<MarxistAssistant.Engine> engines,
                                         String[] answers, String[] times, List<MarxistIndex.Passage> passages) {
        try {
            Path dir = MarxistIndex.folder().resolve("confronti");
            Files.createDirectories(dir);
            String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss"));
            StringBuilder md = new StringBuilder("# ").append(task.label).append(": ").append(req).append("\n\n");
            if (task == MarxistAssistant.Task.REWORK) md.append("## Testo\n\n").append(body.strip()).append("\n\n");
            for (int i = 0; i < engines.size(); i++)
                md.append("## ").append(engines.get(i).label).append(" (").append(times[i] == null ? "-" : times[i]).append(")\n\n")
                        .append(answers[i] == null ? "" : answers[i].strip()).append("\n\n");
            if (!passages.isEmpty()) {
                md.append("## Articoli trovati\n\n");
                for (int i = 0; i < passages.size(); i++)
                    md.append(i + 1).append(". ").append(passages.get(i).title).append(" — ").append(passages.get(i).url).append('\n');
            }
            Path file = dir.resolve(stamp + ".md");
            Files.writeString(file, md.toString());
            return file.toString().replace(AppPaths.dataDir().toString(), "cartella dei dati");
        } catch (Exception e) {
            return null;
        }
    }

    private static void ui(Runnable action) {
        Platform.runLater(action);
    }
}
