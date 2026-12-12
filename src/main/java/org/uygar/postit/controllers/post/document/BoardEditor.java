package org.uygar.postit.controllers.post.document;

import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.concurrent.Worker;
import javafx.geometry.Pos;
import javafx.geometry.Rectangle2D;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.input.*;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.shape.Rectangle;
import javafx.scene.web.WebEngine;
import javafx.scene.web.WebView;
import javafx.stage.FileChooser;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.stage.WindowEvent;
import javafx.util.Duration;
import netscape.javascript.JSObject;
import org.uygar.postit.controllers.application.utils.Dialogs;
import org.uygar.postit.post.attachments.ContentStore;
import org.uygar.postit.post.attachments.WebLink;
import org.uygar.postit.post.properties.Colore;
import org.uygar.postit.system.DesktopIntegration;
import org.uygar.postit.system.ThemeRegistry;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Writes a document on a board, like Figma / FigJam: an endless surface with free text, sticky notes, shapes,
 * pages of text, images, pen and highlighter strokes and connectors between them. The board itself runs in a
 * web page (board.js); this window gives it the file system, the clipboard, saving and the rest of the app.
 * The board is stored as HTML (elements placed on it), so search, sync and the other views keep working.
 * A document written before the boards opens as a page on the board; it is converted only when saved.
 */
public final class BoardEditor {

    private static final DataFormat BOARD_FORMAT = new DataFormat("application/x-postmanager-board");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final String DARK = "board_dark", GRID_OFF = "board_grid_off";
    private static final String PAGE = "<html><head><meta charset=\"utf-8\"><style>"
            + DocumentHtml.BOARD_VIEW_STYLE + DocumentHtml.resource("org/uygar/board/board.css")
            + "</style></head><body><script>" + DocumentHtml.resource("org/uygar/board/board.js") + "</script></body></html>";

    private final String key, title, seedTitle, seedText;
    private final Window owner;
    private final Colore colore;
    private final DocumentEditor.Storage storage;
    private final Consumer<List<WebLink>> onLinksFound;

    private final Stage stage = new Stage();
    private final WebView view = new WebView();
    private final WebEngine engine = view.getEngine();
    private final Label status = new Label("Apertura...");
    private final Label counter = new Label();
    // Ctrl+F: the matches are marked on the board, never in the document
    private final FindBar findBar = new FindBar(
            (query, matchCase, dir) -> this.ready ? String.valueOf(call("find", query, matchCase, dir)) : "0/0",
            () -> {
                if (this.ready) call("findClear");
            },
            view::requestFocus);
    private final ToggleButton dark = new ToggleButton("☾");
    private Runnable restyleWindow;
    private BorderPane root;

    private boolean ready;
    private String lastSavedBody;              // null: never saved (new document)
    private String openedBody;                 // the board as it was when opened
    private boolean wasPage;                   // a document written before the boards (not converted yet)
    private long cachedVersion = -1;
    private String cachedBody = "";
    private final java.nio.file.Path draft;
    private String lastDraftBody;
    private long lastDraftWrite;
    private boolean discarded;
    private String notice;
    private long noticeUntil;
    private static File lastFolder;
    /** A word to search as soon as the document is open (from "Cerca in tutti i post"). */
    private static final java.util.Map<String, String> FIND_ON_OPEN = new java.util.HashMap<>();
    private static final String FIND = "pm.find";

    private BoardEditor(String key, Window owner, String title, Colore colore, String seedTitle, String seedText,
                        DocumentEditor.Storage storage, Consumer<List<WebLink>> onLinksFound) {
        this.key = key;
        this.owner = owner;
        this.title = title == null || title.isBlank() ? "Post-it senza titolo" : title;
        this.colore = colore;
        this.seedTitle = seedTitle;
        this.seedText = seedText;
        this.storage = storage;
        this.onLinksFound = onLinksFound;
        this.draft = Drafts.fileFor(key);
    }

    /** One window per document: if it is open already it comes to the front. */
    public static void open(String key, Window owner, String title, Colore colore, String seedTitle, String seedText,
                            DocumentEditor.Storage storage, Consumer<List<WebLink>> onLinksFound) {
        Optional<Stage> open = SingleWindows.get(DocumentEditor.EDITOR + key);
        if (open.isPresent()) {
            if (SingleWindows.usableFrom(open.get(), owner)) {
                SingleWindows.focus(open.get());
                return;
            }
            if (!DocumentEditor.saveAndClose(open.get())) return;
        }
        BoardEditor editor = new BoardEditor(key, owner, title, colore, seedTitle, seedText, storage, onLinksFound);
        editor.build();
        SingleWindows.register(DocumentEditor.EDITOR + key, editor.stage);
        editor.stage.getProperties().put(FIND, (Consumer<String>) editor::findNowOrLater);
        editor.stage.show();
        editor.engine.loadContent(PAGE);
    }

    // ------------------------------------------------------------------ window

