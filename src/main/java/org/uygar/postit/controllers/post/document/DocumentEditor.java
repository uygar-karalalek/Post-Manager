package org.uygar.postit.controllers.post.document;

import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Rectangle2D;
import javafx.print.PrinterJob;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.image.PixelReader;
import javafx.scene.input.Clipboard;
import javafx.scene.input.DragEvent;
import javafx.scene.input.Dragboard;
import javafx.scene.input.TransferMode;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.ScrollEvent;
import javafx.scene.input.ZoomEvent;
import javafx.scene.layout.*;
import javafx.scene.shape.Rectangle;
import javafx.scene.web.HTMLEditor;
import javafx.scene.web.WebView;
import javafx.stage.FileChooser;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.stage.WindowEvent;
import javafx.util.Duration;
import org.uygar.postit.controllers.application.utils.Dialogs;
import org.uygar.postit.post.attachments.ContentStore;
import org.uygar.postit.post.attachments.WebLink;
import org.uygar.postit.post.properties.Colore;
import org.uygar.postit.system.DesktopIntegration;
import org.uygar.postit.system.ThemeRegistry;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Writes a post-it as a document, like in a word processor: fonts, sizes, bold,
 * italic, underline, colors, alignment, lists, headings (from the built-in
 * HTMLEditor), plus images, tables, links and horizontal lines.
 * The document is kept as HTML.
 */
public class DocumentEditor {

    /** Where the document comes from and goes to. */
    public interface Storage {
        String load();

        boolean save(String html);
    }

    static final String EDITOR = "document-editor:";
    private static final String SHADOW = "selection-shadow";
    private static final String OPEN_LINK = "post-manager:open-link:";
    static final long MAX_IMAGE_BYTES = 6 * 1024 * 1024;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    private final Storage storage;
    private final Consumer<List<WebLink>> onLinksFound;
    private final String title;

    private final Stage stage = new Stage();
    private final HTMLEditor editor = new HTMLEditor();
    private final Label status = new Label();
    private final Label counter = new Label();
    private final FindBar findBar = new FindBar(this::webView, this::focusPage);
    private static final String FULL_PAGE = "document_full_page";
    private static final String DARK_PAGE = "document_dark", AMBIENT_OFF = "document_ambient_off";
    private final ToggleButton darkPage = new ToggleButton("☾");
    private final ToggleButton ambient = new ToggleButton("✦");
    private Runnable restyleWindow;
    private javafx.scene.Parent windowRoot;
    private final ToggleButton fullPage = new ToggleButton("Pagina intera");
    private static final double MIN_ZOOM = 0.5, MAX_ZOOM = 3, ZOOM_STEP = 0.1;
    // The zoom chosen last time is kept for the next document
    private static double lastZoom = 1;
    private final javafx.beans.property.DoubleProperty zoom = new javafx.beans.property.SimpleDoubleProperty(lastZoom);
    private String lastSavedBody;
    // Copy on disk of the text not saved yet: survives a force-quit or a crash
    private final java.nio.file.Path draft;
    private String lastDraftBody;
    // As it was when opened (the saved document, or the post-it text it starts from)
    private String openedBody;
    private long lastDraftWrite;
    // The user chose "Non salvare"
    private boolean discarded;

    private DocumentEditor(String key, String title, Storage storage, Consumer<List<WebLink>> onLinksFound) {
        this.draft = Drafts.fileFor(key);
        this.title = title == null || title.isBlank() ? "Post-it senza titolo" : title;
        this.storage = storage;
        this.onLinksFound = onLinksFound;
    }

    /**
     * Only one editor per document: if it is already open it comes to the front instead
     * (two editors would save over each other).
     *
     * @param key          identifies the document (the creation date of the post-it)
     * @param seedTitle,seedText used to start the document when it is still empty
     * @param onLinksFound receives the links written in the document at every save
     */
    public static void open(String key, Window owner, String title, Colore colore, String seedTitle, String seedText,
                            Storage storage, Consumer<List<WebLink>> onLinksFound) {
        // Documents are written on a board now; the page editor stays for "Editor classico"
        BoardEditor.open(key, owner, title, colore, seedTitle, seedText, storage, onLinksFound);
    }

    /** The page editor (word processor) of before the boards. */
    public static void openClassic(String key, Window owner, String title, Colore colore, String seedTitle, String seedText,
                                   Storage storage, Consumer<List<WebLink>> onLinksFound) {
        Optional<Stage> open = SingleWindows.get(EDITOR + key);
        if (open.isPresent()) {
            if (SingleWindows.usableFrom(open.get(), owner)) {
                SingleWindows.focus(open.get());
                return;
            }
            // Opened from a window that is now blocked (e.g. by the post-it editor): keep its
            // changes and open it again here
            if (!saveAndClose(open.get())) return;
        }
        DocumentEditor documentEditor = new DocumentEditor(key, title, storage, onLinksFound);
        documentEditor.build(owner, colore);
        documentEditor.load(seedTitle, seedText);
        SingleWindows.register(EDITOR + key, documentEditor.stage);
        documentEditor.stage.show();
        // Before the page gets the focus (the toolbar follows the selection only from then on)
        keepSelectionFormatting(documentEditor.editor.getSkin());
        Platform.runLater(() -> {
            documentEditor.fillWindow();
            documentEditor.focusPage();
            documentEditor.openedBody = documentEditor.currentBody();
            // Text written last time and never saved (the app was force-quit or crashed)
            Platform.runLater(documentEditor::offerDraft);
        });
    }

    // ------------------------------------------------------------------ window

