package org.uygar.postit.controllers.post.document.markup;

import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Cursor;
import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.shape.*;
import javafx.scene.transform.Scale;
import javafx.stage.Popup;
import javafx.stage.Window;
import javafx.util.Duration;
import org.uygar.postit.controllers.application.utils.Dialogs;
import org.uygar.postit.controllers.post.document.PdfView;

import java.io.File;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;

/**
 * Annotating a PDF: highlighter, underline, strike-out, pen, notes, boxes and arrows, an
 * eraser, undo, and the list of every annotation. The annotations are saved in the PDF
 * itself (standard annotations) a moment after each change and when the view is closed.
 */
public class PdfMarkupEditor {

    public enum Tool {
        SELECT("Seleziona", "V", "Seleziona il testo per evidenziarlo o copiarlo, clicca un'annotazione per modificarla"),
        HIGHLIGHT("Evidenzia", "H", "Trascina sul testo per evidenziarlo"),
        UNDERLINE("Sottolinea", "U", "Trascina sul testo per sottolinearlo"),
        STRIKEOUT("Barra", "S", "Trascina sul testo per barrarlo"),
        PEN("Penna", "P", "Disegna a mano libera"),
        NOTE("Nota", "N", "Clicca dove vuoi lasciare una nota"),
        BOX("Riquadro", "R", "Trascina per disegnare un riquadro"),
        ARROW("Freccia", "A", "Trascina per disegnare una freccia"),
        ERASER("Gomma", "E", "Clicca o passa sulle annotazioni per cancellarle");

        public final String label, key, help;

        Tool(String label, String key, String help) {
            this.label = label;
            this.key = key;
            this.help = help;
        }
    }

    public static final Color[] COLORS = {Color.web("#ffd84d"), Color.web("#7ed957"), Color.web("#ff7eb6"),
            Color.web("#59c3ff"), Color.web("#e5484d"), Color.web("#9b72e0"), Color.web("#2b2f36")};
    private static final String[] COLOR_NAMES = {"Giallo", "Verde", "Rosa", "Azzurro", "Rosso", "Viola", "Nero"};
    private static final Color SELECTION = Color.web("#3a6ee0");

    private final PdfView pdf;
    private final File file;
    private final Window owner;
    private final IntConsumer onSaved;

    private List<Markup> markups;
    private final Deque<List<Markup>> undo = new ArrayDeque<>();
    private final Deque<List<Markup>> redo = new ArrayDeque<>();
    private final Map<Integer, Layer> layers = new HashMap<>();
    private final Map<Tool, Color> colors = new EnumMap<>(Tool.class);
    private Tool tool = Tool.SELECT;
    private String selectedId;
    private final boolean readOnly;