    private void build() {
        root = new BorderPane();
        root.setId("documentEditor");
        root.getStyleClass().addAll("window-root", "board-editor");
        root.setTop(new javafx.scene.layout.VBox(buildToolbar(), findBar));
        root.setCenter(view);
        root.setBottom(buildStatusBar());
        dark.setSelected(WindowModes.getBoolean(DARK));
        restyleWindow = ThemeRegistry.apply(root, dark::isSelected, "document");
        applyDarkChrome();

        view.setContextMenuEnabled(false);
        engine.setOnAlert(event -> onMessage(event.getData()));
        engine.getLoadWorker().stateProperty().addListener((obs, old, state) -> {
            if (state == Worker.State.SUCCEEDED && !ready) Platform.runLater(this::onPageReady);
        });
        // A link must never be loaded in place of the board
        engine.locationProperty().addListener((obs, old, location) -> {
            if (location == null || !location.matches("(?i)(https?|mailto):.*")) return;
            Platform.runLater(() -> {
                engine.getLoadWorker().cancel();
                DesktopIntegration.openUrl(location);
            });
        });
        // Touchpad pinch (delivered by the app as a ZoomEvent): zoom where the fingers are
        view.addEventFilter(ZoomEvent.ZOOM, event -> {
            call("zoomBy", event.getZoomFactor(), event.getX(), event.getY());
            event.consume();
        });
        acceptDroppedFiles();

        Rectangle2D screen = Screen.getPrimary().getVisualBounds();
        Scene scene = new Scene(root, Math.min(1280, screen.getWidth() * 0.92), Math.min(900, screen.getHeight() * 0.94));
        scene.addEventFilter(KeyEvent.KEY_PRESSED, this::onShortcut);
        if (WindowModes.ownerNeeded(owner)) stage.initOwner(owner);
        stage.setScene(scene);
        stage.setTitle(title + " - Lavagna - Post Manager");
        stage.getIcons().addAll(new Image("org/uygar/images/app_icon_64.png"), new Image("org/uygar/images/app_icon_32.png"));
        WindowModes.install(stage, scene, "document_editor");
        WindowModes.doubleClickMaximizes(stage, root.getTop());
        stage.getProperties().put(DocumentEditor.SAVE_IF_MODIFIED, (BooleanSupplier) this::saveIfModified);
        stage.getProperties().put(DocumentEditor.SAVE_AND_CLOSE, (BooleanSupplier) this::saveAndClose);
        stage.setOnCloseRequest(event -> {
            if (!confirmClose()) event.consume();
        });
        // Closed without asking (e.g. with the post-it editor it was opened from): saved, never lost
        stage.addEventHandler(WindowEvent.WINDOW_HIDING, event -> {
            if (!discarded) saveIfModified();
        });
        Timeline refresh = new Timeline(new KeyFrame(Duration.seconds(1), e -> {
            refreshStatus();
            writeDraftIfChanged();
        }));
        refresh.setCycleCount(Timeline.INDEFINITE);
        refresh.play();
        stage.setOnHidden(e -> refresh.stop());
    }

    private Node buildToolbar() {
        Rectangle swatch = new Rectangle(14, 14, colore == null ? Colore.GIALLO.postItColor : colore.postItColor);
        swatch.setArcWidth(5);
        swatch.setArcHeight(5);
        swatch.getStyleClass().add("swatch");
        Label name = new Label(title);
        name.getStyleClass().add("toolbar-title");

        Button undo = toolbarButton("↶", "Annulla (Ctrl+Z)", () -> call("undo"));
        Button redo = toolbarButton("↷", "Ripeti (Ctrl+Maiusc+Z)", () -> call("redo"));
        HBox history = new HBox(undo, redo);
        history.getStyleClass().add("segmented");

        dark.setTooltip(new Tooltip("Scuro: lavagna e barre scure"));
        dark.setFocusTraversable(false);
        dark.setOnAction(e -> {
            WindowModes.putBoolean(DARK, dark.isSelected());
            call("setDark", dark.isSelected());
            if (restyleWindow != null) restyleWindow.run();
            applyDarkChrome();
        });
        Button fit = toolbarButton("⤢", "Mostra tutta la lavagna (Maiusc+1)", () -> call("fit"));
        Button fullScreen = toolbarButton("⛶", "Schermo intero (F11, Esc per uscire)", () -> WindowModes.toggleFullScreen(stage));
        HBox viewBox = new HBox(dark, fit, fullScreen);
        viewBox.getStyleClass().add("segmented");

        Button sync = toolbarButton("⟳", "Salva e sincronizza subito con l'altro PC", this::saveAndSync);
        Button save = new Button("Salva");
        save.getStyleClass().add("accent");
        save.setTooltip(new Tooltip("Salva (Ctrl+S)"));
        save.setFocusTraversable(false);
        save.setOnAction(e -> save());

        MenuButton more = new MenuButton("⋯");
        more.setFocusTraversable(false);
        more.setTooltip(new Tooltip("Altro"));
        MenuItem importItem = new MenuItem("Importa un documento come pagina...  (Ctrl+O)");
        importItem.setOnAction(e -> importDocument());
        MenuItem imageItem = new MenuItem("Inserisci un'immagine...  (I)");
        imageItem.setOnAction(e -> chooseImages());
        MenuItem export = new MenuItem("Esporta come pagina HTML...  (Ctrl+Maiusc+E)");
        export.setOnAction(e -> exportHtml());
        MenuItem classic = new MenuItem("Apri nell'editor classico (pagina)");
        classic.setOnAction(e -> openClassic());
        MenuItem keys = new MenuItem("Scorciatoie  (F1)");
        keys.setOnAction(e -> showShortcuts());
        more.getItems().addAll(imageItem, importItem, export, new SeparatorMenuItem(), classic, new SeparatorMenuItem(), keys);
        more.setOnShowing(e -> classic.setDisable(!wasPage && lastSavedBody != null && DocumentHtml.isBoard(lastSavedBody)));

        MenuButton ai = new MenuButton();
        ai.setFocusTraversable(false);
        // symbol and colors of the assistant (Settings), followed while the editor is open
        javafx.beans.InvalidationListener aiLook = obs -> {
            org.uygar.postit.assistant.AssistantLook look = org.uygar.postit.assistant.AssistantLook.get();
            if (!ai.isDisabled()) ai.setText(look.symbol + " AI");
            ai.setStyle("-fx-background-color: " + look.gradient() + "; -fx-background-radius: 16;"
                    + " -fx-text-fill: white; -fx-font-weight: bold; -fx-mark-color: white; -fx-padding: 2 6 2 8; -fx-cursor: hand;");
        };
        aiLook.invalidated(null);
        ai.getProperties().put("lookListener", aiLook);
        org.uygar.postit.assistant.AssistantLook.property().addListener(new javafx.beans.WeakInvalidationListener(aiLook));
        ai.setTooltip(new Tooltip(TOOLTIP_AI));
        MenuItem links = new MenuItem("Aggiungi link agli articoli...");
        links.setOnAction(e -> addLinks(ai));
        MenuItem check = new MenuItem("Controlla errori, fatti e fonti...");
        check.setOnAction(e -> askAbout(org.uygar.postit.assistant.MarxistAssistant.Task.CHECK));
        MenuItem rework = new MenuItem("Chiedi all'assistente su questo testo...");
        rework.setOnAction(e -> askAbout(org.uygar.postit.assistant.MarxistAssistant.Task.REWORK));
        ai.getItems().addAll(check, links, new SeparatorMenuItem(), rework);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        Button find = toolbarButton("Cerca", "Cerca una parola o una frase nel documento (Ctrl+F)", () -> findBar.show(null));
        HBox toolbar = new HBox(10, swatch, name, spacer, find, history, viewBox, ai, sync, save, more);
        toolbar.setAlignment(Pos.CENTER_LEFT);
        toolbar.getStyleClass().add("document-toolbar");
        return toolbar;
    }