    private void build(Window owner, Colore colore) {
        BorderPane root = new BorderPane();
        root.setId("documentEditor");
        root.getStyleClass().add("window-root");
        root.setTop(new javafx.scene.layout.VBox(buildToolbar(colore), findBar));
        root.setCenter(editor);
        root.setBottom(buildStatusBar());
        editor.getStyleClass().add("word-editor");
        editor.skinProperty().addListener((obs, oldSkin, skin) -> keepSelectionFormatting(skin));

        windowRoot = root;
        restyleWindow = ThemeRegistry.apply(root, darkPage::isSelected, "document");
        applyDarkChrome();
        Rectangle2D screen = Screen.getPrimary().getVisualBounds();
        Scene scene = new Scene(root, Math.min(1080, screen.getWidth() * 0.92), Math.min(900, screen.getHeight() * 0.94));
        // Filters: the web page would otherwise swallow the shortcuts
        scene.addEventFilter(KeyEvent.KEY_PRESSED, this::onShortcut);
        // The toolbar of the editor exists from now on (see keepSelectionFormatting)
        root.applyCss();
        keepSelectionFormatting(editor.getSkin());

        if (WindowModes.ownerNeeded(owner)) stage.initOwner(owner);
        stage.setScene(scene);
        stage.setTitle(title + " - Documento - Post Manager");
        stage.getIcons().addAll(new Image("org/uygar/images/app_icon_64.png"), new Image("org/uygar/images/app_icon_32.png"));
        WindowModes.install(stage, scene, "document_editor");
        // double click on the bars at the top (the window's and the formatting ones): maximize
        java.util.List<javafx.scene.Node> bars = new java.util.ArrayList<>(editor.lookupAll(".tool-bar"));
        bars.add(root.getTop());
        WindowModes.doubleClickMaximizes(stage, bars.toArray(new javafx.scene.Node[0]));
        stage.getProperties().put(SAVE_IF_MODIFIED, (java.util.function.BooleanSupplier) this::saveIfModified);
        stage.getProperties().put(SAVE_AND_CLOSE, (java.util.function.BooleanSupplier) this::saveAndClose);
        stage.setOnCloseRequest(event -> {
            if (!confirmClose()) event.consume();
        });
        // Closed without asking (e.g. together with the post-it editor it was opened from, when
        // that is closed with "Annulla"): what is written is saved, never thrown away silently.
        // Only "Non salvare" discards it.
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

    private void onShortcut(KeyEvent event) {
        if (event.getCode() == KeyCode.F1) {
            Platform.runLater(this::showShortcuts);
            event.consume();
            return;
        }
        if (event.getCode() == KeyCode.F3 && !event.isShortcutDown()) {
            if (findBar.isOpen()) findBar.find(event.isShiftDown() ? -1 : 1);
            else findBar.show(selectedText());
            event.consume();
            return;
        }
        // Esc in the search box closes it (and leaves the match selected in the text)
        if (event.getCode() == KeyCode.ESCAPE && findBar.hasFocus()) {
            findBar.hide();
            event.consume();
            return;
        }
        if (!event.isShortcutDown()) return;
        KeyCode code = event.getCode();
        Runnable action = null;
        // Zoom first: "+" needs Shift on many keyboards (Swiss: Shift+1)
        if (ZoomKeys.zoomIn(event)) action = () -> zoomBy(ZOOM_STEP);
        else if (ZoomKeys.zoomOut(event)) action = () -> zoomBy(-ZOOM_STEP);
        else if (ZoomKeys.reset(event)) action = () -> setZoom(1);
        else if (event.isAltDown()) {
            // Paragraph styles and lists
            if (code == KeyCode.DIGIT1 || code == KeyCode.NUMPAD1) action = () -> exec("formatBlock", "<h1>");
            else if (code == KeyCode.DIGIT2 || code == KeyCode.NUMPAD2) action = () -> exec("formatBlock", "<h2>");
            else if (code == KeyCode.DIGIT3 || code == KeyCode.NUMPAD3) action = () -> exec("formatBlock", "<h3>");
            else if (code == KeyCode.DIGIT0 || code == KeyCode.NUMPAD0) action = () -> exec("formatBlock", "<p>");
            else if (code == KeyCode.DIGIT7 || code == KeyCode.NUMPAD7) action = () -> exec("insertOrderedList", null);
            else if (code == KeyCode.DIGIT8 || code == KeyCode.NUMPAD8) action = () -> exec("insertUnorderedList", null);
        } else if (event.isShiftDown()) {
            if (code == KeyCode.L) action = () -> {
                fullPage.setSelected(!fullPage.isSelected());
                setFullPage(fullPage.isSelected());
            };
            else if (code == KeyCode.I) action = this::insertImage;
            else if (code == KeyCode.T) action = this::insertTable;
            else if (code == KeyCode.H) action = () -> exec("insertHorizontalRule", null);
            else if (code == KeyCode.X) action = () -> exec("strikeThrough", null);
            else if (code == KeyCode.V) action = this::pastePlainText;
            else if (code == KeyCode.E) action = this::exportHtml;
            else if (code == KeyCode.S) action = this::save;
        } else {
            // Photos and image files are pasted here: the page itself only pastes text
            if (code == KeyCode.V && isPageFocused() && hasPastableImages(Clipboard.getSystemClipboard())) action = this::pasteImages;
            else if (code == KeyCode.V && isPageFocused() && hasPastableDocuments(Clipboard.getSystemClipboard()))
                action = () -> importFiles(documentsIn(Clipboard.getSystemClipboard().getFiles()));
            else if (code == KeyCode.O) action = this::importDocument;
            else if (code == KeyCode.F) action = () -> findBar.show(selectedText());
            else if (code == KeyCode.G) action = () -> { if (findBar.isOpen()) findBar.find(1); else findBar.show(selectedText()); };
            else if (code == KeyCode.S || code == KeyCode.ENTER) action = this::save;
            else if (code == KeyCode.P) action = this::print;
            else if (code == KeyCode.K) action = this::insertLink;
            else if (code == KeyCode.W) action = this::requestClose;
        }
        if (action == null) return;
        // After the key event: a dialog opened (or a window closed) during it can crash JavaFX 14 on GTK
        Platform.runLater(action);
        event.consume();
    }

    private void showShortcuts() {
        Dialogs.shortcuts(stage, "Editor del documento",
                new String[]{"Documento"},
                new String[]{"Ctrl+S  ·  Ctrl+Invio", "Salva"},
                new String[]{"Ctrl+F", "Cerca nel documento (Invio / F3 successivo, Maiusc+Invio / Maiusc+F3 precedente, Esc chiude)"},
                new String[]{"Ctrl+O", "Importa un documento (ODT, Word, PDF, RTF, testo...)"},
                new String[]{"Ctrl+P", "Stampa o salva come PDF"},
                new String[]{"Ctrl+Shift+E", "Esporta come pagina HTML"},
                new String[]{"Ctrl+W", "Chiudi (chiede se salvare)"},
                new String[]{"Testo"},
                new String[]{"Ctrl+B  ·  Ctrl+I  ·  Ctrl+U", "Grassetto, corsivo, sottolineato"},
                new String[]{"Ctrl+Shift+X", "Barrato"},
                new String[]{"Ctrl+Alt+1 / 2 / 3", "Titolo, sottotitolo, titolo piccolo"},
                new String[]{"Ctrl+Alt+0", "Testo normale"},
                new String[]{"Ctrl+Alt+7  ·  Ctrl+Alt+8", "Elenco numerato, elenco puntato"},
                new String[]{"Ctrl+V", "Incolla (anche foto, immagini e documenti copiati)"},
                new String[]{"Ctrl+Shift+V", "Incolla senza formattazione"},
                new String[]{"Inserisci"},
                new String[]{"Ctrl+K", "Link"},
                new String[]{"Ctrl+Shift+I", "Immagine"},
                new String[]{"Ctrl+Shift+T", "Tabella"},
                new String[]{"Ctrl+Shift+H", "Linea orizzontale"},
                new String[]{"Vista"},
                new String[]{"Ctrl+ +  ·  Ctrl+ −  ·  Ctrl+0", "Zoom avanti, indietro, 100%"},
                new String[]{"Ctrl+Shift+L", "Pagina intera / foglio"},
                new String[]{"F11  ·  Esc", "Schermo intero, esci"},
                new String[]{"F1", "Queste scorciatoie"});
    }

    // Like the close button of the window: asks to save the changes first
    private void requestClose() {
        if (confirmClose()) stage.hide();
    }

    // Every 3 seconds at most, while there are unsaved changes
    private void writeDraftIfChanged() {
        if (discarded || !stage.isShowing() || System.currentTimeMillis() - lastDraftWrite < 3000) return;
        try {
            if (!isDirty()) return;
            String body = currentBody();
            if (openedBody == null) openedBody = body;
            // Only what the user changed: a document just started from the post-it text is not "unsaved text"
            if (body.equals(openedBody) && !body.equals(lastDraftBody)) return;
            if (body.equals(lastDraftBody) || (lastSavedBody == null && DocumentHtml.isEmpty(body))) return;
            if (Drafts.write(draft, DocumentHtml.page(body, false))) {
                lastDraftBody = body;
                lastDraftWrite = System.currentTimeMillis();
            }
        } catch (RuntimeException e) {
            System.err.println("Documento: copia di sicurezza non riuscita: " + e);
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
        ButtonType restore = new ButtonType("Ripristina il testo", ButtonBar.ButtonData.YES);
        ButtonType ignore = new ButtonType("Tieni la versione salvata", ButtonBar.ButtonData.NO);
        Alert alert = Dialogs.build(Alert.AlertType.WARNING, stage, "Testo non salvato",
                "Questo documento ha del testo non salvato" + (when.isEmpty() ? "" : " (" + when + ")") + ".",
                "L'app è stata chiusa prima che venisse salvato (es. chiusura forzata).\n"
                        + "Ripristinandolo, sostituisce la versione salvata: premi poi Salva per tenerlo.\n"
                        + "Se lo scarti, una copia resta comunque in " + Drafts.folder() + ".");
        alert.getButtonTypes().setAll(restore, ignore);
        Optional<ButtonType> choice = alert.showAndWait();
        if (choice.isPresent() && choice.get() == restore) {
            editor.setHtmlText(DocumentHtml.page(draftBody, true));
            lastDraftBody = draftBody;
            Platform.runLater(this::focusPage);
            notice("Testo non salvato ripristinato: premi Salva per tenerlo", 8000);
        } else {
            Drafts.set_aside(draft);
        }
    }

    /** Saves what is not saved yet. False if the save failed. */
    private boolean saveIfModified() {
        try {
            boolean nothingToSave = !isDirty() || (lastSavedBody == null && DocumentHtml.isEmpty(currentBody()));
            return nothingToSave || save();
        } catch (RuntimeException e) {
            System.err.println("Documento: salvataggio alla chiusura non riuscito: " + e);
            return false;
        }
    }

    /** If the document with this key is open with changes, they are saved (the window stays open). */
    /** Is this document open in an editor window? (JavaFX thread) */
    public static boolean isOpen(String key) {
        return SingleWindows.get(EDITOR + key).isPresent();
    }

    public static void saveIfOpen(String key) {
        SingleWindows.get(EDITOR + key).ifPresent(open -> {
            Object save = open.getProperties().get(SAVE_IF_MODIFIED);
            if (save instanceof java.util.function.BooleanSupplier) ((java.util.function.BooleanSupplier) save).getAsBoolean();
        });
    }

    // Shared by the page editor and the board editor (same window key): what an open document can do
    static final String SAVE_IF_MODIFIED = "pm-save-if-modified", SAVE_AND_CLOSE = "pm-save-and-close";

    /** Saves the open document window and closes it. False if the save failed. */
    static boolean saveAndClose(Stage open) {
        Object close = open.getProperties().get(SAVE_AND_CLOSE);
        return !(close instanceof java.util.function.BooleanSupplier) || ((java.util.function.BooleanSupplier) close).getAsBoolean();
    }

    /** Saves what is not saved yet and closes, without asking. False if the save failed. */
    private boolean saveAndClose() {
        boolean nothingToSave = !isDirty() || (lastSavedBody == null && DocumentHtml.isEmpty(currentBody()));
        if (!nothingToSave && !save()) return false;
        stage.hide();
        return true;
    }

    private boolean isPageFocused() {
        return webView().map(view -> stage.getScene().getFocusOwner() == view).orElse(false);
    }

    /**
     * A photo (e.g. a screenshot or "Copy image" in the browser) or image files copied in the
     * file manager. Text copied from other programs can come with a picture of itself too
     * (e.g. LibreOffice): then the text is pasted, as before.
     */
    private static boolean hasPastableImages(Clipboard clipboard) {
        if (clipboard.hasFiles() && clipboard.getFiles().stream().anyMatch(DocumentEditor::isImageFile)) return true;
        return clipboard.hasImage() && !clipboard.hasString();
    }

    private void pasteImages() {
        Clipboard clipboard = Clipboard.getSystemClipboard();
        if (clipboard.hasFiles() && clipboard.getFiles().stream().anyMatch(DocumentEditor::isImageFile)) {
            insertImageFiles(clipboard.getFiles());
            return;
        }
        Image image = clipboard.getImage();
        if (image == null || image.isError() || image.getWidth() < 1) {
            Dialogs.error(stage, "Impossibile incollare l'immagine", "L'immagine copiata non si può leggere.");
            return;
        }
        Optional<String> data = dataUrl(image);
        if (data.isEmpty()) {
            Dialogs.error(stage, "Immagine troppo grande", "L'immagine copiata supera 6 MB anche compressa.");
            return;
        }
        exec("insertHTML", "<img src=\"" + data.get() + "\" alt=\"Immagine incollata\">");
    }

    // The pixels as PNG, or as JPEG when the PNG is too big (photos)
    static Optional<String> dataUrl(Image image) {
        int width = (int) image.getWidth(), height = (int) image.getHeight();
        PixelReader pixels = image.getPixelReader();
        if (pixels == null) return Optional.empty();
        BufferedImage argb = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        int[] row = new int[width];
        for (int y = 0; y < height; y++) {
            pixels.getPixels(0, y, width, 1, javafx.scene.image.PixelFormat.getIntArgbInstance(), row, 0, width);
            argb.setRGB(0, y, width, 1, row, 0, width);
        }
        try {
            byte[] png = encode(argb, "png");
            if (png.length <= MAX_IMAGE_BYTES)
                return Optional.of("data:image/png;base64," + Base64.getEncoder().encodeToString(png));
            BufferedImage rgb = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
            java.awt.Graphics2D g = rgb.createGraphics();
            g.setColor(java.awt.Color.WHITE);
            g.fillRect(0, 0, width, height);
            g.drawImage(argb, 0, 0, null);
            g.dispose();
            byte[] jpeg = encode(rgb, "jpg");
            if (jpeg.length <= MAX_IMAGE_BYTES)
                return Optional.of("data:image/jpeg;base64," + Base64.getEncoder().encodeToString(jpeg));
        } catch (IOException e) {
            System.err.println("Documento: impossibile convertire l'immagine incollata: " + e);
        }
        return Optional.empty();
    }

    private static byte[] encode(BufferedImage image, String format) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!ImageIO.write(image, format, out)) throw new IOException("formato " + format + " non disponibile");
        return out.toByteArray();
    }

