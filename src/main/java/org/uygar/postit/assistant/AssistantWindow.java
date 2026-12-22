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
 * Every request and its answers also go in the Cronologia (Ctrl+H), from where they can be read again without the model.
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
    private final CheckBox mine = new CheckBox("Includi i miei documenti (tutti i post)");
    private final ComboBox<String> postChoice = new ComboBox<>();
    private final VBox postField;
    private final Button ask = new Button("Chiedi"), stop = new Button("Ferma");
    private final Label status = new Label();
    private final HBox outputs = new HBox(10);
    private final VBox sources = new VBox(4);
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private volatile boolean running;
    // Testo da un'immagine: the chosen image, shown small
    private byte[] image;
    private final Label imageName = new Label("Nessuna immagine: sceglila, incollala (Ctrl+V) o trascinala qui");
    private final javafx.scene.image.ImageView preview = new javafx.scene.image.ImageView();
    private final VBox imageField;

    public static void show(Window owner, OllamaClient ollama) {
        if (open == null) open = new AssistantWindow(owner, ollama);
        open.stage.show();
        open.stage.toFront();
        open.request.requestFocus();
    }

    /**
     * Opens the window on a text from a document (the editor's AI button) with the task chosen and starts at once with the
     * articles + the standard model: the document itself is never changed from here.
     */
    public static void showFor(Window owner, OllamaClient ollama, MarxistAssistant.Task task, String documentText) {
        show(owner, ollama);
        if (open.running) {
            open.status.setText("Sta già lavorando: premi Ferma per chiedere altro.");
            return;
        }
        open.taskChoice.setValue(task);
        open.text.setText(documentText);
        open.request.clear();
        open.engineChoice.setValue(MarxistAssistant.Engine.RAG.label);
        open.start();
    }

    /** Opens the window with the task and the text filled in, waiting for the request. */
    public static void showWith(Window owner, OllamaClient ollama, MarxistAssistant.Task task, String documentText) {
        show(owner, ollama);
        if (open.running) return;
        open.taskChoice.setValue(task);
        open.text.setText(documentText);
        open.request.requestFocus();
    }

    private AssistantWindow(Window owner, OllamaClient ollama) {
        this.ollama = ollama;
        this.assistant = new MarxistAssistant(ollama);

        // Header: badge, name and what it works on
        HBox badge = new HBox();
        badge.setAlignment(Pos.CENTER);
        Label title = new Label();
        title.getStyleClass().add("ai-title");
        Label subtitle = new Label("Articoli · i tuoi post · i tuoi testi");
        subtitle.getStyleClass().add("ai-subtitle");
        VBox titles = new VBox(1, title, subtitle);
        titles.setAlignment(Pos.CENTER_LEFT);
        Label local = new Label("Tutto in locale, sul tuo PC");
        local.getStyleClass().add("ai-chip");

        taskChoice.getItems().setAll(MarxistAssistant.Task.values());
        taskChoice.setValue(MarxistAssistant.Task.ANSWER);
        for (MarxistAssistant.Engine engine : MarxistAssistant.Engine.values()) engineChoice.getItems().add(engine.label);
        engineChoice.getItems().add(0, SEARCH_ONLY);
        engineChoice.getItems().add(COMPARE);
        engineChoice.setValue(COMPARE);
        mine.setTooltip(new Tooltip("Il modello vede l'elenco di tutti i tuoi post e documenti e i passaggi più vicini alla domanda.\n"
                + "Il database è solo letto, mai modificato. La prima volta indicizza tutto: qualche minuto."));
        postChoice.setPromptText("Scegli il post");
        postField = field("Post", postChoice);
        HBox choices = new HBox(10, field("Compito", taskChoice), postField, field("Con", engineChoice), mine);
        choices.setAlignment(Pos.BOTTOM_LEFT);

        request.setWrapText(true);
        request.setPrefRowCount(3);
        text.setWrapText(true);
        text.setPrefRowCount(6);
        text.setPromptText("Incolla qui il testo");
        Button chooseImage = new Button("Scegli immagine...");
        chooseImage.setOnAction(e -> chooseImage());
        Button pasteImage = new Button("Incolla immagine");
        pasteImage.setOnAction(e -> pasteImage());
        chooseImage.setMinWidth(Region.USE_PREF_SIZE);
        pasteImage.setMinWidth(Region.USE_PREF_SIZE);
        imageName.getStyleClass().add("muted");
        imageName.setWrapText(true);
        HBox imageButtons = new HBox(10, chooseImage, pasteImage, imageName);
        imageButtons.setAlignment(Pos.CENTER_LEFT);
        preview.setPreserveRatio(true);
        preview.setFitHeight(150);
        preview.setFitWidth(420);
        preview.setVisible(false);
        preview.setManaged(false);
        Label imageLabel = new Label("Immagine (JPG, PNG o WebP)");
        imageLabel.getStyleClass().add("field-label");
        imageField = new VBox(6, imageLabel, imageButtons, preview);

        taskChoice.valueProperty().addListener((obs, old, task) -> updateTask());
        updateTask();

        ask.getStyleClass().add("ai-ask");

        stop.getStyleClass().add("ai-stop");
        ask.setDefaultButton(false);
        ask.setOnAction(e -> start());
        stop.setDisable(true);
        stop.setOnAction(e -> cancelled.set(true));
        Button folder = new Button("Cartella dell'indice");
        folder.getStyleClass().add("ai-link-button");
        folder.setFocusTraversable(false);
        folder.setOnAction(e -> {
            try {
                Files.createDirectories(MarxistIndex.folder());
            } catch (Exception ignored) {
            }
            DesktopIntegration.open(MarxistIndex.folder());
        });
        status.getStyleClass().add("muted");
        status.setWrapText(true);
        ask.setMinWidth(Region.USE_PREF_SIZE);
        stop.setMinWidth(Region.USE_PREF_SIZE);
        HBox buttons = new HBox(10, ask, stop, status);
        buttons.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(status, Priority.ALWAYS);

        Region heroSpace = new Region();
        HBox.setHgrow(heroSpace, Priority.ALWAYS);
        Button history = new Button("Cronologia (Ctrl+H)");
        history.getStyleClass().add("ai-link-button");
        history.setFocusTraversable(false);
        history.setOnAction(e -> showHistory());
        VBox heroRight = new VBox(4, local, history, folder);
        heroRight.setAlignment(Pos.CENTER_RIGHT);
        HBox hero = new HBox(14, badge, titles, heroSpace, heroRight);
        hero.setAlignment(Pos.CENTER_LEFT);
        hero.getStyleClass().add("ai-hero");
        VBox panel = new VBox(10, choices, request, textLabel, text, imageField, buttons);
        panel.getStyleClass().add("ai-panel");
        VBox top = new VBox(12, hero, panel);

        outputs.setFillHeight(true);
        VBox.setVgrow(outputs, Priority.ALWAYS);
        Label sourcesTitle = new Label("Articoli trovati");
        sourcesTitle.getStyleClass().add("ai-section");
        sourcesTitle.setText("ARTICOLI TROVATI");
        sources.setSpacing(6);
        ScrollPane sourcesScroll = new ScrollPane(sources);
        sourcesScroll.getStyleClass().add("ai-sources");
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
            } else if (e.getCode() == KeyCode.H && e.isShortcutDown()) {
                showHistory();
                e.consume();
            } else if (e.getCode() == KeyCode.V && e.isShortcutDown() && !running
                    && taskChoice.getValue() == MarxistAssistant.Task.IMAGE_TEXT
                    && (javafx.scene.input.Clipboard.getSystemClipboard().hasImage()
                    || javafx.scene.input.Clipboard.getSystemClipboard().hasFiles())) {
                pasteImage();
                e.consume();
            }
        });
        // An image file dropped anywhere on the window: its text
        root.setOnDragOver(e -> {
            if (!running && e.getDragboard().hasFiles()) e.acceptTransferModes(javafx.scene.input.TransferMode.COPY);
        });
        root.setOnDragDropped(e -> {
            boolean done = false;
            if (!running && e.getDragboard().hasFiles() && !e.getDragboard().getFiles().isEmpty()) {
                taskChoice.setValue(MarxistAssistant.Task.IMAGE_TEXT);
                loadImage(e.getDragboard().getFiles().get(0).toPath());
                done = true;
            }
            e.setDropCompleted(done);
            e.consume();
        });
        ThemeRegistry.apply(root, "assistant");

        // name, symbol or image and colors from Settings, followed while the window is open
        Runnable applyLook = () -> {
            AssistantLook look = AssistantLook.get();
            badge.getChildren().setAll(look.badge(46));
            title.setText(look.name);
            ask.setText(look.symbol + "  Chiedi");
            root.setStyle(look.cssColors());
            stage.setTitle(look.name);
        };
        applyLook.run();
        javafx.beans.InvalidationListener lookChanged = obs -> applyLook.run();
        root.getProperties().put("lookListener", lookChanged);
        AssistantLook.property().addListener(new javafx.beans.WeakInvalidationListener(lookChanged));
        stage.getIcons().addAll(new Image("org/uygar/images/app_icon_64.png"), new Image("org/uygar/images/app_icon_32.png"));
        if (owner != null) stage.initOwner(owner);
        stage.setScene(new Scene(root, 1150, 860));
        stage.setOnHidden(e -> cancelled.set(true));

        setPanes(List.of("Risposta"));
        showReadiness();
    }

    private void showHistory() {
        AssistantHistoryWindow.show(stage, this::restore);
    }

    /** The task works on the text box (or on a post): only then is the text part of the request. */
    private static boolean usesText(MarxistAssistant.Task task) {
        return task == MarxistAssistant.Task.REWORK || task == MarxistAssistant.Task.LINK
                || task == MarxistAssistant.Task.CHECK || task.onPost();
    }

    private static AssistantHistory.Entry historyEntry(MarxistAssistant.Task task, String engine, String req, String body) {
        return AssistantHistory.entry(task, engine, req, usesText(task) ? body : "", "pc");
    }

    /** An old request from the Cronologia, shown again as it was: nothing is asked to the model. */
    private void restore(AssistantHistory.Entry entry) {
        stage.show();
        stage.toFront();
        if (running) {
            status.setText("Sta ancora lavorando: premi Ferma, poi riapri la richiesta dalla cronologia.");
            return;
        }
        MarxistAssistant.Task task = entry.taskValue();
        taskChoice.setValue(task);
        request.setText(entry.request == null ? "" : entry.request);
        if (task.onPost()) postChoice.setValue(entry.text);
        else if (usesText(task)) text.setText(entry.text == null ? "" : entry.text);
        if (entry.engine != null && engineChoice.getItems().contains(entry.engine)) engineChoice.setValue(entry.engine);
        if (task == MarxistAssistant.Task.IMAGE_TEXT) {
            Path picture = AssistantHistory.imageOf(entry);
            try {
                if (picture != null && Files.exists(picture)) setImage(Files.readAllBytes(picture), "Immagine dalla cronologia");
            } catch (Exception ignored) {
                // the text is there anyway
            }
        }
        List<String> titles = new ArrayList<>();
        for (AssistantHistory.Pane pane : entry.panes) titles.add(pane.title == null ? "Risposta" : pane.title);
        if (titles.isEmpty()) titles.add("Risposta");
        List<TextArea> areas = setPanes(titles);
        for (int i = 0; i < entry.panes.size(); i++) {
            AssistantHistory.Pane pane = entry.panes.get(i);
            TextArea area = areas.get(i);
            if (pane.html != null) area.getProperties().put("html", pane.html);
            area.setText(pane.text == null ? "" : pane.text);
            area.positionCaret(0);
        }
        sources.getChildren().clear();
        for (AssistantHistory.Source source : entry.sources) {
            Hyperlink link = new Hyperlink(source.title);
            if (source.url != null && !source.url.isBlank()) {
                link.setTooltip(new Tooltip(source.url));
                link.setOnAction(e -> DesktopIntegration.openUrl(source.url));
            }
            sources.getChildren().add(link);
        }
        status.setText("Dalla cronologia, " + entry.when + ("telefono".equals(entry.from) ? " (dal telefono)" : "")
                + ": la risposta salvata, il modello non è stato richiamato. Premi Chiedi solo se vuoi rifarla.");
    }

    private static VBox field(String label, Control control) {
        Label name = new Label(label);
        name.getStyleClass().add("field-label");
        return new VBox(3, name, control);
    }

    private void updateTask() {
        MarxistAssistant.Task task = taskChoice.getValue();
        request.setPromptText(task.hint + "  (Ctrl+Invio per chiedere)");
        boolean link = task == MarxistAssistant.Task.LINK;
        boolean check = task == MarxistAssistant.Task.CHECK;
        boolean picture = task == MarxistAssistant.Task.IMAGE_TEXT;
        imageField.setVisible(picture);
        imageField.setManaged(picture);
        boolean rework = task == MarxistAssistant.Task.REWORK || link || check;
        text.setVisible(rework);
        text.setManaged(rework);
        textLabel.setVisible(rework);
        textLabel.setManaged(rework);
        textLabel.setText(link ? "Il tuo testo (resta identico: si aggiungono solo i link)"
                : check ? "Il testo da controllare" : "Testo da rielaborare");
        boolean summary = task.onPost();
        engineChoice.setDisable(link || picture);
        mine.setDisable(link || summary || picture);
        postField.setVisible(summary);
        postField.setManaged(summary);
        if (summary) loadPosts();
    }

    /** The names of the posts for "Riassumi un post" (the database is only read). */
    private void loadPosts() {
        Thread load = new Thread(() -> {
            try {
                List<String> names = MyDocumentsIndex.postNames();
                ui(() -> {
                    String chosen = postChoice.getValue();
                    postChoice.getItems().setAll(names);
                    if (chosen != null && names.contains(chosen)) postChoice.setValue(chosen);
                    else if (!names.isEmpty()) postChoice.setValue(names.get(0));
                });
            } catch (Exception e) {
                ui(() -> status.setText("Non riesco a leggere i post: " + e.getMessage()));
            }
        }, "assistant-posts");
        load.setDaemon(true);
        load.start();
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
            header.getStyleClass().add("ai-pane-title");
            header.setWrapText(true);
            TextArea area = new TextArea();
            area.setEditable(false);
            area.setWrapText(true);
            VBox.setVgrow(area, Priority.ALWAYS);
            Button copy = new Button("Copia");
            copy.getStyleClass().add("ai-copy");
            copy.setOnAction(e -> {
                var content = new javafx.scene.input.ClipboardContent();
                content.putString(area.getText());
                // the text with links: pasted in a document, the links stay links
                Object html = area.getProperties().get("html");
                if (html != null) content.putHtml(html.toString());
                javafx.scene.input.Clipboard.getSystemClipboard().setContent(content);
            });
            copy.setMinWidth(Region.USE_PREF_SIZE);
            header.setMaxWidth(Double.MAX_VALUE);
            HBox.setHgrow(header, Priority.ALWAYS);
            HBox head = new HBox(8, header, copy);
            head.setAlignment(Pos.CENTER_LEFT);
            VBox pane = new VBox(6, head, area);
            pane.getStyleClass().add("ai-answer");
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
        // for a summary the "text" is the name of the post
        String body = task.onPost() ? postChoice.getValue() : text.getText();
        if (task == MarxistAssistant.Task.IMAGE_TEXT) {
            if (image == null) {
                status.setText("Scegli prima un'immagine (o incollala, o trascinala nella finestra).");
                return;
            }
            TextArea area = setPanes(List.of("Testo dall'immagine — " + ImageText.model())).get(0);
            sources.getChildren().clear();
            cancelled.set(false);
            running = true;
            ask.setDisable(true);
            stop.setDisable(false);
            byte[] picture = image;
            Thread worker = new Thread(() -> imageWork(picture, req, area), "assistant-ocr");
            worker.setDaemon(true);
            worker.start();
            return;
        }
        if (task == MarxistAssistant.Task.LINK) {
            if (body == null || body.isBlank()) {
                status.setText("Incolla il testo a cui mettere i link.");
                return;
            }
            TextArea area = setPanes(List.of("Il tuo testo con i link (Copia: incollato in un documento, i link restano)")).get(0);
            sources.getChildren().clear();
            running = true;
            ask.setDisable(true);
            Thread worker = new Thread(() -> linkWork(req, body, area), "marxist-link");
            worker.setDaemon(true);
            worker.start();
            return;
        }
        if (task.onPost()) {
            if (postChoice.getValue() == null) {
                status.setText("Scegli il post.");
                return;
            }
            if (task == MarxistAssistant.Task.POST_ASK && req.isEmpty()) {
                status.setText("Scrivi la tua domanda sul post.");
                return;
            }
            if (SEARCH_ONLY.equals(engineChoice.getValue())) {
                status.setText("Scegli un modello in \"Con\": la sola ricerca non legge il post.");
                return;
            }
        } else if (task == MarxistAssistant.Task.CHECK) {
            if (body == null || body.isBlank()) {
                status.setText("Incolla il testo da controllare.");
                return;
            }
            if (SEARCH_ONLY.equals(engineChoice.getValue())) {
                status.setText("Per controllare un testo scegli un modello in \"Con\" (la sola ricerca non scrive).");
                return;
            }
        } else if (req.isEmpty()) {
            status.setText("Scrivi prima " + task.hint.toLowerCase() + ".");
            return;
        }
        if (task == MarxistAssistant.Task.REWORK && (body == null || body.isBlank())) {
            status.setText("Incolla il testo da rielaborare.");
            return;
        }
        if (SEARCH_ONLY.equals(engineChoice.getValue())) {
            TextArea area = setPanes(List.of("Passaggi più vicini, dagli articoli")).get(0);
            sources.getChildren().clear();
            running = true;
            ask.setDisable(true);
            boolean withMine = mine.isSelected() && !task.onPost();
            Thread worker = new Thread(() -> searchOnly(task, req, body, area, withMine), "marxist-search");
            worker.setDaemon(true);
            worker.start();
            return;
        }
        List<MarxistAssistant.Engine> engines = new ArrayList<>();
        if (COMPARE.equals(engineChoice.getValue()))
            engines.addAll(List.of(MarxistAssistant.Engine.RAG, MarxistAssistant.Engine.TRAINED, MarxistAssistant.Engine.TRAINED_RAG));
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

        boolean withMine = mine.isSelected() && !task.onPost();
        Thread worker = new Thread(() -> work(task, req, body, engines, areas, withMine), "marxist-assistant");
        worker.setDaemon(true);
        worker.start();
    }

    /** Only the search: the passages themselves, at once, with no model to load. */
    private void searchOnly(MarxistAssistant.Task task, String req, String body, TextArea area, boolean withMine) {
        try {
            String own = "";
            if (withMine) {
                MarxistAssistant.Mine found = mineFor(task, req, body);
                StringBuilder text = new StringBuilder("I TUOI DOCUMENTI\n\n");
                for (MyDocumentsIndex.Passage p : found.passages)
                    text.append("• ").append(p.post).append(" › ").append(p.title).append("\n").append(p.text.strip()).append("\n\n");
                own = text.append("――――――――\nARTICOLI DI MARXIST.COM\n\n").toString();
            }
            String ownText = own;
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
            AssistantHistory.Entry entry = historyEntry(task, SEARCH_ONLY, req, body);
            entry.panes.add(new AssistantHistory.Pane("Passaggi più vicini, dagli articoli", ownText + out, null));
            for (MarxistIndex.Passage p : articles) entry.sources.add(source(p));
            AssistantHistory.add(entry);
            ui(() -> {
                showSources(articles, seconds);
                area.setText(ownText + out);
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

    /** The user's documents for the request, with the progress of the index in the status line. */
    private MarxistAssistant.Mine mineFor(MarxistAssistant.Task task, String req, String body) throws Exception {
        ui(() -> status.setText("Aggiorno l'indice dei tuoi documenti…"));
        return assistant.mine(task, req, body, progress -> ui(() ->
                status.setText("Indicizzo i tuoi documenti (solo quelli nuovi o cambiati): " + progress)));
    }

    private void chooseImage() {
        javafx.stage.FileChooser chooser = new javafx.stage.FileChooser();
        chooser.setTitle("Scegli un'immagine");
        chooser.getExtensionFilters().add(new javafx.stage.FileChooser.ExtensionFilter(
                "Immagini (JPG, PNG, WebP)", "*.jpg", "*.jpeg", "*.png", "*.webp", "*.JPG", "*.JPEG", "*.PNG", "*.WEBP"));
        java.io.File file = chooser.showOpenDialog(stage);
        if (file != null) loadImage(file.toPath());
    }

    /** The image file, checked (JPG, PNG, WebP) and shown small; it is only read. */
    private void loadImage(Path file) {
        try {
            if (Files.size(file) > ImageText.MAX_BYTES) {
                status.setText("L'immagine è troppo grande (più di 25 MB).");
                return;
            }
            byte[] bytes = Files.readAllBytes(file);
            String format = ImageText.format(bytes);
            if (format == null) {
                status.setText("\"" + file.getFileName() + "\" non è un'immagine JPG, PNG o WebP.");
                return;
            }
            setImage(bytes, file.getFileName() + " (" + format + ")");
        } catch (Exception e) {
            status.setText("Non riesco a leggere il file: " + e.getMessage());
        }
    }

    private void pasteImage() {
        javafx.scene.input.Clipboard clipboard = javafx.scene.input.Clipboard.getSystemClipboard();
        try {
            if (clipboard.hasFiles() && !clipboard.getFiles().isEmpty()) loadImage(clipboard.getFiles().get(0).toPath());
            else if (clipboard.hasImage()) setImage(ImageText.fromFx(clipboard.getImage()), "Immagine incollata");
            else status.setText("Negli appunti non c'è un'immagine: copia uno screenshot o una foto, poi Incolla.");
        } catch (Exception e) {
            status.setText("Non riesco a incollare l'immagine: " + e.getMessage());
        }
    }

    private void setImage(byte[] bytes, String name) {
        image = bytes;
        imageName.setText(name);
        // WebP can't be shown here, but the model reads it
        javafx.scene.image.Image shown = new javafx.scene.image.Image(new java.io.ByteArrayInputStream(bytes));
        boolean visible = !shown.isError() && shown.getWidth() > 0;
        preview.setImage(visible ? shown : null);
        preview.setVisible(visible);
        preview.setManaged(visible);
        status.setText("Premi Chiedi per leggere il testo dell'immagine.");
    }

    /** The text of the image, from the vision model (10-40 s without a graphics card). */
    private void imageWork(byte[] picture, String instruction, TextArea area) {
        long t = System.nanoTime();
        javafx.animation.Timeline waiting = new javafx.animation.Timeline(new javafx.animation.KeyFrame(
                javafx.util.Duration.seconds(1), e -> area.setPromptText("⏳ Legge l'immagine (senza scheda grafica 1–2 minuti)…\n\n"
                + (System.nanoTime() - t) / 1_000_000_000L + " s")));
        waiting.setCycleCount(javafx.animation.Animation.INDEFINITE);
        ui(() -> {
            status.setText("Legge l'immagine con " + ImageText.model() + "…");
            area.setPromptText("⏳ Carica il modello e legge l'immagine…");
            waiting.play();
        });
        try {
            String result = new ImageText(ollama).read(picture, instruction, cancelled::get);
            double seconds = (System.nanoTime() - t) / 1e9;
            if (result != null && !result.isBlank()) {
                AssistantHistory.Entry entry = historyEntry(MarxistAssistant.Task.IMAGE_TEXT, "", instruction, "");
                entry.panes.add(new AssistantHistory.Pane(String.format("Testo dall'immagine — %s  (%.0f s)", ImageText.model(), seconds), result, null));
                AssistantHistory.addImage(entry, picture);
                AssistantHistory.add(entry);
            }
            ui(() -> {
                if (result == null) {
                    status.setText("Fermato.");
                    return;
                }
                area.setText(result);
                area.positionCaret(0);
                status.setText(result.isEmpty() ? String.format("Nessun testo trovato nell'immagine (%.0f s).", seconds)
                        : String.format("Fatto in %.0f s. \"Copia\" per usarlo altrove.", seconds));
            });
        } catch (Exception e) {
            ui(() -> status.setText("Errore: " + e.getMessage()));
        } finally {
            ui(() -> {
                waiting.stop();
                area.setPromptText("");
                running = false;
                ask.setDisable(false);
                stop.setDisable(true);
            });
        }
    }

    /** Links on the user's text; the text itself never changes. */
    private void linkWork(String wish, String body, TextArea area) {
        try {
            long t = System.nanoTime();
            LinkAdder.Result result = new LinkAdder(ollama).add(body, wish, message -> ui(() -> status.setText(message)));
            double seconds = (System.nanoTime() - t) / 1e9;
            AssistantHistory.Entry entry = historyEntry(MarxistAssistant.Task.LINK, "", wish, body);
            entry.panes.add(new AssistantHistory.Pane("Il tuo testo con i link", result.markdown, result.html));
            for (LinkAdder.Link link : result.links)
                entry.sources.add(new AssistantHistory.Source("\"" + link.phrase + "\" → " + link.title, link.url));
            AssistantHistory.add(entry);
            ui(() -> {
                area.getProperties().put("html", result.html);
                area.setText(result.markdown);
                sources.getChildren().clear();
                for (LinkAdder.Link link : result.links) {
                    Hyperlink h = new Hyperlink("\"" + link.phrase + "\" → " + link.title);
                    h.setOnAction(e -> DesktopIntegration.openUrl(link.url));
                    sources.getChildren().add(h);
                }
                status.setText(result.links.isEmpty()
                        ? "Nessun link sicuro trovato: il testo è rimasto com'era."
                        : String.format("%d link aggiunti in %.0f s. Il testo è identico all'originale (controllato). "
                        + "\"Copia\" e incolla in un documento: i link restano.", result.links.size(), seconds));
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

    private void work(MarxistAssistant.Task task, String req, String body, List<MarxistAssistant.Engine> engines, List<TextArea> areas,
                      boolean withMine) {
        List<MarxistIndex.Passage> passages = List.of();
        String[] answers = new String[engines.size()];
        String[] times = new String[engines.size()];
        try {
            MarxistAssistant.Mine own = withMine ? mineFor(task, req, body) : null;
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
                StringBuilder written = new StringBuilder();
                try {
                    answers[i] = assistant.run(task, engine, req, body, passages, own, keepAlive, piece -> {
                        written.append(piece);
                        ui(() -> {
                            if (started.compareAndSet(false, true)) {
                                waiting.stop();
                                area.setPromptText("");
                            }
                            area.appendText(piece);
                        });
                    }, cancelled::get);
                    // stopped halfway: keep what was already written
                    if ((answers[i] == null || answers[i].isBlank()) && written.length() > 0) answers[i] = written.toString();
                } catch (Exception e) {
                    String hint = String.valueOf(e.getMessage()).toLowerCase().contains("memory")
                            ? "\n\nNon c'è abbastanza memoria libera: chiudi qualche programma e riprova." : "";
                    String error = "Errore: " + e.getMessage() + hint;
                    answers[i] = (written.length() > 0 ? written + "\n\n" : "") + error;
                    ui(() -> area.appendText("\n\n" + error));
                }
                ui(() -> {
                    waiting.stop();
                    area.setPromptText("");
                });
                times[i] = String.format("%.0f s", (System.nanoTime() - t) / 1e9);
                ui(() -> header(pane).setText(header(pane).getText() + "  (" + times[pane] + ")"));
            }
            AssistantHistory.Entry entry = historyEntry(task, engines.size() > 1 ? COMPARE : engines.get(0).label, req, body);
            for (int i = 0; i < engines.size(); i++)
                entry.panes.add(new AssistantHistory.Pane(engines.get(i).label + " — " + assistant.modelOf(engines.get(i))
                        + (times[i] == null ? "" : "  (" + times[i] + ")"), answers[i], null));
            for (MarxistIndex.Passage p : passages) entry.sources.add(source(p));
            if (cancelled.get()) entry.note = "fermata a metà";
            AssistantHistory.add(entry);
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

    static AssistantHistory.Source source(MarxistIndex.Passage p) {
        return new AssistantHistory.Source(p.title + (p.date.isBlank() ? "" : " — " + p.date) + (p.author.isBlank() ? "" : " — " + p.author), p.url);
    }

    private static String saveComparison(MarxistAssistant.Task task, String req, String body, List<MarxistAssistant.Engine> engines,
                                         String[] answers, String[] times, List<MarxistIndex.Passage> passages) {
        try {
            Path dir = MarxistIndex.folder().resolve("confronti");
            Files.createDirectories(dir);
            String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss"));
            StringBuilder md = new StringBuilder("# ").append(task.label).append(": ").append(req).append("\n\n");
            if (task == MarxistAssistant.Task.REWORK || task == MarxistAssistant.Task.CHECK) md.append("## Testo\n\n").append(body.strip()).append("\n\n");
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
