package org.uygar.postit.controllers.post.document;

import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.property.DoubleProperty;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Rectangle2D;
import javafx.print.PrinterJob;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.*;
import javafx.scene.shape.Rectangle;
import javafx.scene.text.Text;
import javafx.scene.text.TextFlow;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.uygar.postit.controllers.application.app_controller.AppController;
import org.uygar.postit.controllers.application.utils.Dialogs;
import org.uygar.postit.controllers.post.document.markup.PdfMarkupEditor;
import org.uygar.postit.post.attachments.AttachmentStore;
import org.uygar.postit.post.PostIt;
import org.uygar.postit.post.attachments.Attachment;
import org.uygar.postit.post.attachments.WebLink;
import org.uygar.postit.post.viewers.links.LinkIcons;
import javafx.scene.web.WebView;
import org.uygar.postit.post.properties.Reminder;
import org.uygar.postit.system.DesktopIntegration;
import org.uygar.postit.system.ThemeRegistry;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Shows a post-it as a document: the note laid out as a page, followed by its
 * attachments (PDFs rendered page by page, images shown inline).
 */
public class DocumentViewer {

    private static final DateTimeFormatter FULL_DATE =
            DateTimeFormatter.ofPattern("EEEE d MMMM yyyy 'alle' HH:mm", Locale.ITALIAN);
    private static final double MIN_ZOOM = 0.4, MAX_ZOOM = 2.5, ZOOM_STEP = 0.15;

    private final PostIt postIt;
    private final String postName;
    private final List<Attachment> attachments;
    private final DoubleProperty zoom = new SimpleDoubleProperty(1);
    private final List<PdfView> openPdfs = new ArrayList<>();

    private static final String VIEWER = "document-viewer:";
    private final Stage stage = new Stage();
    private final ScrollPane scroll = new ScrollPane();
    private final ListView<Object> sections = new ListView<>();
    private final Button openExternally = new Button("Apri con...");
    private final Label pageInfo = new Label();

    private final String documentHtml;
    private final List<WebLink> links;
    private final Runnable onEditDocument;
    private final StackPane center = new StackPane();
    private WebView documentView;
    private final BorderPane root = new BorderPane();
    private Node toolbar;
    private PdfMarkupEditor markupEditor;

    private DocumentViewer(PostIt postIt, String postName, List<Attachment> attachments,
                           String documentHtml, List<WebLink> links, Runnable onEditDocument) {
        this.postIt = postIt;
        this.postName = postName;
        this.attachments = new ArrayList<>(attachments);
        this.documentHtml = documentHtml == null ? "" : documentHtml;
        this.links = links == null ? List.of() : new ArrayList<>(links);
        this.onEditDocument = onEditDocument;
    }

    /**
     * Only one viewer per post-it: if it is already open it comes to the front instead
     * (two viewers would save the PDF annotations over each other).
     *
     * @param key            identifies the post-it (its creation date)
     * @param show           the section shown first: null for the document (or the note), or one of the attachments
     * @param documentHtml   the post-it written as a document, if any
     * @param onEditDocument opens the document editor (null to hide the button)
     */
    public static void show(String key, Window owner, PostIt postIt, String postName, List<Attachment> attachments, Attachment show,
                            String documentHtml, List<WebLink> links, Runnable onEditDocument) {
        Optional<Stage> open = SingleWindows.get(VIEWER + key);
        if (open.isPresent()) {
            if (SingleWindows.usableFrom(open.get(), owner)) {
                DocumentViewer viewer = (DocumentViewer) open.get().getProperties().get(DocumentViewer.class);
                if (show != null) viewer.sections.getSelectionModel().select(show);
                SingleWindows.focus(open.get());
                return;
            }
            // Opened from a window that is now blocked (e.g. by the post-it editor): closing it
            // saves its annotations, then it opens again here
            open.get().hide();
        }
        DocumentViewer viewer = new DocumentViewer(postIt, postName, attachments, documentHtml, links, onEditDocument);
        viewer.build(owner);
        viewer.sections.getSelectionModel().select(show != null ? show : viewer.hasDocument() ? "document" : "note");
        SingleWindows.register(VIEWER + key, viewer.stage);
        viewer.stage.show();
    }