    static boolean isImageFile(File file) {
        return file.isFile() && file.getName().toLowerCase().matches(".*\\.(png|jpe?g|gif|bmp)$");
    }

    // Image files dropped on the page are embedded too (otherwise the page would open them),
    // documents (ODT, Word, PDF...) are imported
    private void acceptDroppedFiles(WebView view) {
        view.addEventFilter(DragEvent.DRAG_OVER, event -> {
            Dragboard board = event.getDragboard();
            if (board.hasFiles() && board.getFiles().stream().anyMatch(f -> isImageFile(f) || DocumentImport.isDocument(f))) {
                event.acceptTransferModes(TransferMode.COPY);
                event.consume();
            }
        });
        view.addEventFilter(DragEvent.DRAG_DROPPED, event -> {
            Dragboard board = event.getDragboard();
            if (!board.hasFiles()) return;
            List<File> files = List.copyOf(board.getFiles());
            List<File> documents = documentsIn(files);
            boolean images = files.stream().anyMatch(DocumentEditor::isImageFile);
            if (!images && documents.isEmpty()) return;
            event.setDropCompleted(true);
            event.consume();
            Platform.runLater(() -> {
                view.requestFocus();
                if (images) insertImageFiles(files);
                if (!documents.isEmpty()) importFiles(documents);
            });
        });
    }