    private static final String TOOLTIP_AI = "L'assistente su questo documento (lo legge soltanto)";

    /**
     * AI button › Controlla / Chiedi: the assistant window opens on the text of this document. Controlla starts at once
     * (errors, doubtful facts, which articles support it); Chiedi waits for what to do with the text. The document is
     * only read.
     */
    private void askAbout(org.uygar.postit.assistant.MarxistAssistant.Task task) {
        if (!ready) return;
        var service = org.uygar.postit.Main.current().map(org.uygar.postit.Main::getIntegrationService);
        if (service.isEmpty()) return;
        Object read = call("plainText");
        String text = read == null ? "" : read.toString().strip();
        if (text.isBlank()) {
            Dialogs.info(stage, "Niente da controllare", "Il documento non ha ancora testo.");
            return;
        }
        if (task == org.uygar.postit.assistant.MarxistAssistant.Task.CHECK)
            org.uygar.postit.assistant.AssistantWindow.showFor(stage, service.get().getOllama(), task, text);
        else
            org.uygar.postit.assistant.AssistantWindow.showWith(stage, service.get().getOllama(), task, text);
    }

    /**
     * AI button › Aggiungi link: the assistant reads the text of the board and proposes links to marxist.com articles on
     * exact phrases of it; the board wraps those phrases in links and changes nothing else (it checks), as one step
     * of undo. Nothing is saved until the user saves.
     */
    private void addLinks(MenuButton ai) {
        if (!ready) return;
        var service = org.uygar.postit.Main.current().map(org.uygar.postit.Main::getIntegrationService);
        if (service.isEmpty()) return;
        Object read = call("plainText");
        String text = read == null ? "" : read.toString();
        if (text.isBlank()) {
            Dialogs.info(stage, "Niente da collegare", "La lavagna non ha ancora testo.");
            return;
        }
        TextInputDialog ask = new TextInputDialog();
        ask.initOwner(stage);
        ask.setTitle("Aggiungi link");
        ask.setHeaderText("Link agli articoli sulle frasi del tuo testo");
        ask.setContentText("Su cosa? (facoltativo)");
        Dialogs.style(ask.getDialogPane());
        java.util.Optional<String> wish = ask.showAndWait();
        if (wish.isEmpty()) return;
        String label = ai.getText();
        ai.setDisable(true);
        ai.setText(org.uygar.postit.assistant.AssistantLook.get().symbol + " AI…");
        Thread worker = new Thread(() -> {
            try {
                var result = new org.uygar.postit.assistant.LinkAdder(service.get().getOllama()).add(text, wish.get(),
                        message -> Platform.runLater(() -> ai.setTooltip(new Tooltip(message))));
                com.google.gson.JsonArray json = new com.google.gson.JsonArray();
                for (var link : result.links) {
                    com.google.gson.JsonObject item = new com.google.gson.JsonObject();
                    item.addProperty("phrase", link.phrase);
                    item.addProperty("url", link.url);
                    json.add(item);
                }
                Platform.runLater(() -> {
                    ai.setDisable(false);
                    ai.setText(label);
                    ai.setTooltip(new Tooltip(TOOLTIP_AI));
                    if (!stage.isShowing()) return;
                    Object answer = result.links.isEmpty() ? 0 : call("addLinks", json.toString());
                    int placed = answer instanceof Number ? ((Number) answer).intValue() : 0;
                    if (placed < 0) {
                        Dialogs.info(stage, "Nessun link aggiunto", "Mettere i link avrebbe cambiato il testo: la lavagna è rimasta com'era.");
                        return;
                    }
                    if (placed == 0) {
                        Dialogs.info(stage, "Nessun link aggiunto", "Non ho trovato frasi su cui mettere un link con sicurezza. Il testo è com'era.");
                        return;
                    }
                    StringBuilder list = new StringBuilder();
                    for (var link : result.links) list.append("• \"").append(link.phrase).append("\" → ").append(link.title).append('\n');
                    Dialogs.info(stage, placed + (placed == 1 ? " link aggiunto" : " link aggiunti"),
                            list + "\nIl testo è identico a prima (controllato): solo i link in più. "
                                    + "Ctrl+Z li toglie tutti insieme. Salva per tenerli.");
                });
            } catch (Exception e) {
                Platform.runLater(() -> {
                    ai.setDisable(false);
                    ai.setText(label);
                    if (stage.isShowing()) Dialogs.error(stage, "Link non aggiunti", String.valueOf(e.getMessage()));
                });
            }
        }, "assistente-link");
        worker.setDaemon(true);
        worker.start();
    }