    private boolean hasDocument() {
        return !DocumentHtml.isEmpty(DocumentHtml.bodyOf(documentHtml));
    }

    private void build(Window owner) {
        root.setId("document");
        root.getStyleClass().add("window-root");
        toolbar = buildToolbar();
        root.setTop(toolbar);
        root.setLeft(buildSidebar());

        scroll.setFitToWidth(true);
        scroll.getStyleClass().add("document-scroll");
        center.getChildren().setAll(scroll);
        root.setCenter(center);

        ThemeRegistry.apply(root, "document");
        Rectangle2D screen = Screen.getPrimary().getVisualBounds();
        Scene scene = new Scene(root, Math.min(1100, screen.getWidth() * 0.9), Math.min(860, screen.getHeight() * 0.92));
        // "+" needs Shift on many keyboards (Swiss: Shift+1): see ZoomKeys
        scene.addEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED, event -> {
            if (ZoomKeys.zoomIn(event)) zoomBy(ZOOM_STEP);
            else if (ZoomKeys.zoomOut(event)) zoomBy(-ZOOM_STEP);
            else if (ZoomKeys.reset(event)) zoom.set(1);
            else return;
            event.consume();
        });
        // Closed after the key event, not during it (JavaFX 14 on GTK can crash otherwise)
        scene.getAccelerators().put(new KeyCodeCombination(KeyCode.ESCAPE), () -> Platform.runLater(stage::close));
        scene.getAccelerators().put(new KeyCodeCombination(KeyCode.W, KeyCombination.SHORTCUT_DOWN), () -> Platform.runLater(stage::close));
        scene.getAccelerators().put(new KeyCodeCombination(KeyCode.P, KeyCombination.SHORTCUT_DOWN), () -> Platform.runLater(this::print));
        scene.getAccelerators().put(new KeyCodeCombination(KeyCode.F1), () -> Platform.runLater(this::showShortcuts));
        if (onEditDocument != null)
            scene.getAccelerators().put(new KeyCodeCombination(KeyCode.D, KeyCombination.SHORTCUT_DOWN), () -> Platform.runLater(this::editDocument));
        // The keys of the PDF annotations (tools, colors, undo...), except while writing in a field
        scene.addEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED, event -> {
            if (scene.getFocusOwner() instanceof TextInputControl) return;
            if (markupEditor != null && markupEditor.handleKey(event)) {
                event.consume();
                return;
            }
            if (navigate(event)) event.consume();
        });
        // Ctrl + mouse wheel zooms, like in every document viewer
        // Ctrl + scroll (mouse wheel or two fingers on the touchpad) and touchpad pinch zoom,
        // on the PDF pages as well as on the document
        center.addEventFilter(javafx.scene.input.ScrollEvent.SCROLL, event -> {
            if (event.isShortcutDown() && event.getDeltaY() != 0) {
                zoomAt(zoom.get() * Math.pow(1.0015, event.getDeltaY()), event.getSceneY());
                event.consume();
            }
        });
        center.addEventFilter(javafx.scene.input.ZoomEvent.ZOOM, event -> {
            setZoom(zoom.get() * event.getZoomFactor());
            event.consume();
        });

        if (WindowModes.ownerNeeded(owner)) stage.initOwner(owner);
        stage.setScene(scene);
        WindowModes.install(stage, scene, "document_viewer");
        WindowModes.doubleClickMaximizes(stage, toolbar);
        stage.setTitle(titleOf(postIt) + " - Post Manager");
        stage.getIcons().addAll(new Image("org/uygar/images/app_icon_64.png"), new Image("org/uygar/images/app_icon_32.png"));
        stage.getProperties().put(DocumentViewer.class, this);
        stage.setOnHidden(e -> {
            closeMarkup();
            openPdfs.forEach(PdfView::close);
        });
    }

    private void editDocument() {
        stage.close();
        onEditDocument.run();
    }

    private void showShortcuts() {
        List<String[]> rows = new ArrayList<>(List.of(
                new String[]{"Finestra"},
                new String[]{"Ctrl+D", "Modifica il documento"},
                new String[]{"Ctrl+P", "Stampa"},
                new String[]{"Esc  ·  Ctrl+W", "Chiudi"},
                new String[]{"F11", "Schermo intero"},
                new String[]{"Pagine"},
                new String[]{"↑ ↓", "Scorri"},
                new String[]{"← →  ·  Pag↑ Pag↓", "Pagina precedente, successiva"},
                new String[]{"Home  ·  Fine", "Prima e ultima pagina"},
                new String[]{"Ctrl+ +  ·  Ctrl+ −  ·  Ctrl+0", "Zoom avanti, indietro, 100%"},
                new String[]{"Annotazioni sui PDF"},
                new String[]{"Ctrl+Z  ·  Ctrl+Y", "Annulla, ripeti"},
                new String[]{"Ctrl+S", "Salva le annotazioni"},
                new String[]{"Canc", "Elimina l'annotazione scelta"},
                new String[]{"F1", "Queste scorciatoie"}));
        if (onEditDocument == null) rows.remove(1);
        Dialogs.shortcuts(stage, "Documento e allegati", rows.toArray(new String[0][]));
    }

    // ------------------------------------------------------------------ toolbar

    private Node buildToolbar() {
        Rectangle swatch = new Rectangle(14, 14, postIt.getColore().postItColor);
        swatch.setArcWidth(5);
        swatch.setArcHeight(5);
        swatch.getStyleClass().add("swatch");

        Label title = new Label(titleOf(postIt));
        title.getStyleClass().add("toolbar-title");
        Label post = new Label(postName == null ? "" : "in " + postName);
        post.getStyleClass().add("muted");

        Button zoomOut = new Button("−");
        zoomOut.setOnAction(e -> zoomBy(-ZOOM_STEP));
        Button zoomIn = new Button("+");
        zoomIn.setOnAction(e -> zoomBy(ZOOM_STEP));
        Button zoomReset = new Button();
        zoomReset.textProperty().bind(Bindings.createStringBinding(() -> Math.round(zoom.get() * 100) + "%", zoom));
        zoomReset.setMinWidth(64);
        zoomReset.setOnAction(e -> zoom.set(1));
        zoomReset.setTooltip(new Tooltip("Ripristina lo zoom (Ctrl+0)"));
        Button fit = new Button("↔ Adatta");
        fit.setTooltip(new Tooltip("Adatta la pagina alla larghezza della finestra"));
        fit.setOnAction(e -> fitWidth());
        HBox zoomBox = new HBox(zoomOut, zoomReset, zoomIn, fit);
        zoomBox.getStyleClass().add("segmented");

        Button print = new Button("Stampa...");
        print.setOnAction(e -> print());
        Button fullScreen = new Button("⛶");
        fullScreen.setTooltip(new Tooltip("Schermo intero (F11, Esc per uscire)"));
        fullScreen.setOnAction(e -> WindowModes.toggleFullScreen(stage));

        openExternally.setOnAction(e -> {
            Object selected = sections.getSelectionModel().getSelectedItem();
            if (selected instanceof Attachment) DesktopIntegration.open(((Attachment) selected).getPath());
        });
        openExternally.setTooltip(new Tooltip("Apri l'allegato con l'applicazione predefinita del sistema"));

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        // The saved links, as icons that open in the browser
        HBox linkIcons = new HBox(5);
        linkIcons.setAlignment(Pos.CENTER_LEFT);
        links.forEach(link -> linkIcons.getChildren().add(LinkIcons.icon(link, 22)));

        HBox toolbar = new HBox(10, swatch, title, post, linkIcons, spacer, pageInfo, zoomBox, fullScreen, openExternally, print);
        if (onEditDocument != null) {
            Button edit = new Button(hasDocument() ? "✎ Modifica documento" : "✎ Scrivi come documento");
            edit.getStyleClass().add("accent");
            edit.setTooltip(new Tooltip("Apri l'editor del documento (Ctrl+D)"));
            edit.setOnAction(e -> editDocument());
            toolbar.getChildren().add(edit);
        }
        toolbar.setAlignment(Pos.CENTER_LEFT);
        toolbar.getStyleClass().add("document-toolbar");
        pageInfo.getStyleClass().add("muted");
        return toolbar;
    }

    // Arrows: ↑ ↓ scroll, ← → and Page Up/Down change page, Home/End first and last page
    private boolean navigate(javafx.scene.input.KeyEvent event) {
        if (event.isShortcutDown() || event.isAltDown() || event.isMetaDown()) return false;
        if (!center.getChildren().contains(scroll) || scroll.getContent() == null) return false;
        PdfView pdf = currentPdf();
        double contentHeight = scroll.getContent().getBoundsInLocal().getHeight();
        double viewport = scroll.getViewportBounds().getHeight();
        double range = Math.max(1, contentHeight - viewport);
        switch (event.getCode()) {
            case DOWN: case KP_DOWN:
                scroll.setVvalue(Math.min(1, scroll.getVvalue() + 70 / range));
                return true;
            case UP: case KP_UP:
                scroll.setVvalue(Math.max(0, scroll.getVvalue() - 70 / range));
                return true;
            case RIGHT: case KP_RIGHT: case PAGE_DOWN:
                if (pdf != null && event.getCode() != javafx.scene.input.KeyCode.PAGE_DOWN) pdf.showPage(pdf.currentPage() + 1);
                else scroll.setVvalue(Math.min(1, scroll.getVvalue() + viewport * 0.9 / range));
                return true;
            case LEFT: case KP_LEFT: case PAGE_UP:
                if (pdf != null && event.getCode() != javafx.scene.input.KeyCode.PAGE_UP) pdf.showPage(pdf.currentPage() - 1);
                else scroll.setVvalue(Math.max(0, scroll.getVvalue() - viewport * 0.9 / range));
                return true;
            case SPACE:
                scroll.setVvalue(Math.min(1, scroll.getVvalue() + (event.isShiftDown() ? -1 : 1) * viewport * 0.9 / range));
                return true;
            case HOME:
                scroll.setVvalue(0);
                return true;
            case END:
                scroll.setVvalue(1);
                return true;
            default:
                return false;
        }
    }

    private PdfView currentPdf() {
        Node content = scroll.getContent();
        if (content instanceof VBox && !((VBox) content).getChildren().isEmpty()
                && ((VBox) content).getChildren().get(0) instanceof PdfView)
            return (PdfView) ((VBox) content).getChildren().get(0);
        return null;
    }

    private void fitWidth() {
        double available = scroll.getViewportBounds().getWidth() - 56;
        if (available > 100) setZoom(Math.min(1.6, available / PdfView.BASE_WIDTH));
    }

    private void fitWidthIfTooWide() {
        double available = scroll.getViewportBounds().getWidth() - 56;
        if (available > 100 && zoom.get() * PdfView.BASE_WIDTH > available) fitWidth();
    }

    // Zooms keeping still the point under the fingers (two fingers + Ctrl on the touchpad)
    private void zoomAt(double value, double sceneY) {
        Node content = scroll.getContent();
        if (content == null || !center.getChildren().contains(scroll)) {
            setZoom(value);
            return;
        }
        double before = zoom.get();
        double viewportHeight = scroll.getViewportBounds().getHeight();
        double contentHeight = content.getBoundsInLocal().getHeight();
        double offset = scroll.getVvalue() * Math.max(0, contentHeight - viewportHeight);
        double mouseInViewport = scroll.sceneToLocal(0, sceneY).getY();
        double pointInContent = offset + mouseInViewport;
        setZoom(value);
        double ratio = zoom.get() / before;
        if (ratio == 1) return;
        scroll.layout();
        double newHeight = content.getBoundsInLocal().getHeight();
        double newOffset = pointInContent * ratio - mouseInViewport;
        if (newHeight > viewportHeight)
            scroll.setVvalue(Math.max(0, Math.min(1, newOffset / (newHeight - viewportHeight))));
    }

    private void zoomBy(double delta) {
        setZoom(zoom.get() + delta);
    }

    private void setZoom(double value) {
        zoom.set(Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, Math.round(value * 100) / 100.0)));
    }

    // ------------------------------------------------------------------ sidebar

    private Node buildSidebar() {
        if (hasDocument()) sections.getItems().add("document");
        sections.getItems().add("note");
        sections.getItems().addAll(attachments);
        sections.setCellFactory(list -> new ListCell<>() {
            @Override
            protected void updateItem(Object item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                    setGraphic(null);
                    return;
                }
                boolean note = "note".equals(item);
                boolean document = "document".equals(item);
                Label icon = new Label(document ? "DOC" : note ? "✎" : ((Attachment) item).isPdf() ? "PDF" : ((Attachment) item).isImage() ? "IMG" : "FILE");
                icon.getStyleClass().addAll("file-badge", document || note ? "file-badge-note" : "file-badge-" + icon.getText().toLowerCase());
                Label name = new Label(document ? "Documento" : note ? "Scheda del post-it" : ((Attachment) item).getName());
                note = note || document;
                name.setMaxWidth(170);
                HBox box = new HBox(8, icon, name);
                box.setAlignment(Pos.CENTER_LEFT);
                setText(null);
                setGraphic(box);
                setTooltip(note ? null : new Tooltip(((Attachment) item).getName()));
            }
        });
        sections.getSelectionModel().selectedItemProperty().addListener((obs, old, selected) -> showSection(selected));

        Label heading = new Label("CONTENUTO");
        heading.getStyleClass().add("card-title");
        Label count = new Label(attachments.isEmpty() ? "Nessun allegato" :
                attachments.size() == 1 ? "1 allegato" : attachments.size() + " allegati");
        count.getStyleClass().add("muted");
        VBox sidebar = new VBox(8, heading, sections, count);
        VBox.setVgrow(sections, Priority.ALWAYS);
        sidebar.getStyleClass().add("document-sidebar");
        sidebar.setPrefWidth(240);
        return sidebar;
    }

    private void closeMarkup() {
        if (markupEditor != null) markupEditor.close();
        markupEditor = null;
        root.setTop(toolbar);
        root.setRight(null);
    }

    // The annotation tools above the PDF and the list of annotations on its right
    private void openMarkup(PdfView pdf, Attachment attachment) {
        if (!pdf.isLoaded()) return;
        markupEditor = new PdfMarkupEditor(pdf, attachment.getPath().toFile(), stage,
                count -> onMarkupSaved(attachment, count));
        markupEditor.setOnRestored(() -> showSection(attachment));
        root.setTop(new VBox(toolbar, markupEditor.toolbar()));
        root.setRight(markupEditor.panel());
    }

    private void onMarkupSaved(Attachment attachment, int count) {
        AppController.current().ifPresent(app -> {
            AttachmentStore.setMarkupCount(app.dataMiner, attachment.getPath(), count);
            postIt.setMarkupCount(AttachmentStore.markupCountOf(app.dataMiner, postIt.getDataCreazione().toString()));
        });
    }

    private void showSection(Object selected) {
        if (selected == null) return;
        closeMarkup();
        openExternally.setDisable(!(selected instanceof Attachment));
        pageInfo.setText("");
        if ("document".equals(selected)) {
            center.getChildren().setAll(documentView());
            return;
        }
        center.getChildren().setAll(scroll);
        Node content;
        if ("note".equals(selected)) {
            content = buildNotePage();
        } else {
            Attachment attachment = (Attachment) selected;
            if (!attachment.getPath().toFile().exists()) {
                content = message("Il file non esiste più:\n" + attachment.getPath());
            } else if (attachment.isPdf()) {
                PdfView pdf = new PdfView(attachment.getPath().toFile(), zoom);
                openPdfs.add(pdf);
                pageInfo.setText(pdf.getPageCount() == 1 ? "1 pagina" : pdf.getPageCount() + " pagine");
                pdf.attachTo(scroll);
                openMarkup(pdf, attachment);
                // The whole width of the page visible: no need to scroll left and right
                Platform.runLater(this::fitWidthIfTooWide);
                content = pdf;
            } else if (attachment.isImage()) {
                ImageView image = new ImageView(new Image(attachment.getPath().toUri().toString(), true));
                image.setPreserveRatio(true);
                image.fitWidthProperty().bind(zoom.multiply(PdfView.BASE_WIDTH));
                StackPane page = new StackPane(image);
                page.getStyleClass().add("pdf-page");
                page.setMaxWidth(Region.USE_PREF_SIZE);
                content = page;
            } else {
                Button open = new Button("Apri con l'applicazione predefinita");
                open.getStyleClass().add("accent");
                open.setOnAction(e -> DesktopIntegration.open(attachment.getPath()));
                VBox box = new VBox(12, new Label("L'anteprima di questo tipo di file non è disponibile."), open);
                box.setAlignment(Pos.CENTER);
                content = wrapPage(box);
            }
        }
        VBox holder = new VBox(content);
        holder.setAlignment(Pos.TOP_CENTER);
        holder.getStyleClass().add("document-canvas");
        scroll.setContent(holder);
        scroll.setVvalue(0);
    }

    // The document written by the user, as a page; links open in the browser
    private WebView documentView() {
        if (documentView != null) return documentView;
        documentView = new WebView();
        documentView.setContextMenuEnabled(false);
        String page = DocumentHtml.page(DocumentHtml.bodyOf(documentHtml), false);
        documentView.zoomProperty().bind(zoom);
        documentView.getEngine().locationProperty().addListener((obs, oldLocation, location) -> {
            if (location != null && location.matches("(?i)^(https?|mailto|ftp):.*")) {
                DesktopIntegration.openUrl(location);
                Platform.runLater(() -> documentView.getEngine().loadContent(page));
            }
        });
        documentView.getEngine().loadContent(page);
        return documentView;
    }

    private Node message(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("document-error");
        return wrapPage(label);
    }

    private Node wrapPage(Node node) {
        StackPane page = new StackPane(node);
        page.getStyleClass().add("paper");
        page.setMaxWidth(PdfView.BASE_WIDTH);
        page.setMinHeight(300);
        return page;
    }

    // ------------------------------------------------------------------ note page

    private Node buildNotePage() {
        VBox paper = new VBox(18);
        paper.getStyleClass().add("paper");
        paper.maxWidthProperty().bind(zoom.multiply(PdfView.BASE_WIDTH));
        paper.minHeightProperty().bind(zoom.multiply(PdfView.BASE_WIDTH * 1.2));
        paper.styleProperty().bind(Bindings.createStringBinding(() ->
                "-fx-font-size: " + Math.round(14 * zoom.get()) + "px;", zoom));

        // A band in the color of the note, as on the board
        Region band = new Region();
        band.setMinHeight(10);
        band.setStyle("-fx-background-color: " + postIt.getColore().getPostItColorWebFormat()
                + "; -fx-background-radius: 4;");

        Text title = new Text(titleOf(postIt));
        title.getStyleClass().add("paper-title");
        TextFlow titleFlow = new TextFlow(title);

        FlowPane chips = new FlowPane(8, 8);
        if (postName != null) chips.getChildren().add(chip("Post", postName, null));
        if (postIt.getDataScadenza() != null) {
            boolean expired = postIt.getDataScadenza().isBefore(LocalDateTime.now()) && postIt.isUndone();
            chips.getChildren().add(chip("Scadenza", postIt.getDataScadenza().format(FULL_DATE), expired ? "chip-danger" : null));
        }
        chips.getChildren().add(chip("Stato", postIt.isFatto() ? "Fatto" : "Da fare", postIt.isFatto() ? "chip-success" : null));
        if (postIt.getPriority() > 0)
            chips.getChildren().add(chip("Priorità", postIt.getPriority() + " / 10", null));
        chips.getChildren().add(chip("Promemoria", Reminder.fromMinutes(postIt.getReminder()).toString(), null));

        Separator separator = new Separator();

        String body = postIt.getTesto() == null || postIt.getTesto().isBlank() ? "Nessuna descrizione." : postIt.getTesto();
        Text text = new Text(body);
        text.getStyleClass().add("paper-body");
        TextFlow bodyFlow = new TextFlow(text);
        bodyFlow.setLineSpacing(4);

        paper.getChildren().addAll(band, titleFlow, chips, separator, bodyFlow);

        if (!attachments.isEmpty()) {
            Label heading = new Label("Allegati");
            heading.getStyleClass().add("paper-heading");
            VBox list = new VBox(6);
            for (Attachment attachment : attachments) {
                Hyperlink link = new Hyperlink(attachment.getName());
                link.setOnAction(e -> sections.getSelectionModel().select(attachment));
                list.getChildren().add(link);
            }
            paper.getChildren().addAll(new Separator(), heading, list);
        }

        if (!links.isEmpty()) {
            Label heading = new Label("Link");
            heading.getStyleClass().add("paper-heading");
            VBox list = new VBox(8);
            for (WebLink link : links) {
                Hyperlink open = new Hyperlink(link.getLabel() + "  —  " + link.getUrl());
                open.setOnAction(e -> DesktopIntegration.openUrl(link.getUrl()));
                HBox row = new HBox(8, LinkIcons.icon(link, 20), open);
                row.setAlignment(Pos.CENTER_LEFT);
                list.getChildren().add(row);
            }
            paper.getChildren().addAll(new Separator(), heading, list);
        }

        if (postIt.getDataCreazione() != null) {
            Label created = new Label("Creato " + postIt.getDataCreazione().format(FULL_DATE));
            created.getStyleClass().add("muted");
            Region grow = new Region();
            VBox.setVgrow(grow, Priority.ALWAYS);
            paper.getChildren().addAll(grow, created);
        }
        VBox.setMargin(paper, new Insets(0));
        return paper;
    }

    private Node chip(String key, String value, String extraClass) {
        Label keyLabel = new Label(key);
        keyLabel.getStyleClass().add("chip-key");
        Label valueLabel = new Label(value);
        valueLabel.getStyleClass().add("chip-value");
        HBox chip = new HBox(6, keyLabel, valueLabel);
        chip.setAlignment(Pos.CENTER_LEFT);
        chip.getStyleClass().add("chip");
        if (extraClass != null) chip.getStyleClass().add(extraClass);
        return chip;
    }

    private static String titleOf(PostIt postIt) {
        return postIt.getTitolo() == null || postIt.getTitolo().isBlank() ? "Post-it senza titolo" : postIt.getTitolo();
    }

    // ------------------------------------------------------------------ print

    private void print() {
        Node content = scroll.getContent();
        if (content == null) return;
        PrinterJob job = PrinterJob.createPrinterJob();
        if (job == null) {
            Dialogs.error(stage, "Nessuna stampante disponibile", "Non è stata trovata nessuna stampante configurata.");
            return;
        }
        if (job.showPrintDialog(stage)) {
            Node page = ((VBox) content).getChildren().get(0);
            if (page instanceof PdfView) {
                // One printed page per PDF page
                for (Node pdfPage : ((PdfView) page).getChildren())
                    if (!job.printPage(pdfPage)) break;
            } else {
                job.printPage(page);
            }
            job.endJob();
        }
    }

}