    // ------------------------------------------------------------------ import

    private static File lastImportFolder;

    static List<File> documentsIn(List<File> files) {
        return files.stream().filter(DocumentImport::isDocument).toList();
    }

    private static boolean hasPastableDocuments(Clipboard clipboard) {
        return clipboard.hasFiles() && !documentsIn(clipboard.getFiles()).isEmpty();
    }

    private void importDocument() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Importa un documento");
        chooser.getExtensionFilters().addAll(
                new FileChooser.ExtensionFilter("Documenti (ODT, Word, PDF, RTF, HTML, testo...)", DocumentImport.patterns()),
                new FileChooser.ExtensionFilter("LibreOffice / OpenOffice", "*.odt", "*.ott", "*.fodt"),
                new FileChooser.ExtensionFilter("Word", "*.docx", "*.doc", "*.docm", "*.dotx", "*.dot", "*.rtf"),
                new FileChooser.ExtensionFilter("PDF", "*.pdf"),
                new FileChooser.ExtensionFilter("Testo, Markdown, HTML", "*.txt", "*.md", "*.markdown", "*.html", "*.htm"));
        if (lastImportFolder != null && lastImportFolder.isDirectory()) chooser.setInitialDirectory(lastImportFolder);
        List<File> files = chooser.showOpenMultipleDialog(stage);
        if (files == null || files.isEmpty()) return;
        lastImportFolder = files.get(0).getParentFile();
        importFiles(files);
    }

    /** Reads the documents in the background, then inserts them where the cursor is. */
    private void importFiles(List<File> files) {
        if (files.isEmpty()) return;
        String names = files.stream().map(File::getName).collect(java.util.stream.Collectors.joining(", "));
        notice("Importazione di " + names + "...", Long.MAX_VALUE);
        Thread worker = new Thread(() -> {
            StringBuilder html = new StringBuilder();
            List<String> failed = new java.util.ArrayList<>();
            java.util.Set<String> warnings = new java.util.LinkedHashSet<>();
            for (File file : files) {
                try {
                    DocumentImport.Result result = DocumentImport.toHtml(file);
                    html.append(result.html);
                    warnings.addAll(result.warnings);
                } catch (Exception | OutOfMemoryError e) {
                    failed.add(file.getName() + ": " + (e.getMessage() == null ? e.toString() : e.getMessage()));
                }
            }
            Platform.runLater(() -> {
                if (!stage.isShowing()) return;
                if (html.length() > 0) {
                    insertAtCaret(html.toString());
                    notice("Importato: " + names, 5000);
                } else {
                    notice = null;
                    refreshStatus();
                }
                if (!failed.isEmpty())
                    Dialogs.error(stage, "Importazione non riuscita", String.join("\n", failed));
                else if (!warnings.isEmpty())
                    Dialogs.info(stage, "Documento importato", "Importato, ma " + String.join(";\n", warnings) + ".");
            });
        }, "document-import");
        worker.setDaemon(true);
        worker.start();
    }

    // Where the cursor is, or at the end if the page was never clicked
    private void insertAtCaret(String html) {
        webView().ifPresent(view -> view.getEngine().executeScript(
                "(function(){var b=document.body,s=window.getSelection();"
                        + "if(!s.rangeCount||!b.contains(s.anchorNode)){var r=document.createRange();"
                        + "r.selectNodeContents(b);r.collapse(false);s.removeAllRanges();s.addRange(r);}})()"));
        exec("insertHTML", html);
    }

    private void pastePlainText() {
        Clipboard clipboard = Clipboard.getSystemClipboard();
        if (clipboard.hasString()) exec("insertText", clipboard.getString());
    }

    private Node buildToolbar(Colore colore) {
        Rectangle swatch = new Rectangle(14, 14, colore == null ? Colore.GIALLO.postItColor : colore.postItColor);
        swatch.setArcWidth(5);
        swatch.setArcHeight(5);
        swatch.getStyleClass().add("swatch");
        Label name = new Label(title);
        name.getStyleClass().add("toolbar-title");

        Button save = new Button("Salva");
        save.getStyleClass().add("accent");
        save.setTooltip(new Tooltip("Salva il documento (Ctrl+Invio o Ctrl+S)"));
        save.setOnAction(e -> save());

        Button sync = toolbarButton("⟳", "Salva e sincronizza subito con l'altro PC", this::saveAndSync);

        Button image = toolbarButton("Immagine", "Inserisci un'immagine dal computer (Ctrl+Shift+I), oppure incollala con Ctrl+V o trascinala nel documento", this::insertImage);
        Button table = toolbarButton("Tabella", "Inserisci una tabella (Ctrl+Shift+T)", this::insertTable);
        Button link = toolbarButton("Link", "Inserisci un link (Ctrl+K)", this::insertLink);
        Button line = toolbarButton("Linea", "Inserisci una linea orizzontale (Ctrl+Shift+H)", () -> exec("insertHorizontalRule", null));
        HBox insert = new HBox(image, table, link, line);
        insert.getStyleClass().add("segmented");
        Label insertLabel = new Label("Inserisci");
        insertLabel.getStyleClass().add("muted");

        fullPage.setTooltip(new Tooltip("Scrivi su tutta la larghezza della finestra invece che su un foglio (Ctrl+Shift+L)"));
        fullPage.setFocusTraversable(false);
        fullPage.setSelected(WindowModes.getBoolean(FULL_PAGE));
        fullPage.setOnAction(e -> setFullPage(fullPage.isSelected()));
        Button fullScreen = toolbarButton("⛶ Schermo intero", "Schermo intero (F11, Esc per uscire)",
                () -> WindowModes.toggleFullScreen(stage));
        darkPage.setTooltip(new Tooltip("Scuro: pagina e barre scure, per scrivere la sera"));
        darkPage.setFocusTraversable(false);
        darkPage.setSelected(WindowModes.getBoolean(DARK_PAGE));
        darkPage.setOnAction(e -> {
            WindowModes.putBoolean(DARK_PAGE, darkPage.isSelected());
            applyFullPage();
            if (restyleWindow != null) restyleWindow.run(); // toolbar and status bar dark too
            applyDarkChrome();
        });
        ambient.setTooltip(new Tooltip("Sfondo: forme colorate e sfumate che si muovono piano ai lati del foglio"));
        ambient.setFocusTraversable(false);
        ambient.setSelected(!WindowModes.getBoolean(AMBIENT_OFF));
        ambient.setOnAction(e -> {
            WindowModes.putBoolean(AMBIENT_OFF, !ambient.isSelected());
            applyFullPage();
        });
        HBox view = new HBox(fullPage, darkPage, ambient, fullScreen);
        view.getStyleClass().add("segmented");

        Button print = toolbarButton("Stampa...", "Stampa o salva come PDF (Ctrl+P)", this::print);
        Button export = toolbarButton("Esporta HTML...", "Salva il documento come pagina web (Ctrl+Shift+E)", this::exportHtml);
        Button importButton = toolbarButton("Importa...", "Inserisci un documento dove si trova il cursore: ODT, Word, PDF, RTF, "
                + "HTML, Markdown, testo (Ctrl+O). Puoi anche trascinarlo nel documento o copiarlo e incollarlo con Ctrl+V", this::importDocument);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox toolbar = new HBox(10, swatch, name, spacer, view, insertLabel, insert, importButton, export, print, sync, save);
        toolbar.setAlignment(Pos.CENTER_LEFT);
        toolbar.getStyleClass().add("document-toolbar");
        return toolbar;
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
        Button zoomOut = new Button("−");
        zoomOut.setOnAction(e -> zoomBy(-ZOOM_STEP));
        Button zoomIn = new Button("+");
        zoomIn.setOnAction(e -> zoomBy(ZOOM_STEP));
        Button zoomReset = new Button();
        zoomReset.textProperty().bind(javafx.beans.binding.Bindings.createStringBinding(
                () -> Math.round(zoom.get() * 100) + "%", zoom));
        zoomReset.setMinWidth(58);
        zoomReset.setOnAction(e -> setZoom(1));
        zoomReset.setTooltip(new Tooltip("Zoom: pizzica il touchpad o Ctrl + scorrimento, Ctrl+0 per tornare al 100%"));
        for (Button button : new Button[]{zoomOut, zoomReset, zoomIn}) button.setFocusTraversable(false);
        HBox zoomBox = new HBox(zoomOut, zoomReset, zoomIn);
        zoomBox.getStyleClass().addAll("segmented", "zoom-box");

        Button find = toolbarButton("Cerca nel testo  Ctrl+F", "Cerca una parola o una frase nel documento (Ctrl+F)", () -> findBar.show(selectedText()));
        HBox bar = new HBox(12, status, spacer, find, counter, zoomBox);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.getStyleClass().add("document-statusbar");
        status.getStyleClass().add("muted");
        counter.getStyleClass().add("muted");
        return bar;
    }

    // ------------------------------------------------------------------ content

    private void load(String seedTitle, String seedText) {
        String stored = storage.load();
        String body = stored == null || stored.isBlank() ? seed(seedTitle, seedText) : DocumentHtml.bodyOf(stored);
        editor.setHtmlText(DocumentHtml.page(body, true));
        lastSavedBody = stored == null || stored.isBlank() ? null : body;
        status.setText(lastSavedBody == null ? "Nuovo documento" : "Salvato");
    }

    private static String seed(String seedTitle, String seedText) {
        StringBuilder body = new StringBuilder();
        if (seedTitle != null && !seedTitle.isBlank())
            body.append("<h1>").append(DocumentHtml.escape(seedTitle)).append("</h1>");
        if (seedText != null && !seedText.isBlank())
            for (String paragraph : seedText.split("\\R"))
                body.append("<p>").append(paragraph.isBlank() ? "<br>" : DocumentHtml.escape(paragraph)).append("</p>");
        if (body.length() == 0) body.append("<p><br></p>");
        return body.toString();
    }

    private String currentBody() {
        return DocumentHtml.bodyOf(editor.getHtmlText());
    }

    private boolean isDirty() {
        return lastSavedBody == null || !lastSavedBody.equals(currentBody());
    }

    // A message that the status refresh leaves in place until it expires (e.g. "Importazione...")
    private String notice;
    private long noticeUntil;

    private void notice(String text, long millis) {
        notice = text;
        noticeUntil = millis == Long.MAX_VALUE ? Long.MAX_VALUE : System.currentTimeMillis() + millis;
        status.setText(text);
    }

    private void refreshStatus() {
        if (notice != null && System.currentTimeMillis() < noticeUntil) {
            status.setText(notice);
            updateCounter();
            return;
        }
        notice = null;
        if (lastSavedBody != null && !isDirty()) {
            if (!status.getText().startsWith("Salvato")) status.setText("Salvato");
        } else {
            status.setText("Modifiche non salvate");
        }
        updateCounter();
    }

    private void updateCounter() {
        Object text = webView().map(view -> view.getEngine().executeScript("document.body.innerText")).orElse("");
        String plain = text == null ? "" : text.toString().strip();
        int words = plain.isEmpty() ? 0 : plain.split("\\s+").length;
        counter.setText(words + (words == 1 ? " parola" : " parole") + "  ·  " + plain.length() + " caratteri");
    }

    private boolean save() {
        String body = currentBody();
        String html = DocumentHtml.page(body, false);
        if (!storage.save(html)) {
            Dialogs.error(stage, "Documento non salvato", "Non è stato possibile salvare il documento.");
            return false;
        }
        lastSavedBody = body;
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

    private boolean confirmClose() {
        if (!isDirty() || (lastSavedBody == null && DocumentHtml.isEmpty(currentBody()))) return true;
        ButtonType saveButton = new ButtonType("Salva", ButtonBar.ButtonData.YES);
        ButtonType discard = new ButtonType("Non salvare", ButtonBar.ButtonData.NO);
        ButtonType cancel = new ButtonType("Annulla", ButtonBar.ButtonData.CANCEL_CLOSE);
        Alert alert = Dialogs.build(Alert.AlertType.CONFIRMATION, stage, "Documento modificato",
                "Vuoi salvare le modifiche al documento?", "Se non salvi, le modifiche andranno perse.");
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

    // ------------------------------------------------------------------ insert

    /*
     * JavaFX 14 bug: when the selection changes (Ctrl+A, a drag over a title and a paragraph...)
     * the HTMLEditor shows the style, font and size of the selection in its toolbar, and showing them
     * applies them to the whole selection: everything gets the same style, font and size.
     * The toolbar update writes into look-alike boxes that apply nothing; the visible boxes
     * apply a style, a font or a size only when the user picks one.
     */
    private static void keepSelectionFormatting(Object skin) {
        if (skin == null) return;
        try {
            for (String name : new String[]{"formatComboBox", "fontFamilyComboBox", "fontSizeComboBox"}) {
                java.lang.reflect.Field field = skin.getClass().getDeclaredField(name);
                field.setAccessible(true);
                Object visible = field.get(skin);
                if (!(visible instanceof ComboBox) || ((ComboBox<?>) visible).getProperties().containsKey(SHADOW)) continue;
                @SuppressWarnings("unchecked") ComboBox<String> shown = (ComboBox<String>) visible;
                ComboBox<String> shadow = new ComboBox<>(javafx.collections.FXCollections.observableArrayList(shown.getItems()));
                shadow.setValue(shown.getValue() == null ? "" : shown.getValue());
                shadow.getProperties().put(SHADOW, true);
                // The list of fonts is filled later (a new list, in either box): keep both the same
                shadow.itemsProperty().addListener((obs, oldItems, items) -> {
                    if (items != null && !items.isEmpty() && shown.getItems().isEmpty()) shown.getItems().setAll(items);
                });
                shown.itemsProperty().addListener((obs, oldItems, items) -> {
                    if (items != null) shadow.getItems().setAll(items);
                });
                field.set(skin, shadow);
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            System.err.println("Documento: impossibile proteggere la formattazione della selezione: " + e);
        }
    }

    private Optional<WebView> webView() {
        return Optional.ofNullable((WebView) editor.lookup("WebView"));
    }

    private void setFullPage(boolean on) {
        WindowModes.putBoolean(FULL_PAGE, on);
        applyFullPage();
    }

    /** "Scuro": the formatting bars of the HTMLEditor turn dark too, with their (dark) icons lightened. */
    private void applyDarkChrome() {
        boolean dark = darkPage.isSelected();
        if (windowRoot != null) {
            windowRoot.getStyleClass().remove("dark-page");
            if (dark) windowRoot.getStyleClass().add("dark-page");
        }
        javafx.scene.effect.ColorAdjust light = dark ? new javafx.scene.effect.ColorAdjust(0, -1, 0.95, 0) : null;
        for (Node bar : editor.lookupAll(".tool-bar")) lightenIcons(bar, light);
    }

    private static void lightenIcons(Node node, javafx.scene.effect.Effect effect) {
        if (node instanceof javafx.scene.image.ImageView) node.setEffect(effect);
        if (node instanceof javafx.scene.Parent)
            for (Node child : ((javafx.scene.Parent) node).getChildrenUnmodifiable()) lightenIcons(child, effect);
        if (node instanceof javafx.scene.control.Labeled && ((javafx.scene.control.Labeled) node).getGraphic() != null)
            lightenIcons(((javafx.scene.control.Labeled) node).getGraphic(), effect);
    }

    private void applyFullPage() {
        boolean on = fullPage.isSelected();
        webView().ifPresent(view -> {
            try {
                view.getEngine().executeScript("(function(c){"
                        + "c." + (on ? "add" : "remove") + "('full-page');"
                        + "c." + (darkPage.isSelected() ? "add" : "remove") + "('dark');"
                        + "c." + (ambient.isSelected() ? "add" : "remove") + "('ambient');"
                        + "})(document.documentElement.classList)");
                if (ambient.isSelected()) view.getEngine().executeScript(DocumentHtml.AMBIENT_SCRIPT);
                view.getEngine().executeScript(DocumentHtml.DARK_SCRIPT);
                view.getEngine().executeScript("pmDark(" + darkPage.isSelected() + ")");
            } catch (RuntimeException ignored) {
                // The page is still loading: the load listener applies it
            }
        });
    }

    // The page of the HTMLEditor has a fixed height by default: make it fill the window
    private void fillWindow() {
        webView().ifPresent(view -> {
            GridPane.setVgrow(view, Priority.ALWAYS);
            GridPane.setHgrow(view, Priority.ALWAYS);
            view.setMaxHeight(Double.MAX_VALUE);
            view.zoomProperty().bind(zoom);
            // The page is reloaded by the editor: the full page choice must follow it
            view.getEngine().getLoadWorker().stateProperty().addListener((obs, old, state) -> {
                if (state == javafx.concurrent.Worker.State.SUCCEEDED) {
                    applyFullPage();
                    applyDarkChrome();
                    openLinksInBrowser(view);
                }
            });
            applyFullPage();
            openLinksInBrowser(view);
            acceptDroppedFiles(view);
            // A link must never be loaded inside the editor (the document would become that
            // website): if the editor starts loading a page anyway, stop it and open the browser
            view.getEngine().locationProperty().addListener((obs, oldLocation, location) -> {
                if (!isWebAddress(location)) return;
                Platform.runLater(() -> {
                    view.getEngine().getLoadWorker().cancel();
                    DesktopIntegration.openUrl(location);
                });
            });
            view.getEngine().setOnAlert(event -> {
                String data = event.getData();
                if (data != null && data.startsWith(OPEN_LINK)) DesktopIntegration.openUrl(data.substring(OPEN_LINK.length()));
            });
            // Touchpad pinch (where the system delivers it) and Ctrl + scroll zoom the page
            view.addEventFilter(ZoomEvent.ZOOM, event -> {
                setZoom(zoom.get() * event.getZoomFactor());
                event.consume();
            });
            view.addEventFilter(ScrollEvent.SCROLL, event -> {
                if (!event.isShortcutDown() || event.getDeltaY() == 0) return;
                // Touchpads send many small steps: zoom proportionally to the movement
                setZoom(zoom.get() * Math.pow(1.0015, event.getDeltaY()));
                event.consume();
            });
        });
    }

    // A click on a link opens it in the browser, it does not follow it inside the editor
    private static void openLinksInBrowser(WebView view) {
        try {
            view.getEngine().executeScript("if (!window.postItLinks) { window.postItLinks = true;"
                    + " document.addEventListener('click', function (e) {"
                    + "  var a = e.target && e.target.closest ? e.target.closest('a[href]') : null;"
                    + "  if (!a) return;"
                    + "  e.preventDefault(); e.stopPropagation();"
                    + "  if (/^(https?|mailto|ftp):/i.test(a.href)) alert('" + OPEN_LINK + "' + a.href);"
                    + " }, true); }");
        } catch (RuntimeException ignored) {
            // The page is still loading: the load listener installs it
        }
    }

    private static boolean isWebAddress(String location) {
        return location != null && location.matches("(?i)^(https?|ftp)://.*");
    }

    private void zoomBy(double delta) {
        setZoom(zoom.get() + delta);
    }

    private void setZoom(double value) {
        double clamped = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, value));
        zoom.set(Math.round(clamped * 100) / 100.0);
        lastZoom = zoom.get();
    }

    private void focusPage() {
        webView().ifPresent(WebView::requestFocus);
    }

    private void exec(String command, String value) {
        webView().ifPresent(view -> {
            view.requestFocus();
            view.getEngine().executeScript("document.execCommand('" + command + "', false, "
                    + (value == null ? "null" : jsString(value)) + ")");
        });
    }

    private static String jsString(String value) {
        return "'" + value.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n").replace("\r", "") + "'";
    }

    private String selectedText() {
        return webView().map(view -> String.valueOf(view.getEngine().executeScript("window.getSelection().toString()")))
                .orElse("");
    }

    private void insertImage() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Inserisci un'immagine");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Immagini", "*.png", "*.jpg", "*.jpeg", "*.gif", "*.bmp"));
        File file = chooser.showOpenDialog(stage);
        if (file != null) insertImageFiles(List.of(file));
    }

    private void insertImageFiles(List<File> files) {
        StringBuilder html = new StringBuilder();
        List<String> tooBig = new java.util.ArrayList<>();
        for (File file : files) {
            if (!isImageFile(file)) continue;
            if (file.length() > MAX_IMAGE_BYTES) {
                tooBig.add(file.getName());
                continue;
            }
            try {
                String name = file.getName().toLowerCase();
                String mime = name.endsWith(".png") ? "image/png" : name.endsWith(".gif") ? "image/gif"
                        : name.endsWith(".bmp") ? "image/bmp" : "image/jpeg";
                // Embedded in the document, so it is still there after export, print or import
                String data = "data:" + mime + ";base64," + Base64.getEncoder().encodeToString(Files.readAllBytes(file.toPath()));
                html.append("<img src=\"").append(data).append("\" alt=\"").append(DocumentHtml.escape(file.getName())).append("\">");
            } catch (IOException e) {
                Dialogs.error(stage, "Impossibile leggere l'immagine", file.getName() + ": " + e.getMessage());
            }
        }
        if (html.length() > 0) exec("insertHTML", html.toString());
        if (!tooBig.isEmpty())
            Dialogs.error(stage, "Immagine troppo grande", "Scegli immagini più piccole di 6 MB: " + String.join(", ", tooBig));
    }

    private void insertTable() {
        Spinner<Integer> rows = new Spinner<>(1, 50, 3);
        Spinner<Integer> columns = new Spinner<>(1, 12, 3);
        CheckBox header = new CheckBox("Prima riga come intestazione");
        header.setSelected(true);
        rows.setEditable(true);
        columns.setEditable(true);
        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(10);
        grid.addRow(0, new Label("Righe"), rows);
        grid.addRow(1, new Label("Colonne"), columns);
        grid.add(header, 0, 2, 2, 1);
        grid.setPadding(new Insets(10, 0, 0, 0));

        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(stage);
        dialog.setTitle("Inserisci una tabella (Ctrl+Shift+T)");
        dialog.setHeaderText("Quante righe e colonne?");
        dialog.getDialogPane().setContent(grid);
        dialog.getDialogPane().getButtonTypes().setAll(new ButtonType("Inserisci", ButtonBar.ButtonData.OK_DONE), ButtonType.CANCEL);
        Dialogs.style(dialog.getDialogPane());
        Optional<ButtonType> result = dialog.showAndWait();
        if (result.isEmpty() || result.get().getButtonData() != ButtonBar.ButtonData.OK_DONE) return;

        StringBuilder html = new StringBuilder("<table><tbody>");
        for (int r = 0; r < rows.getValue(); r++) {
            html.append("<tr>");
            for (int c = 0; c < columns.getValue(); c++) {
                String cell = r == 0 && header.isSelected() ? "th" : "td";
                html.append('<').append(cell).append(">&nbsp;</").append(cell).append('>');
            }
            html.append("</tr>");
        }
        html.append("</tbody></table><p><br></p>");
        exec("insertHTML", html.toString());
    }

    private void insertLink() {
        String selection = selectedText().strip();
        TextField url = new TextField();
        url.setPromptText("https://...");
        TextField text = new TextField(selection);
        text.setPromptText("Testo del link (facoltativo)");
        text.setDisable(!selection.isEmpty());
        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(10);
        grid.addRow(0, new Label("Indirizzo"), url);
        grid.addRow(1, new Label("Testo"), text);
        GridPane.setHgrow(url, Priority.ALWAYS);
        grid.setPadding(new Insets(10, 0, 0, 0));

        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(stage);
        dialog.setTitle("Inserisci un link");
        dialog.setHeaderText("Il link comparirà anche come icona sul post-it.");
        dialog.getDialogPane().setContent(grid);
        dialog.getDialogPane().getButtonTypes().setAll(new ButtonType("Inserisci", ButtonBar.ButtonData.OK_DONE), ButtonType.CANCEL);
        Dialogs.style(dialog.getDialogPane());
        Platform.runLater(url::requestFocus);
        Optional<ButtonType> result = dialog.showAndWait();
        if (result.isEmpty() || result.get().getButtonData() != ButtonBar.ButtonData.OK_DONE) return;
        if (!WebLink.isValid(url.getText())) {
            Dialogs.error(stage, "Link non valido", "Scrivi un indirizzo come https://www.esempio.it");
            return;
        }
        String href = WebLink.normalize(url.getText());
        if (!selection.isEmpty()) {
            exec("createLink", href);
        } else {
            String label = text.getText().isBlank() ? href : text.getText().strip();
            exec("insertHTML", "<a href=\"" + DocumentHtml.escape(href) + "\">" + DocumentHtml.escape(label) + "</a>&nbsp;");
        }
    }

    // ------------------------------------------------------------------ output

    private void print() {
        PrinterJob job = PrinterJob.createPrinterJob();
        if (job == null) {
            Dialogs.error(stage, "Nessuna stampante disponibile", "Non è stata trovata nessuna stampante configurata.");
            return;
        }
        if (job.showPrintDialog(stage)) {
            editor.print(job);
            job.endJob();
        }
    }

    private void exportHtml() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Esporta il documento");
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

}