    private Button toolbarButton(String text, String tooltip, Runnable action) {
        Button button = new Button(text);
        button.setTooltip(new Tooltip(tooltip));
        button.setFocusTraversable(false);
        button.setOnAction(e -> action.run());
        return button;
    }

    private Node buildStatusBar() {
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        Label hint = new Label("Tasto destro: tutti gli strumenti  ·  Doppio clic: scrivi  ·  Spazio + trascina: spostati  ·  F1: scorciatoie");
        hint.getStyleClass().add("muted");
        HBox bar = new HBox(12, status, spacer, hint, counter);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.getStyleClass().add("document-statusbar");
        status.getStyleClass().add("muted");
        counter.getStyleClass().add("muted");
        return bar;
    }

    private void applyDarkChrome() {
        root.getStyleClass().remove("dark-page");
        if (dark.isSelected()) root.getStyleClass().add("dark-page");
    }

    // ------------------------------------------------------------------ the board page

    private void onPageReady() {
        if (ready) return;
        ready = true;
        try {
            // only what is on the board gets dark colors, not the tools around it
            engine.executeScript(DocumentHtml.DARK_SCRIPT.replace("document.body.querySelectorAll(", "(document.getElementById('pm-els') || document.body).querySelectorAll(")
                    .replace("observer.observe(document.body,", "observer.observe(document.getElementById('pm-els') || document.body,"));
        } catch (RuntimeException ignored) {
        }
        String stored = storage.load();
        String body = stored == null || stored.isBlank() ? "" : DocumentHtml.bodyOf(stored);
        String mode;
        if (DocumentHtml.isBoard(body)) mode = "board";
        else if (!DocumentHtml.isEmpty(body)) {
            mode = "page";
            wasPage = true;
        } else {
            body = seed(seedTitle, seedText);
            mode = body.isEmpty() ? "board" : "seed";
        }
        call("setDark", dark.isSelected());
        call("setGrid", !WindowModes.getBoolean(GRID_OFF));
        call("load", body, mode);
        openedBody = currentBody();
        // Opening converts nothing: the board counts as saved until something is changed
        lastSavedBody = stored == null || stored.isBlank() ? null : openedBody;
        status.setText(lastSavedBody == null ? "Nuova lavagna" : wasPage ? "Documento aperto come pagina sulla lavagna" : "Salvato");
        view.requestFocus();
        Platform.runLater(this::offerDraft);
        String query = FIND_ON_OPEN.remove(key);
        if (query != null) Platform.runLater(() -> findNowOrLater(query));
    }

    /**
     * Searches the query in the document of {@code key} (open or just opened): the find bar opens with the matches
     * marked. Several words that are not together in the text: the longest of them is searched.
     */
    public static void findOnOpen(String key, String query) {
        if (query == null || query.isBlank()) return;
        Object find = SingleWindows.get(DocumentEditor.EDITOR + key).map(stage -> stage.getProperties().get(FIND)).orElse(null);
        if (find instanceof Consumer) {
            @SuppressWarnings("unchecked") Consumer<String> consumer = (Consumer<String>) find;
            consumer.accept(query);
        } else FIND_ON_OPEN.put(key, query);
    }

    private void findNowOrLater(String query) {
        if (!ready) {
            FIND_ON_OPEN.put(key, query);
            return;
        }
        String text = query.strip();
        if ("0/0".equals(String.valueOf(call("find", text, false, 0)))) {
            String longest = text;
            for (String word : text.split("\\s+")) if (word.length() > 0 && (longest.equals(text) || word.length() > longest.length())) longest = word;
            text = longest;
        }
        findBar.show(text);
    }

    private static String seed(String seedTitle, String seedText) {
        StringBuilder body = new StringBuilder();
        if (seedTitle != null && !seedTitle.isBlank())
            body.append("<h3>").append(DocumentHtml.escape(seedTitle)).append("</h3>");
        if (seedText != null && !seedText.isBlank())
            for (String paragraph : seedText.split("\\R"))
                body.append("<p>").append(paragraph.isBlank() ? "<br>" : DocumentHtml.escape(paragraph)).append("</p>");
        return body.toString();
    }

    private Object call(String function, Object... args) {
        if (!ready) return null;
        try {
            JSObject board = (JSObject) engine.executeScript("window.pmBoard");
            return board.call(function, args);
        } catch (RuntimeException e) {
            System.err.println("Lavagna: " + function + " non riuscito: " + e);
            return null;
        }
    }