    private final ExecutorService saver = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "pdf-markup-save");
        thread.setDaemon(true);
        return thread;
    });
    private final PauseTransition autosave = new PauseTransition(Duration.seconds(1.2));
    private volatile int savedVersion, version;
    private final Label status = new Label();

    private final Map<Tool, ToggleButton> toolButtons = new EnumMap<>(Tool.class);
    private final List<ToggleButton> colorButtons = new ArrayList<>();
    private final Button undoButton = new Button("↶");
    private final Button redoButton = new Button("↷");
    private final ListView<Markup> list = new ListView<>();
    private final Label listTitle = new Label();
    private VBox panel;
    private Popup selectionBar;

    public PdfMarkupEditor(PdfView pdf, File file, Window owner, IntConsumer onSaved) {
        this.pdf = pdf;
        this.file = file;
        this.owner = owner;
        this.onSaved = onSaved;
        this.readOnly = pdf.isEncrypted() || !file.canWrite();
        this.markups = new ArrayList<>(pdf.getInitialMarkups());
        colors.put(Tool.HIGHLIGHT, COLORS[0]);
        colors.put(Tool.UNDERLINE, COLORS[3]);
        colors.put(Tool.STRIKEOUT, COLORS[4]);
        colors.put(Tool.PEN, COLORS[4]);
        colors.put(Tool.NOTE, COLORS[0]);
        colors.put(Tool.BOX, COLORS[4]);
        colors.put(Tool.ARROW, COLORS[4]);
        colors.put(Tool.SELECT, COLORS[0]);
        colors.put(Tool.ERASER, COLORS[0]);
        autosave.setOnFinished(e -> saveInBackground());
        pdf.addPageLayers(page -> {
            Layer layer = new Layer(page);
            layers.put(page, layer);
            return layer;
        });
        redrawAll();
        updateStatus(readOnly ? (pdf.isEncrypted() ? "PDF protetto: solo lettura" : "File di sola lettura") : "");
    }

    // ================================================================== toolbar and panel

    public Node toolbar() {
        HBox tools = new HBox();
        tools.getStyleClass().add("segmented");
        ToggleGroup group = new ToggleGroup();
        for (Tool t : Tool.values()) {
            ToggleButton button = new ToggleButton(t.label);
            button.getStyleClass().addAll("segment", "markup-tool");
            button.setToggleGroup(group);
            button.setFocusTraversable(false);
            button.setTooltip(new Tooltip(t.label + "  (" + t.key + ")\n" + t.help));
            button.setOnAction(e -> setTool(t));
            button.setDisable(readOnly && t != Tool.SELECT);
            toolButtons.put(t, button);
            tools.getChildren().add(button);
        }
        toolButtons.get(Tool.SELECT).setSelected(true);
        // Clicking the selected tool again must not leave no tool selected
        group.selectedToggleProperty().addListener((obs, old, now) -> {
            if (now == null && old != null) old.setSelected(true);
        });

        HBox swatches = new HBox(4);
        swatches.setAlignment(Pos.CENTER_LEFT);
        ToggleGroup colorGroup = new ToggleGroup();
        for (int i = 0; i < COLORS.length; i++) {
            Color color = COLORS[i];
            ToggleButton swatch = new ToggleButton();
            swatch.getStyleClass().add("markup-swatch");
            swatch.setStyle("-fx-background-color: " + web(color) + ";");
            swatch.setToggleGroup(colorGroup);
            swatch.setFocusTraversable(false);
            swatch.setTooltip(new Tooltip(COLOR_NAMES[i] + "  (" + (i + 1) + ")"));
            int index = i;
            swatch.setOnAction(e -> setColor(COLORS[index]));
            swatch.setDisable(readOnly);
            colorButtons.add(swatch);
            swatches.getChildren().add(swatch);
        }

        undoButton.setTooltip(new Tooltip("Annulla (Ctrl+Z)"));
        undoButton.setOnAction(e -> undo());
        redoButton.setTooltip(new Tooltip("Ripeti (Ctrl+Shift+Z)"));
        redoButton.setOnAction(e -> redo());
        undoButton.getStyleClass().add("markup-icon");
        redoButton.getStyleClass().add("markup-icon");
        undoButton.setFocusTraversable(false);
        redoButton.setFocusTraversable(false);

        status.getStyleClass().add("markup-status");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        HBox bar = new HBox(10, tools, swatches, undoButton, redoButton, spacer, status);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.getStyleClass().add("markup-toolbar");
        updateToolControls();
        return bar;
    }

    /** The list of the annotations, on the right of the PDF. */
    public Node panel() {
        if (panel != null) return panel;
        listTitle.getStyleClass().add("card-title");
        Button copyAll = new Button("Copia tutto");
        copyAll.getStyleClass().addAll("ghost", "small");
        copyAll.setTooltip(new Tooltip("Copia le parti evidenziate e le note, con il numero di pagina"));
        copyAll.setOnAction(e -> copy(allAsText()));
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox header = new HBox(6, listTitle, spacer, copyAll);
        header.setAlignment(Pos.CENTER_LEFT);

        list.getStyleClass().add("markup-list");
        list.setPlaceholder(new Label("Nessuna annotazione.\nUsa Evidenzia (H), Penna (P)\no Nota (N) sulla pagina."));
        list.setCellFactory(view -> new ListCell<>() {
            @Override
            protected void updateItem(Markup markup, boolean empty) {
                super.updateItem(markup, empty);
                if (empty || markup == null) {
                    setGraphic(null);
                    setText(null);
                    setContextMenu(null);
                    return;
                }
                Circle dot = new Circle(5, markup.color);
                dot.setStroke(Color.rgb(0, 0, 0, 0.25));
                Label kind = new Label(markup.type.label + " · p. " + (markup.page + 1));
                kind.getStyleClass().add("markup-kind");
                HBox top = new HBox(6, dot, kind);
                top.setAlignment(Pos.CENTER_LEFT);
                Label excerpt = new Label(markup.excerpt());
                excerpt.setWrapText(true);
                excerpt.getStyleClass().add("markup-excerpt");
                excerpt.setMaxHeight(58);
                excerpt.setPrefWidth(200);
                VBox box = new VBox(3, top, excerpt);
                setGraphic(box);
                setText(null);
                setContextMenu(menuFor(markup, null));
            }
        });
        list.getSelectionModel().selectedItemProperty().addListener((obs, old, markup) -> {
            if (markup == null) return;
            select(markup.id);
            pdf.scrollTo(markup.page, markup.bounds()[1]);
        });
        VBox.setVgrow(list, Priority.ALWAYS);

        Hyperlink restore = new Hyperlink("Ripristina il PDF originale...");
        restore.getStyleClass().add("muted");
        restore.setOnAction(e -> restoreOriginal());
        restore.setVisible(java.nio.file.Files.exists(PdfMarkupIO.originalOf(file.toPath())));
        restore.managedProperty().bind(restore.visibleProperty());

        panel = new VBox(8, header, list, restore);
        panel.getStyleClass().add("markup-panel");
        panel.setPrefWidth(250);
        panel.setMinWidth(220);
        refreshList();
        return panel;
    }

    private Runnable onRestored = () -> {
    };

    /** What to do after the original PDF was put back (reload the view). */
    public void setOnRestored(Runnable onRestored) {
        this.onRestored = onRestored;
    }

    private void restoreOriginal() {
        if (!Dialogs.confirmDanger(owner, "Ripristinare il PDF originale?",
                "Tutte le annotazioni fatte in Post Manager su questo PDF verranno tolte.", "Ripristina")) return;
        autosave.stop();
        saver.shutdown();
        try {
            saver.awaitTermination(10, TimeUnit.SECONDS);
            if (PdfMarkupIO.restoreOriginal(file.toPath())) {
                version = savedVersion = 0;
                onSaved.accept(0);
                onRestored.run();
            }
        } catch (Exception ex) {
            Dialogs.error(owner, "Ripristino non riuscito", ex.getMessage());
        }
    }

    // ================================================================== state

    public void setTool(Tool newTool) {
        if (readOnly && newTool != Tool.SELECT) return;
        tool = newTool;
        clearTextSelection();
        updateToolControls();
        layers.values().forEach(Layer::updateCursor);
    }

    private void setColor(Color color) {
        colors.put(tool, color);
        // The color applies also to the selected annotation
        Markup selected = find(selectedId);
        if (selected != null && !selected.color.equals(color)) replace(selected, selected.withColor(color));
        updateToolControls();
    }

    private void updateToolControls() {
        ToggleButton button = toolButtons.get(tool);
        if (button != null) button.setSelected(true);
        Color current = colors.getOrDefault(tool, COLORS[0]);
        for (int i = 0; i < COLORS.length && i < colorButtons.size(); i++)
            colorButtons.get(i).setSelected(COLORS[i].equals(current));
        undoButton.setDisable(undo.isEmpty());
        redoButton.setDisable(redo.isEmpty());
    }

    private Markup find(String id) {
        if (id == null) return null;
        for (Markup markup : markups) if (markup.id.equals(id)) return markup;
        return null;
    }

    private void change(List<Markup> newMarkups) {
        undo.push(markups);
        if (undo.size() > 200) undo.removeLast();
        redo.clear();
        apply(newMarkups);
    }

    private void apply(List<Markup> newMarkups) {
        Set<Integer> pages = new HashSet<>();
        markups.forEach(m -> pages.add(m.page));
        newMarkups.forEach(m -> pages.add(m.page));
        markups = new ArrayList<>(newMarkups);
        pages.forEach(page -> {
            Layer layer = layers.get(page);
            if (layer != null) layer.redraw();
        });
        refreshList();
        updateToolControls();
        version++;
        updateStatus("Modifiche non salvate...");
        autosave.playFromStart();
    }

    private void add(Markup markup) {
        List<Markup> next = new ArrayList<>(markups);
        next.add(markup);
        change(next);
    }

    private void remove(Markup markup) {
        List<Markup> next = new ArrayList<>(markups);
        next.removeIf(m -> m.id.equals(markup.id));
        if (markup.id.equals(selectedId)) selectedId = null;
        change(next);
    }

    private void replace(Markup old, Markup now) {
        List<Markup> next = new ArrayList<>(markups);
        next.replaceAll(m -> m.id.equals(old.id) ? now : m);
        change(next);
    }

    public void undo() {
        if (undo.isEmpty()) return;
        redo.push(markups);
        apply(undo.pop());
    }

    public void redo() {
        if (redo.isEmpty()) return;
        undo.push(markups);
        apply(redo.pop());
    }

    private void select(String id) {
        String old = selectedId;
        selectedId = id;
        Markup before = find(old), now = find(id);
        if (before != null && layers.containsKey(before.page)) layers.get(before.page).redraw();
        if (now != null && layers.containsKey(now.page)) layers.get(now.page).redraw();
    }

    private void redrawAll() {
        layers.values().forEach(Layer::redraw);
    }

    private void refreshList() {
        List<Markup> sorted = new ArrayList<>(markups);
        sorted.sort(Comparator.comparingInt((Markup m) -> m.page).thenComparingDouble(m -> m.bounds()[1])
                .thenComparingDouble(m -> m.bounds()[0]));
        list.getItems().setAll(sorted);
        listTitle.setText("ANNOTAZIONI  " + markups.size());
    }

    // ================================================================== saving

    private void updateStatus(String text) {
        status.setText(text);
    }

    private void saveInBackground() {
        if (readOnly || version == savedVersion || saver.isShutdown()) return;
        List<Markup> snapshot = new ArrayList<>(markups);
        int savingVersion = version;
        updateStatus("Salvataggio...");
        saver.submit(() -> {
            try {
                PdfMarkupIO.save(file, snapshot);
                Platform.runLater(() -> {
                    savedVersion = savingVersion;
                    updateStatus(version == savedVersion ? "Salvato nel PDF ✓" : "Modifiche non salvate...");
                    onSaved.accept(snapshot.size());
                });
            } catch (Exception e) {
                Platform.runLater(() -> updateStatus("Non salvato: " + e.getMessage()));
            }
        });
    }

    /** Saves what is left and stops (the view is being closed). */
    public void close() {
        autosave.stop();
        if (selectionBar != null) selectionBar.hide();
        if (!readOnly && version != savedVersion && !saver.isShutdown()) {
            List<Markup> snapshot = new ArrayList<>(markups);
            saver.submit(() -> {
                try {
                    PdfMarkupIO.save(file, snapshot);
                    Platform.runLater(() -> onSaved.accept(snapshot.size()));
                } catch (Exception e) {
                    Platform.runLater(() -> Dialogs.error(null, "Annotazioni non salvate",
                            "Non è stato possibile salvare le annotazioni in " + file.getName() + ":\n" + e.getMessage()));
                }
            });
        }
        saver.shutdown();
        try {
            saver.awaitTermination(15, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    // ================================================================== keyboard

    /** Keys of the PDF view; returns true when used. */
    public boolean handleKey(KeyEvent event) {
        if (event.isShortcutDown()) {
            if (event.getCode() == KeyCode.Z) {
                if (event.isShiftDown()) redo();
                else undo();
                return true;
            }
            if (event.getCode() == KeyCode.Y) {
                redo();
                return true;
            }
            if (event.getCode() == KeyCode.C) {
                String text = selectedText();
                if (!text.isEmpty()) {
                    copy(text);
                    return true;
                }
            }
            if (event.getCode() == KeyCode.S) {
                saveInBackground();
                return true;
            }
            return false;
        }
        if (event.isAltDown()) return false;
        if (event.getCode() == KeyCode.DELETE || event.getCode() == KeyCode.BACK_SPACE) {
            Markup selected = find(selectedId);
            if (selected != null && !readOnly) {
                remove(selected);
                return true;
            }
            return false;
        }
        if (event.getCode() == KeyCode.ESCAPE) {
            boolean used = selectedId != null || hasTextSelection();
            select(null);
            clearTextSelection();
            if (tool != Tool.SELECT) {
                setTool(Tool.SELECT);
                used = true;
            }
            return used;
        }
        String key = event.getText() == null ? "" : event.getText().toUpperCase(Locale.ROOT);
        for (Tool t : Tool.values())
            if (t.key.equals(key)) {
                setTool(t);
                return true;
            }
        if (key.length() == 1 && key.charAt(0) >= '1' && key.charAt(0) <= '0' + COLORS.length && !readOnly) {
            setColor(COLORS[key.charAt(0) - '1']);
            return true;
        }
        return false;
    }

    // ================================================================== text selection (select tool)

    private Layer selectionLayer;
    private int selectionFrom = -1, selectionTo = -1;

    private boolean hasTextSelection() {
        return selectionLayer != null && selectionFrom >= 0 && selectionTo >= 0;
    }

    private String selectedText() {
        return hasTextSelection() ? selectionLayer.text.text(selectionFrom, selectionTo) : "";
    }

    private void clearTextSelection() {
        if (selectionLayer != null) selectionLayer.temp.getChildren().clear();
        selectionLayer = null;
        selectionFrom = selectionTo = -1;
        if (selectionBar != null) selectionBar.hide();
    }

    private void showSelectionBar(double screenX, double screenY) {
        if (selectionBar != null) selectionBar.hide();
        HBox bar = new HBox(2);
        bar.getStyleClass().add("markup-selection-bar");
        if (!readOnly) {
            bar.getChildren().addAll(
                    selectionAction("Evidenzia", () -> markSelection(Markup.Type.HIGHLIGHT, colors.get(Tool.HIGHLIGHT), null)),
                    selectionAction("Sottolinea", () -> markSelection(Markup.Type.UNDERLINE, colors.get(Tool.UNDERLINE), null)),
                    selectionAction("Barra", () -> markSelection(Markup.Type.STRIKEOUT, colors.get(Tool.STRIKEOUT), null)),
                    selectionAction("Commenta...", () -> {
                        String comment = askComment("Commento sul testo evidenziato", "");
                        if (comment != null) markSelection(Markup.Type.HIGHLIGHT, colors.get(Tool.HIGHLIGHT), comment);
                    }));
        }
        bar.getChildren().add(selectionAction("Copia", () -> {
            copy(selectedText());
            clearTextSelection();
        }));
        ThemeAware.style(bar);
        selectionBar = new Popup();
        selectionBar.setAutoHide(true);
        selectionBar.getContent().add(bar);
        selectionBar.show(owner, screenX - 120, screenY + 14);
    }

    private Button selectionAction(String label, Runnable action) {
        Button button = new Button(label);
        button.getStyleClass().add("markup-selection-action");
        button.setFocusTraversable(false);
        button.setOnAction(e -> {
            if (selectionBar != null) selectionBar.hide();
            action.run();
        });
        return button;
    }

    private void markSelection(Markup.Type type, Color color, String comment) {
        if (!hasTextSelection()) return;
        Layer layer = selectionLayer;
        List<double[]> rects = layer.text.lineRects(selectionFrom, selectionTo);
        String text = layer.text.text(selectionFrom, selectionTo);
        clearTextSelection();
        if (!rects.isEmpty()) add(Markup.create(type, layer.page, color, rects, null, text, comment));
    }

    // ================================================================== menus and dialogs

    private ContextMenu menuFor(Markup markup, Runnable after) {
        ContextMenu menu = new ContextMenu();
        if (!readOnly) {
            Menu colorMenu = new Menu("Colore");
            for (int i = 0; i < COLORS.length; i++) {
                Color color = COLORS[i];
                Rectangle swatch = new Rectangle(14, 14, color);
                swatch.setArcWidth(5);
                swatch.setArcHeight(5);
                MenuItem item = new MenuItem(COLOR_NAMES[i], swatch);
                item.setOnAction(e -> {
                    Markup current = find(markup.id);
                    if (current != null) replace(current, current.withColor(color));
                });
                colorMenu.getItems().add(item);
            }
            MenuItem comment = new MenuItem(markup.comment.isBlank() ? "Aggiungi un commento..." : "Modifica il commento...");
            comment.setOnAction(e -> editComment(markup.id));
            menu.getItems().addAll(comment, colorMenu);
        }
        if (!markup.text.isBlank()) {
            MenuItem copyText = new MenuItem("Copia il testo");
            copyText.setOnAction(e -> copy(markup.text));
            menu.getItems().add(copyText);
        }
        if (!readOnly) {
            MenuItem delete = new MenuItem("Elimina   (Canc)");
            delete.getStyleClass().add("danger-item");
            delete.setOnAction(e -> {
                Markup current = find(markup.id);
                if (current != null) remove(current);
            });
            menu.getItems().addAll(new SeparatorMenuItem(), delete);
        }
        if (after != null) menu.setOnHidden(e -> after.run());
        return menu;
    }

    private void editComment(String id) {
        Markup markup = find(id);
        if (markup == null) return;
        String comment = askComment(markup.type == Markup.Type.NOTE ? "Nota" : "Commento", markup.comment);
        Markup current = find(id);
        if (comment != null && current != null && !comment.equals(current.comment)) replace(current, current.withComment(comment));
    }

    /** A multi-line text dialog; null when cancelled. */
    private String askComment(String title, String initial) {
        Dialog<String> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle(title);
        dialog.setHeaderText(title);
        TextArea area = new TextArea(initial);
        area.setWrapText(true);
        area.setPrefRowCount(6);
        area.setPrefColumnCount(36);
        Label hint = new Label("Ctrl+Invio per salvare");
        hint.getStyleClass().add("muted");
        VBox content = new VBox(6, area, hint);
        content.setPadding(new Insets(4, 0, 0, 0));
        dialog.getDialogPane().setContent(content);
        ButtonType save = new ButtonType("Salva", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.CANCEL, save);
        Dialogs.style(dialog.getDialogPane());
        area.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ENTER && e.isShortcutDown()) {
                e.consume();
                // The dialog closes after the key event (closing during it can crash JavaFX 14 on GTK)
                Platform.runLater(() -> ((Button) dialog.getDialogPane().lookupButton(save)).fire());
            }
        });
        dialog.setResultConverter(button -> button == save ? area.getText().strip() : null);
        Platform.runLater(area::requestFocus);
        return dialog.showAndWait().orElse(null);
    }

    private static void copy(String text) {
        if (text == null || text.isEmpty()) return;
        ClipboardContent content = new ClipboardContent();
        content.putString(text);
        Clipboard.getSystemClipboard().setContent(content);
    }

    private String allAsText() {
        StringBuilder text = new StringBuilder(file.getName()).append("\n\n");
        for (Markup markup : list.getItems()) {
            if (!markup.text.isBlank()) text.append("«").append(markup.text.strip()).append("»");
            else text.append(markup.type.label);
            text.append(" (p. ").append(markup.page + 1).append(")");
            if (!markup.comment.isBlank()) text.append("\n  ").append(markup.comment.strip().replace("\n", "\n  "));
            text.append("\n");
        }
        return text.toString();
    }

    private static String web(Color color) {
        return String.format("#%02x%02x%02x", (int) Math.round(color.getRed() * 255),
                (int) Math.round(color.getGreen() * 255), (int) Math.round(color.getBlue() * 255));
    }

    /** Popups are separate windows: they need the theme too. */
    private static final class ThemeAware {
        static void style(javafx.scene.Parent node) {
            // The colors of the theme are defined on ".root"
            if (!node.getStyleClass().contains("root")) node.getStyleClass().add(0, "root");
            org.uygar.postit.system.ThemeRegistry.apply(node, "document");
        }
    }

    // ================================================================== the layer on a page

    private final class Layer extends Pane {

        final int page;
        final Group drawn = new Group();
        final Group temp = new Group();
        PageText text = PageText.EMPTY;

        // Current gesture
        private double startX, startY;
        private int anchor = -1;
        private List<double[]> stroke;
        private Node preview;
        private Markup pressedMarkup;
        private boolean dragged;
        private final Tooltip hoverTip = new Tooltip();
        private String hoverId;

        Layer(int page) {
            this.page = page;
            PdfGeometry geometry = pdf.geometry(page);
            setManaged(false);
            resize(geometry.displayWidth(), geometry.displayHeight());
            setPrefSize(geometry.displayWidth(), geometry.displayHeight());
            Scale scale = new Scale(1, 1, 0, 0);
            scale.xProperty().bind(pdf.scaleOf(page));
            scale.yProperty().bind(pdf.scaleOf(page));
            getTransforms().add(scale);
            setPickOnBounds(true);
            getStyleClass().add("markup-layer");
            // The layer itself gets every mouse event (shapes are redrawn while clicking them)
            temp.setMouseTransparent(true);
            drawn.setMouseTransparent(true);
            getChildren().addAll(drawn, temp);
            hoverTip.setWrapText(true);
            hoverTip.setMaxWidth(380);
            hoverTip.setShowDelay(Duration.millis(200));
            // Clips what is drawn outside the page
            setClip(new Rectangle(geometry.displayWidth(), geometry.displayHeight()));

            setOnMousePressed(this::pressed);
            setOnMouseDragged(this::dragged);
            setOnMouseReleased(this::released);
            setOnMouseMoved(e -> updateHoverCursor(e.getX(), e.getY()));
            updateCursor();
        }

        void updateCursor() {
            switch (tool) {
                case HIGHLIGHT: case UNDERLINE: case STRIKEOUT: setCursor(Cursor.TEXT); break;
                case PEN: case BOX: case ARROW: case ERASER: setCursor(Cursor.CROSSHAIR); break;
                case NOTE: setCursor(Cursor.HAND); break;
                default: setCursor(Cursor.DEFAULT);
            }
        }

        private void updateHoverCursor(double x, double y) {
            // The comment of the annotation under the mouse, as a tooltip
            Markup over = hit(x, y);
            String id = over == null || over.comment.isBlank() ? null : over.id;
            if (!Objects.equals(id, hoverId)) {
                hoverId = id;
                if (id == null) Tooltip.uninstall(this, hoverTip);
                else {
                    hoverTip.setText(over.comment);
                    Tooltip.install(this, hoverTip);
                }
            }
            if (tool != Tool.SELECT) return;
            if (over != null) setCursor(Cursor.HAND);
            else if (text != PageText.EMPTY && text.indexAt(x, y, false) >= 0) setCursor(Cursor.TEXT);
            else setCursor(Cursor.DEFAULT);
        }

        private boolean loadText() {
            if (text != PageText.EMPTY) return !text.isEmpty();
            try {
                text = pdf.textOf(page).get(3, TimeUnit.SECONDS);
            } catch (Exception e) {
                text = PageText.EMPTY;
            }
            return !text.isEmpty();
        }

        // -------------------------------------------------------------- gestures

        private void pressed(MouseEvent event) {
            double x = event.getX(), y = event.getY();
            startX = x;
            startY = y;
            dragged = false;
            pressedMarkup = null;
            if (selectionBar != null) selectionBar.hide();

            if (event.getButton() == MouseButton.SECONDARY) {
                Markup markup = hit(x, y);
                if (markup != null) {
                    select(markup.id);
                    menuFor(markup, null).show(this, event.getScreenX(), event.getScreenY());
                }
                event.consume();
                return;
            }
            if (event.getButton() != MouseButton.PRIMARY) return;
            if (readOnly && tool != Tool.SELECT) return;

            switch (tool) {
                case SELECT: {
                    Markup markup = hit(x, y);
                    if (markup != null) {
                        pressedMarkup = markup;
                        clearTextSelection();
                        select(markup.id);
                        break;
                    }
                    select(null);
                    clearTextSelection();
                    if (loadText()) {
                        anchor = text.indexAt(x, y, false);
                        if (anchor >= 0) selectionLayer = this;
                    }
                    break;
                }
                case HIGHLIGHT: case UNDERLINE: case STRIKEOUT:
                    clearTextSelection();
                    anchor = loadText() ? text.indexAt(x, y, true) : -1;
                    if (anchor >= 0) selectionLayer = this;
                    break;
                case PEN:
                    stroke = new ArrayList<>();
                    stroke.add(new double[]{x, y});
                    Polyline line = new Polyline(x, y);
                    styleStroke(line, colors.get(Tool.PEN));
                    preview = line;
                    temp.getChildren().setAll(line);
                    break;
                case BOX: case ARROW:
                    temp.getChildren().clear();
                    break;
                case ERASER: {
                    Markup markup = hit(x, y);
                    if (markup != null) remove(markup);
                    break;
                }
                default:
            }
            event.consume();
        }

        private void dragged(MouseEvent event) {
            double x = clampX(event.getX()), y = clampY(event.getY());
            if (Math.abs(x - startX) + Math.abs(y - startY) > 2) dragged = true;
            switch (tool) {
                case SELECT: case HIGHLIGHT: case UNDERLINE: case STRIKEOUT: {
                    if (anchor < 0 || selectionLayer != this) break;
                    int current = text.indexAt(x, y, true);
                    if (current < 0) break;
                    selectionFrom = anchor;
                    selectionTo = current;
                    drawTextSelection(tool == Tool.SELECT ? SELECTION : colors.get(tool));
                    break;
                }
                case PEN: {
                    if (stroke == null) break;
                    double[] last = stroke.get(stroke.size() - 1);
                    if (Math.hypot(x - last[0], y - last[1]) < 1.2) break;
                    stroke.add(new double[]{x, y});
                    ((Polyline) preview).getPoints().addAll(x, y);
                    break;
                }
                case BOX: {
                    Rectangle box = boxShape(rectOf(startX, startY, x, y), colors.get(Tool.BOX));
                    temp.getChildren().setAll(box);
                    break;
                }
                case ARROW:
                    temp.getChildren().setAll(arrowShape(startX, startY, x, y, colors.get(Tool.ARROW)));
                    break;
                case ERASER: {
                    Markup markup = hit(x, y);
                    if (markup != null) remove(markup);
                    break;
                }
                default:
            }
            event.consume();
        }

        private void released(MouseEvent event) {
            if (event.getButton() != MouseButton.PRIMARY) return;
            double x = clampX(event.getX()), y = clampY(event.getY());
            if (Math.abs(x - startX) + Math.abs(y - startY) > 2) dragged = true;
            // The selection ends exactly where the button is released
            boolean textTool = tool == Tool.SELECT || tool == Tool.HIGHLIGHT || tool == Tool.UNDERLINE || tool == Tool.STRIKEOUT;
            if (textTool && dragged && anchor >= 0 && selectionLayer == this && pressedMarkup == null) {
                int current = text.indexAt(x, y, true);
                if (current >= 0) {
                    selectionFrom = anchor;
                    selectionTo = current;
                    drawTextSelection(tool == Tool.SELECT ? SELECTION : colors.get(tool));
                }
            }
            switch (tool) {
                case SELECT:
                    if (pressedMarkup != null) {
                        Markup markup = pressedMarkup;
                        if (event.getClickCount() >= 2 && !readOnly) editComment(markup.id);
                        else menuFor(markup, null).show(this, event.getScreenX(), event.getScreenY());
                    } else if (hasTextSelection() && selectionLayer == this && dragged) {
                        showSelectionBar(event.getScreenX(), event.getScreenY());
                    } else if (event.getClickCount() == 2 && loadText()) {
                        selectWord(x, y);
                        if (hasTextSelection()) showSelectionBar(event.getScreenX(), event.getScreenY());
                    } else {
                        clearTextSelection();
                    }
                    break;
                case HIGHLIGHT: case UNDERLINE: case STRIKEOUT: {
                    if (selectionLayer != this) break;
                    if (!dragged && loadText()) selectWord(x, y);
                    Markup.Type type = tool == Tool.HIGHLIGHT ? Markup.Type.HIGHLIGHT
                            : tool == Tool.UNDERLINE ? Markup.Type.UNDERLINE : Markup.Type.STRIKEOUT;
                    markSelection(type, colors.get(tool), null);
                    break;
                }
                case PEN:
                    if (stroke != null && stroke.size() > 1)
                        add(Markup.create(Markup.Type.INK, page, colors.get(Tool.PEN), null, List.of(stroke), "", ""));
                    temp.getChildren().clear();
                    stroke = null;
                    break;
                case BOX:
                    temp.getChildren().clear();
                    if (dragged && Math.abs(x - startX) > 3 && Math.abs(y - startY) > 3)
                        add(Markup.create(Markup.Type.BOX, page, colors.get(Tool.BOX), List.of(rectOf(startX, startY, x, y)), null, "", ""));
                    break;
                case ARROW:
                    temp.getChildren().clear();
                    if (dragged && Math.hypot(x - startX, y - startY) > 6)
                        add(Markup.create(Markup.Type.ARROW, page, colors.get(Tool.ARROW), null,
                                List.of(List.of(new double[]{startX, startY}, new double[]{x, y})), "", ""));
                    break;
                case NOTE: {
                    String comment = askComment("Nuova nota", "");
                    if (comment != null && !comment.isBlank()) {
                        double nx = Math.min(x, getWidth() - Markup.NOTE_SIZE), ny = Math.min(y, getHeight() - Markup.NOTE_SIZE);
                        Markup note = Markup.create(Markup.Type.NOTE, page, colors.get(Tool.NOTE),
                                List.of(new double[]{nx, ny, Markup.NOTE_SIZE, Markup.NOTE_SIZE}), null, "", comment);
                        add(note);
                        select(note.id);
                    }
                    break;
                }
                default:
            }
            anchor = -1;
            event.consume();
        }

        private void selectWord(double x, double y) {
            int index = text.indexAt(x, y, false);
            if (index < 0) return;
            int from = index, to = index;
            while (from > 0 && isWordChar(text.glyphs.get(from - 1)) && sameLine(from - 1, from)) from--;
            while (to < text.glyphs.size() - 1 && isWordChar(text.glyphs.get(to + 1)) && sameLine(to, to + 1)) to++;
            selectionLayer = this;
            selectionFrom = from;
            selectionTo = to;
            drawTextSelection(SELECTION);
        }

        private boolean isWordChar(PageText.Glyph glyph) {
            return !glyph.text.isBlank() && Character.isLetterOrDigit(glyph.text.codePointAt(0));
        }

        private boolean sameLine(int a, int b) {
            PageText.Glyph ga = text.glyphs.get(a), gb = text.glyphs.get(b);
            return Math.abs(ga.baseline - gb.baseline) < Math.max(ga.h, gb.h) * 0.5 && gb.x - (ga.x + ga.w) < ga.h * 0.18;
        }

        private void drawTextSelection(Color color) {
            temp.getChildren().clear();
            for (double[] r : text.lineRects(selectionFrom, selectionTo)) {
                Rectangle rect = new Rectangle(r[0], r[1], r[2], r[3]);
                rect.setFill(color.deriveColor(0, 1, 1, 0.32));
                temp.getChildren().add(rect);
            }
        }

        private double clampX(double x) {
            return Math.max(0, Math.min(getWidth(), x));
        }

        private double clampY(double y) {
            return Math.max(0, Math.min(getHeight(), y));
        }

        // -------------------------------------------------------------- hit test

        private Markup hit(double x, double y) {
            Markup best = null;
            for (Markup markup : markups) {
                if (markup.page != page) continue;
                if (hits(markup, x, y)) best = markup;   // the last drawn wins (it is on top)
            }
            return best;
        }

        private boolean hits(Markup markup, double x, double y) {
            double tolerance = 4;
            switch (markup.type) {
                case INK: case ARROW:
                    for (List<double[]> s : markup.strokes)
                        for (int i = 1; i < s.size(); i++)
                            if (segmentDistance(x, y, s.get(i - 1), s.get(i)) <= tolerance) return true;
                    return false;
                case BOX: {
                    double[] r = markup.rects.get(0);
                    boolean inside = x >= r[0] - tolerance && x <= r[0] + r[2] + tolerance && y >= r[1] - tolerance && y <= r[1] + r[3] + tolerance;
                    boolean nearBorder = Math.abs(x - r[0]) <= tolerance || Math.abs(x - r[0] - r[2]) <= tolerance
                            || Math.abs(y - r[1]) <= tolerance || Math.abs(y - r[1] - r[3]) <= tolerance;
                    return inside && nearBorder;
                }
                default:
                    for (double[] r : markup.rects)
                        if (x >= r[0] - 1 && x <= r[0] + r[2] + 1 && y >= r[1] - 1 && y <= r[1] + r[3] + 1) return true;
                    return false;
            }
        }

        private double segmentDistance(double x, double y, double[] a, double[] b) {
            double dx = b[0] - a[0], dy = b[1] - a[1];
            double length = dx * dx + dy * dy;
            double t = length == 0 ? 0 : Math.max(0, Math.min(1, ((x - a[0]) * dx + (y - a[1]) * dy) / length));
            return Math.hypot(x - (a[0] + t * dx), y - (a[1] + t * dy));
        }

        // -------------------------------------------------------------- drawing

        void redraw() {
            drawn.getChildren().clear();
            for (Markup markup : markups) {
                if (markup.page != page) continue;
                Node node = draw(markup);
                drawn.getChildren().add(node);
                if (markup.id.equals(selectedId)) {
                    double[] b = markup.bounds();
                    Rectangle outline = new Rectangle(b[0] - 3, b[1] - 3, b[2] + 6, b[3] + 6);
                    outline.setFill(Color.TRANSPARENT);
                    outline.setStroke(SELECTION);
                    outline.setStrokeWidth(1);
                    outline.getStrokeDashArray().addAll(4.0, 3.0);
                    outline.setMouseTransparent(true);
                    drawn.getChildren().add(outline);
                }
            }
        }

        private Node draw(Markup markup) {
            Group group = new Group();
            switch (markup.type) {
                case HIGHLIGHT:
                    for (double[] r : markup.rects) {
                        Rectangle rect = new Rectangle(r[0], r[1], r[2], r[3]);
                        rect.setFill(markup.color.deriveColor(0, 1, 1, 0.42));
                        group.getChildren().add(rect);
                    }
                    break;
                case UNDERLINE:
                    for (double[] r : markup.rects) {
                        Rectangle line = new Rectangle(r[0], r[1] + r[3] - Math.max(1.2, r[3] * 0.1), r[2], Math.max(1.2, r[3] * 0.08));
                        line.setFill(markup.color);
                        group.getChildren().add(line);
                    }
                    break;
                case STRIKEOUT:
                    for (double[] r : markup.rects) {
                        Rectangle line = new Rectangle(r[0], r[1] + r[3] * 0.52, r[2], Math.max(1.2, r[3] * 0.08));
                        line.setFill(markup.color);
                        group.getChildren().add(line);
                    }
                    break;
                case INK:
                    for (List<double[]> s : markup.strokes) {
                        Polyline line = new Polyline();
                        s.forEach(p -> line.getPoints().addAll(p[0], p[1]));
                        styleStroke(line, markup.color);
                        group.getChildren().add(line);
                    }
                    break;
                case BOX:
                    group.getChildren().add(boxShape(markup.rects.get(0), markup.color));
                    break;
                case ARROW: {
                    List<double[]> s = markup.strokes.get(0);
                    group.getChildren().add(arrowShape(s.get(0)[0], s.get(0)[1], s.get(1)[0], s.get(1)[1], markup.color));
                    break;
                }
                case NOTE: {
                    double[] r = markup.rects.get(0);
                    Rectangle icon = new Rectangle(r[0], r[1], Markup.NOTE_SIZE, Markup.NOTE_SIZE);
                    icon.setArcWidth(6);
                    icon.setArcHeight(6);
                    icon.setFill(markup.color);
                    icon.setStroke(markup.color.darker());
                    icon.setStrokeWidth(1);
                    icon.setEffect(new javafx.scene.effect.DropShadow(3, 0, 1, Color.rgb(0, 0, 0, 0.35)));
                    group.getChildren().add(icon);
                    for (int i = 0; i < 3; i++) {
                        Line line = new Line(r[0] + 5, r[1] + 6 + i * 4, r[0] + Markup.NOTE_SIZE - 5 - (i == 2 ? 4 : 0), r[1] + 6 + i * 4);
                        line.setStroke(markup.color.getBrightness() > 0.5 ? Color.rgb(0, 0, 0, 0.6) : Color.WHITE);
                        line.setStrokeWidth(1.3);
                        group.getChildren().add(line);
                    }
                    break;
                }
                default:
            }
            return group;
        }

        private void styleStroke(Shape shape, Color color) {
            shape.setStroke(color);
            shape.setStrokeWidth(2);
            shape.setStrokeLineCap(StrokeLineCap.ROUND);
            shape.setStrokeLineJoin(StrokeLineJoin.ROUND);
            shape.setFill(null);
        }

        private Rectangle boxShape(double[] r, Color color) {
            Rectangle box = new Rectangle(r[0], r[1], r[2], r[3]);
            box.setFill(Color.TRANSPARENT);
            box.setStroke(color);
            box.setStrokeWidth(2);
            return box;
        }

        private Group arrowShape(double x1, double y1, double x2, double y2, Color color) {
            Line line = new Line(x1, y1, x2, y2);
            styleStroke(line, color);
            double angle = Math.atan2(y2 - y1, x2 - x1);
            double size = 9;
            Polyline head = new Polyline(
                    x2 - size * Math.cos(angle - Math.PI / 7), y2 - size * Math.sin(angle - Math.PI / 7),
                    x2, y2,
                    x2 - size * Math.cos(angle + Math.PI / 7), y2 - size * Math.sin(angle + Math.PI / 7));
            styleStroke(head, color);
            return new Group(line, head);
        }

        private double[] rectOf(double x1, double y1, double x2, double y2) {
            return new double[]{Math.min(x1, x2), Math.min(y1, y2), Math.abs(x2 - x1), Math.abs(y2 - y1)};
        }
    }

}