    private boolean isWriting() {
        return Boolean.TRUE.equals(call("isEditingText"));
    }

    private String currentBody() {
        long v = versionOfBoard();
        if (v != cachedVersion) {
            Object body = call("serialize");
            cachedBody = body == null ? "" : body.toString();
            cachedVersion = v;
        }
        return cachedBody;
    }

    private long versionOfBoard() {
        if (!ready) return -1;
        try {
            Object v = engine.executeScript("window.pmBoard.version");
            return v instanceof Number ? ((Number) v).longValue() : -1;
        } catch (RuntimeException e) {
            return -1;
        }
    }

    private boolean isDirty() {
        if (!ready) return false;
        String body = currentBody();
        if (lastSavedBody == null) return !DocumentHtml.isEmpty(body);
        return !lastSavedBody.equals(body);
    }

    /** Messages from the board: alert("pm:command:argument"). */
    private void onMessage(String data) {
        if (data == null || !data.startsWith("pm:")) return;
        String rest = data.substring(3);
        int colon = rest.indexOf(':');
        String command = colon < 0 ? rest : rest.substring(0, colon);
        String argument = colon < 0 ? "" : rest.substring(colon + 1);
        if (command.equals("changed")) return;
        // After the script call: a dialog opened inside it can freeze JavaFX on GTK
        Platform.runLater(() -> {
            switch (command) {
                case "image" -> chooseImages();
                case "import" -> importDocument();
                case "paste" -> paste();
                case "pastetext" -> pasteWhileWriting(false);
                case "pasteplain" -> pasteWhileWriting(true);
                case "copy" -> copy(false);
                case "cut" -> copy(true);
                case "copytext" -> copyText();
                case "open" -> {
                    if (argument.matches("(?i)(https?|mailto):.*")) DesktopIntegration.openUrl(argument);
                }
                case "grid" -> WindowModes.putBoolean(GRID_OFF, !Boolean.parseBoolean(argument));
                default -> {
                }
            }
        });
    }

    // ------------------------------------------------------------------ keys

    private void onShortcut(KeyEvent event) {
        KeyCode code = event.getCode();
        Runnable action = null;
        boolean writing = ready && view.isFocused() && isWriting();
        if (code == KeyCode.F1) action = this::showShortcuts;
        else if (code == KeyCode.F3) action = () -> {
            if (findBar.isOpen()) findBar.find(event.isShiftDown() ? -1 : 1);
            else findBar.show(null);
        };
        else if (event.isShortcutDown() && !event.isAltDown()) {
            if (code == KeyCode.F) action = () -> findBar.show(null);
            else if (code == KeyCode.S) action = this::save;
            else if (code == KeyCode.W) action = this::requestClose;
            else if (code == KeyCode.O) action = this::importDocument;
            else if (code == KeyCode.E && event.isShiftDown()) action = this::exportHtml;
            else if (code == KeyCode.V && view.isFocused()) {
                Clipboard clipboard = Clipboard.getSystemClipboard();
                if (writing) {
                    // text goes in the text being written (the page does that); pictures and files on the board
                    if (event.isShiftDown()) action = () -> pasteWhileWriting(true);
                    else if (hasImagesOrFiles(clipboard)) action = this::paste;
                } else action = this::paste;
            } else if ((code == KeyCode.C || code == KeyCode.X) && view.isFocused() && !writing) {
                if (Boolean.TRUE.equals(call("hasSelection"))) {
                    boolean cut = code == KeyCode.X;
                    action = () -> copy(cut);
                }
            }
        }
        if (action == null) return;
        Platform.runLater(action);
        event.consume();
    }

    private void requestClose() {
        if (confirmClose()) stage.hide();
    }

    private void showShortcuts() {
        Dialogs.shortcuts(stage, "Lavagna",
                new String[]{"Strumenti (anche dal tasto destro e dalla barra in basso)"},
                new String[]{"V  ·  H", "Seleziona  ·  Mano (sposta la lavagna)"},
                new String[]{"T  ·  S", "Testo  ·  Nota adesiva"},
                new String[]{"R  ·  O", "Rettangolo  ·  Ellisse"},
                new String[]{"C", "Connettore (oppure trascina uno dei punti blu di un elemento)"},
                new String[]{"P  ·  M  ·  E", "Penna  ·  Evidenziatore (Maiusc: linea dritta)  ·  Gomma"},
                new String[]{"I", "Immagine (oppure incollala o trascinala sulla lavagna)"},
                new String[]{"Doppio clic su uno strumento", "Lo tiene attivo per più elementi"},
                new String[]{"Muoversi"},
                new String[]{"Due dita · rotellina", "Scorri la lavagna (Maiusc: in orizzontale)"},
                new String[]{"Spazio + trascina · tasto centrale", "Sposta la lavagna"},
                new String[]{"Ctrl + rotellina · pizzico", "Zoom dove si trova il puntatore"},
                new String[]{"Maiusc+1  ·  Maiusc+2  ·  Ctrl+0", "Tutta la lavagna  ·  La selezione  ·  100%"},
                new String[]{"Elementi"},
                new String[]{"Doppio clic · Invio", "Scrivi nell'elemento (Esc per finire)"},
                new String[]{"Doppio clic sulla lavagna", "Nuovo testo lì"},
                new String[]{"Maiusc+clic · trascina sul vuoto", "Seleziona più elementi"},
                new String[]{"Alt + trascina", "Trascina una copia"},
                new String[]{"Frecce (Maiusc: 10 px)", "Sposta di poco"},
                new String[]{"Ctrl+C · Ctrl+X · Ctrl+V · Ctrl+D", "Copia, taglia, incolla, duplica"},
                new String[]{"Canc", "Elimina"},
                new String[]{"Ctrl+]  ·  Ctrl+[", "Porta avanti  ·  indietro (Maiusc: in primo piano / in fondo)"},
                new String[]{"Ctrl+Maiusc+L", "Blocca / sblocca"},
                new String[]{"Ctrl+Z  ·  Ctrl+Maiusc+Z", "Annulla  ·  Ripeti"},
                new String[]{"Testo"},
                new String[]{"Ctrl+B · Ctrl+I · Ctrl+U", "Grassetto, corsivo, sottolineato"},
                new String[]{"Ctrl+K", "Link"},
                new String[]{"Documento"},
                new String[]{"Ctrl+F  ·  F3", "Cerca nel documento (Invio: successivo, Maiusc+Invio: precedente)"},
                new String[]{"Ctrl+S", "Salva"},
                new String[]{"Ctrl+O", "Importa un documento come pagina"},
                new String[]{"Ctrl+W", "Chiudi"},
                new String[]{"F11 · Esc", "Schermo intero, esci"});
    }

    // ------------------------------------------------------------------ clipboard

    private static boolean hasImagesOrFiles(Clipboard clipboard) {
        if (clipboard.hasContent(BOARD_FORMAT)) return false;
        if (clipboard.hasFiles() && clipboard.getFiles().stream().anyMatch(f -> DocumentEditor.isImageFile(f) || DocumentImport.isDocument(f)))
            return true;
        return clipboard.hasImage() && !clipboard.hasString();
    }

    private void paste() {
        Clipboard clipboard = Clipboard.getSystemClipboard();
        if (clipboard.hasContent(BOARD_FORMAT)) {
            call("pasteBoard", String.valueOf(clipboard.getContent(BOARD_FORMAT)));
            return;
        }
        if (clipboard.hasFiles()) {
            List<File> files = clipboard.getFiles();
            List<File> images = files.stream().filter(DocumentEditor::isImageFile).toList();
            List<File> documents = DocumentEditor.documentsIn(files);
            if (!images.isEmpty() || !documents.isEmpty()) {
                if (!images.isEmpty()) addImageFiles(images);
                if (!documents.isEmpty()) importFiles(documents);
                return;
            }
        }
        if (clipboard.hasImage() && !clipboard.hasString()) {
            Image image = clipboard.getImage();
            Optional<String> data = image == null || image.isError() ? Optional.empty() : DocumentEditor.dataUrl(image);
            if (data.isEmpty()) {
                Dialogs.error(stage, "Impossibile incollare l'immagine", "L'immagine copiata non si può leggere o supera 6 MB.");
                return;
            }
            call("addImages", json(List.of(data.get())));
            return;
        }
        if (clipboard.hasHtml() || clipboard.hasString()) {
            String text = clipboard.hasString() ? clipboard.getString() : "";
            String html = clipboard.hasHtml() ? cleanHtml(clipboard.getHtml()) : null;
            if (text.isBlank() && (html == null || DocumentHtml.isEmpty(html))) return;
            call("pasteText", text, html);
        }
    }

    private void pasteWhileWriting(boolean plain) {
        Clipboard clipboard = Clipboard.getSystemClipboard();
        if (!plain && clipboard.hasHtml()) call("insertHtml", cleanHtml(clipboard.getHtml()));
        else if (clipboard.hasString()) call("insertText", clipboard.getString());
    }

    // Copied web pages carry a whole document: only what is inside the body is kept
    private static String cleanHtml(String html) {
        if (html == null) return null;
        String body = DocumentHtml.bodyOf(html);
        return body.replaceAll("(?is)<(script|style|meta|link)[^>]*>.*?</\\1>", "").replaceAll("(?is)<(meta|link)[^>]*>", "")
                .replaceAll("<!--(StartFragment|EndFragment)-->", "");
    }

    private void copy(boolean cut) {
        Object data = call("copyPayload");
        if (data == null || data.toString().isEmpty()) return;
        ClipboardContent content = new ClipboardContent();
        content.put(BOARD_FORMAT, data.toString());
        Object text = call("copyText");
        content.putString(text == null ? "" : text.toString());
        Clipboard.getSystemClipboard().setContent(content);
        if (cut) call("cut");
    }

    private void copyText() {
        Object text = call("copyText");
        ClipboardContent content = new ClipboardContent();
        content.putString(text == null ? "" : text.toString());
        Clipboard.getSystemClipboard().setContent(content);
        notice("Testo copiato", 3000);
    }

    // ------------------------------------------------------------------ images and documents

    private void chooseImages() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Inserisci immagini");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Immagini", "*.png", "*.jpg", "*.jpeg", "*.gif", "*.bmp"));
        if (lastFolder != null && lastFolder.isDirectory()) chooser.setInitialDirectory(lastFolder);
        List<File> files = chooser.showOpenMultipleDialog(stage);
        if (files == null || files.isEmpty()) return;
        lastFolder = files.get(0).getParentFile();
        addImageFiles(files);
    }

    private void addImageFiles(List<File> files) {
        List<String> data = new ArrayList<>();
        List<String> tooBig = new ArrayList<>();
        for (File file : files) {
            if (!DocumentEditor.isImageFile(file)) continue;
            if (file.length() > DocumentEditor.MAX_IMAGE_BYTES) {
                tooBig.add(file.getName());
                continue;
            }
            try {
                String name = file.getName().toLowerCase();
                String mime = name.endsWith(".png") ? "image/png" : name.endsWith(".gif") ? "image/gif"
                        : name.endsWith(".bmp") ? "image/bmp" : "image/jpeg";
                data.add("data:" + mime + ";base64," + Base64.getEncoder().encodeToString(Files.readAllBytes(file.toPath())));
            } catch (IOException e) {
                Dialogs.error(stage, "Impossibile leggere l'immagine", file.getName() + ": " + e.getMessage());
            }
        }
        if (!data.isEmpty()) call("addImages", json(data));
        if (!tooBig.isEmpty())
            Dialogs.error(stage, "Immagine troppo grande", "Scegli immagini più piccole di 6 MB: " + String.join(", ", tooBig));
    }

    private static String json(List<String> values) {
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) out.append(',');
            out.append('"').append(values.get(i).replace("\\", "\\\\").replace("\"", "\\\"")).append('"');
        }
        return out.append(']').toString();
    }

    private void acceptDroppedFiles() {
        view.addEventFilter(DragEvent.DRAG_OVER, event -> {
            Dragboard board = event.getDragboard();
            if (board.hasFiles() && board.getFiles().stream().anyMatch(f -> DocumentEditor.isImageFile(f) || DocumentImport.isDocument(f))) {
                event.acceptTransferModes(TransferMode.COPY);
                event.consume();
            }
        });
        view.addEventFilter(DragEvent.DRAG_DROPPED, event -> {
            Dragboard board = event.getDragboard();
            if (!board.hasFiles()) return;
            List<File> files = List.copyOf(board.getFiles());
            List<File> images = files.stream().filter(DocumentEditor::isImageFile).toList();
            List<File> documents = DocumentEditor.documentsIn(files);
            if (images.isEmpty() && documents.isEmpty()) return;
            event.setDropCompleted(true);
            event.consume();
            double x = event.getX(), y = event.getY();
            Platform.runLater(() -> {
                call("setPendingPointAt", x, y);
                if (!images.isEmpty()) addImageFiles(images);
                if (!documents.isEmpty()) importFiles(documents);
            });
        });
    }

    private void importDocument() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Importa un documento come pagina della lavagna");
        chooser.getExtensionFilters().addAll(
                new FileChooser.ExtensionFilter("Documenti (ODT, Word, PDF, RTF, HTML, testo...)", DocumentImport.patterns()),
                new FileChooser.ExtensionFilter("PDF", "*.pdf"),
                new FileChooser.ExtensionFilter("Testo, Markdown, HTML", "*.txt", "*.md", "*.markdown", "*.html", "*.htm"));
        if (lastFolder != null && lastFolder.isDirectory()) chooser.setInitialDirectory(lastFolder);
        List<File> files = chooser.showOpenMultipleDialog(stage);
        if (files == null || files.isEmpty()) return;
        lastFolder = files.get(0).getParentFile();
        importFiles(files);
    }

    /** Each document becomes a page on the board (read in the background). */
    private void importFiles(List<File> files) {
        if (files.isEmpty()) return;
        String names = files.stream().map(File::getName).collect(java.util.stream.Collectors.joining(", "));
        notice("Importazione di " + names + "...", Long.MAX_VALUE);
        Thread worker = new Thread(() -> {
            List<String> pages = new ArrayList<>();
            List<String> failed = new ArrayList<>();
            for (File file : files) {
                try {
                    pages.add(DocumentImport.toHtml(file).html);
                } catch (Exception | OutOfMemoryError e) {
                    failed.add(file.getName() + ": " + (e.getMessage() == null ? e.toString() : e.getMessage()));
                }
            }
            Platform.runLater(() -> {
                if (!stage.isShowing()) return;
                for (String page : pages) call("addPage", page);
                notice(pages.isEmpty() ? null : "Importato: " + names, 5000);
                if (!failed.isEmpty()) Dialogs.error(stage, "Importazione non riuscita", String.join("\n", failed));
            });
        }, "board-import");
        worker.setDaemon(true);
        worker.start();
    }

    private void exportHtml() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Esporta la lavagna");
        chooser.setInitialFileName(title.replaceAll("[\\\\/:*?\"<>|]", "_") + ".html");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Pagina web", "*.html"));
        File file = chooser.showSaveDialog(stage);
        if (file == null) return;
        try {
            Files.writeString(file.toPath(), DocumentHtml.standalone(title, currentBody()), StandardCharsets.UTF_8);
            notice("Esportato in " + file.getName(), 5000);
        } catch (IOException e) {
            Dialogs.error(stage, "Esportazione non riuscita", e.getMessage());
        }
    }

    /** The page editor of before, for a document that is not a board yet. */
    private void openClassic() {
        if (isDirty() && !Dialogs.confirm(stage, "Editor classico", "Le modifiche fatte sulla lavagna non saranno salvate.",
                "Il documento si apre come pagina nell'editor classico, com'era prima delle lavagne.", "Apri", "Annulla"))
            return;
        discarded = true;
        Drafts.set_aside(draft);
        stage.hide();
        DocumentEditor.openClassic(key, owner, title, colore, seedTitle, seedText, storage, onLinksFound);
    }

    // ------------------------------------------------------------------ saving

    private boolean save() {
        if (!ready) return false;
        call("stopEditing");
        String body = currentBody();
        String html = DocumentHtml.page(body, false);
        if (!storage.save(html)) {
            Dialogs.error(stage, "Documento non salvato", "Non è stato possibile salvare la lavagna.");
            return false;
        }
        lastSavedBody = body;
        wasPage = false;
        Drafts.delete(draft);
        lastDraftBody = null;
        notice = null;
        status.setText("Salvato alle " + LocalTime.now().format(TIME));
        if (onLinksFound != null) onLinksFound.accept(ContentStore.linksIn(html));
        return true;
    }

    private void saveAndSync() {
        if (!save()) return;
        notice("Sincronizzazione...", Long.MAX_VALUE);
        org.uygar.postit.sync.PcSync.syncNow((ok, text) -> {
            if (ok) notice("Salvato e sincronizzato alle " + LocalTime.now().format(TIME), 15_000);
            else {
                notice("Sincronizzazione non riuscita", 15_000);
                Dialogs.error(stage, "Sincronizzazione non riuscita", text);
            }
        });
    }

    private boolean saveIfModified() {
        try {
            return !isDirty() || save();
        } catch (RuntimeException e) {
            System.err.println("Lavagna: salvataggio alla chiusura non riuscito: " + e);
            return false;
        }
    }

    private boolean saveAndClose() {
        if (isDirty() && !save()) return false;
        stage.hide();
        return true;
    }

    private boolean confirmClose() {
        if (!isDirty()) return true;
        ButtonType saveButton = new ButtonType("Salva", ButtonBar.ButtonData.YES);
        ButtonType discard = new ButtonType("Non salvare", ButtonBar.ButtonData.NO);
        ButtonType cancel = new ButtonType("Annulla", ButtonBar.ButtonData.CANCEL_CLOSE);
        Alert alert = Dialogs.build(Alert.AlertType.CONFIRMATION, stage, "Lavagna modificata",
                "Vuoi salvare le modifiche alla lavagna?", "Se non salvi, le modifiche andranno perse.");
        alert.getButtonTypes().setAll(saveButton, discard, cancel);
        Optional<ButtonType> choice = alert.showAndWait();
        if (choice.isEmpty() || choice.get() == cancel) return false;
        if (choice.get() == discard) {
            discarded = true;
            Drafts.set_aside(draft);
            return true;
        }
        return save();
    }

    // Every 3 seconds at most, while there are unsaved changes: survives a crash or a force-quit
    private void writeDraftIfChanged() {
        if (discarded || !ready || !stage.isShowing() || System.currentTimeMillis() - lastDraftWrite < 3000) return;
        try {
            if (!isDirty()) return;
            String body = currentBody();
            if (body.equals(openedBody) || body.equals(lastDraftBody)) return;
            if (Drafts.write(draft, DocumentHtml.page(body, false))) {
                lastDraftBody = body;
                lastDraftWrite = System.currentTimeMillis();
            }
        } catch (RuntimeException e) {
            System.err.println("Lavagna: copia di sicurezza non riuscita: " + e);
        }
    }

    private void offerDraft() {
        Optional<String> saved = Drafts.read(draft);
        if (saved.isEmpty()) return;
        String draftBody = DocumentHtml.bodyOf(saved.get());
        if (DocumentHtml.isEmpty(draftBody) || draftBody.equals(currentBody()) || draftBody.equals(lastSavedBody)) {
            Drafts.delete(draft);
            return;
        }
        String when = Drafts.modified(draft);
        ButtonType restore = new ButtonType("Ripristina", ButtonBar.ButtonData.YES);
        ButtonType ignore = new ButtonType("Tieni la versione salvata", ButtonBar.ButtonData.NO);
        Alert alert = Dialogs.build(Alert.AlertType.WARNING, stage, "Modifiche non salvate",
                "Questo documento ha modifiche non salvate" + (when.isEmpty() ? "" : " (" + when + ")") + ".",
                "L'app è stata chiusa prima che venissero salvate (es. chiusura forzata).\n"
                        + "Ripristinandole sostituiscono la versione salvata: premi poi Salva per tenerle.\n"
                        + "Se le scarti, una copia resta comunque in " + Drafts.folder() + ".");
        alert.getButtonTypes().setAll(restore, ignore);
        Optional<ButtonType> choice = alert.showAndWait();
        if (choice.isPresent() && choice.get() == restore) {
            call("load", draftBody, DocumentHtml.isBoard(draftBody) ? "board" : "page");
            lastDraftBody = currentBody();
            notice("Modifiche ripristinate: premi Salva per tenerle", 8000);
        } else {
            Drafts.set_aside(draft);
        }
    }

    // ------------------------------------------------------------------ status

    private void notice(String text, long millis) {
        notice = text;
        noticeUntil = millis == Long.MAX_VALUE ? Long.MAX_VALUE : System.currentTimeMillis() + millis;
        if (text != null) status.setText(text);
        else refreshStatus();
    }

    private void refreshStatus() {
        if (!ready) return;
        if (notice != null && System.currentTimeMillis() < noticeUntil) {
            status.setText(notice);
        } else {
            notice = null;
            if (!isDirty()) {
                if (lastSavedBody != null && !status.getText().startsWith("Salvato") && !wasPage) status.setText("Salvato");
            } else status.setText("Modifiche non salvate");
        }
        Object count = call("textCount");
        if (count != null) {
            String[] parts = count.toString().split(" ");
            if (parts.length == 2) counter.setText(parts[0] + (parts[0].equals("1") ? " parola" : " parole") + "  ·  " + parts[1] + " caratteri");
        }
    }
}
