package org.uygar.postit.post.viewers.post_it;

import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.FlowPane;
import org.uygar.postit.Main;
import org.uygar.postit.controllers.post.PostController;
import org.uygar.postit.controllers.post.document.DocumentViewer;
import org.uygar.postit.post.attachments.AttachmentStore;
import org.uygar.postit.post.attachments.ContentStore;
import org.uygar.postit.controllers.post.document.DocumentEditor;
import org.uygar.postit.data.database.DataMiner;
import org.uygar.postit.data.structures.PostItContainerOrganizer;
import org.uygar.postit.post.Post;
import org.uygar.postit.post.PostIt;
import org.uygar.postit.post.viewers.post_it.post_it_viewer.PostItViewer;

import org.uygar.postit.post.search.DocumentSearch;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * The post-its of a post, as cards or as a compact list. What is shown is the combination
 * of the quick search, the state chips (to do, expired, done) and the saved filter.
 */
public class PostItGridViewer extends FlowPane {

    public enum StateFilter {
        ALL("Tutti"), TODO("Da fare"), EXPIRED("Scaduti"), DONE("Fatti");

        public final String label;

        StateFilter(String label) {
            this.label = label;
        }

        public boolean test(PostIt postIt) {
            switch (this) {
                case TODO: return postIt.isUndone();
                case EXPIRED: return postIt.isExpiredAndTodo();
                case DONE: return postIt.isFatto();
                default: return true;
            }
        }
    }

    public static final int PADDING = 20;
    public static final int H_GAP = 14;
    public static final int V_GAP = 14;
    private final PostItContainerOrganizer postItOrganizer;
    private final Map<PostIt, PostItViewer> viewers = new IdentityHashMap<>();
    private final Label placeholder = new Label();

    private Predicate<PostIt> savedFilter = postIt -> true;
    private String search = "";
    private final int postId;
    private StateFilter stateFilter = StateFilter.ALL;
    private boolean rowMode;
    private PostItViewer selectedViewer;
    private static final javafx.css.PseudoClass SELECTED = javafx.css.PseudoClass.getPseudoClass("selected");
    /** Width of the visible part of the board: rows fill it (set by the scroll pane around). */
    private final javafx.beans.property.DoubleProperty rowWidth = new javafx.beans.property.SimpleDoubleProperty(600);

    public PostItGridViewer(Post post, DataMiner miner) {
        this.postItOrganizer = new PostItContainerOrganizer(post, miner);
        this.postId = post.getId();
        this.setHgap(H_GAP);
        this.setVgap(V_GAP);
        this.setPadding(new Insets(PADDING));
        this.setId("post_it_grid");
        placeholder.getStyleClass().add("board-placeholder");
        placeholder.setWrapText(true);
        setFocusTraversable(true);
        addEventHandler(javafx.scene.input.KeyEvent.KEY_PRESSED, this::onKey);
        // Clicking the empty board gives it the keyboard
        addEventHandler(MouseEvent.MOUSE_PRESSED, event -> requestFocus());
        init();
    }

    public void init() {
        sortAllPostIts();
    }

    // ------------------------------------------------------------------ what is shown

    public void sortVisiblePostIts() {
        refreshView();
    }

    public void sortAllPostIts() {
        refreshView();
    }

    /** Rebuilds the board: sorted by the order chosen for the post, then filtered. */
    public void refreshView() {
        List<PostIt> postIts = new ArrayList<>(postItOrganizer.getList());
        postItOrganizer.getSortType().sort(postIts);
        List<String> words = DocumentSearch.words(search);
        // the whole text of the documents too, not only titles and excerpts (read only, kept until they change)
        Map<Integer, String> documents = words.isEmpty() ? Map.of()
                : DocumentSearch.foldedTextsOfPost(postItOrganizer.getDataMiner(), postId);
        List<Node> shown = new ArrayList<>();
        for (PostIt postIt : postIts) {
            if (!savedFilter.test(postIt) || !stateFilter.test(postIt)) continue;
            if (!words.isEmpty() && !matches(postIt, words, documents.get(postIt.getId()))) continue;
            shown.add(viewerOf(postIt));
        }
        if (shown.isEmpty()) {
            placeholder.setText(postIts.isEmpty()
                    ? "Nessun documento.\nPremi \"+ Nuovo documento\" (Ctrl+Alt+N) per scriverne uno."
                    : "Nessun post-it corrisponde alla ricerca o ai filtri.");
            shown.add(placeholder);
        }
        getChildren().setAll(shown);
        if (selectedViewer != null && !shown.contains(selectedViewer)) select(null);
        else if (selectedViewer != null) selectedViewer.pseudoClassStateChanged(SELECTED, true);
    }

    /** Every word somewhere in the title, the text, the links or the document. */
    private static boolean matches(PostIt postIt, List<String> words, String document) {
        StringBuilder all = new StringBuilder(DocumentSearch.fold(postIt.getTitolo())).append('\n')
                .append(DocumentSearch.fold(postIt.getTesto()));
        postIt.getLinks().forEach(link -> all.append('\n').append(DocumentSearch.fold(link.getUrl())));
        if (document != null) all.append('\n').append(document);
        return DocumentSearch.containsAll(all.toString(), words);
    }

    private PostItViewer viewerOf(PostIt postIt) {
        PostItViewer viewer = viewers.get(postIt);
        if (viewer == null) {
            viewer = new PostItViewer(postIt, rowMode);
            addListenerToPostItViewer(viewer);
            viewers.put(postIt, viewer);
        }
        applyMode(viewer);
        return viewer;
    }

    private void applyMode(PostItViewer viewer) {
        viewer.setRowMode(rowMode);
        if (rowMode) {
            if (!viewer.prefWidthProperty().isBound())
                viewer.prefWidthProperty().bind(rowWidth);
        } else if (viewer.prefWidthProperty().isBound()) {
            viewer.prefWidthProperty().unbind();
            viewer.setPrefWidth(USE_COMPUTED_SIZE);
        }
    }

    /** The board is shown in a viewport this wide. */
    public void setAvailableWidth(double width) {
        rowWidth.set(Math.max(200, width - PADDING * 2 - 2));
    }

    /** The quick search above the board: title, text and links. */
    public void setSearch(String text) {
        this.search = text == null ? "" : text;
        refreshView();
    }

    public void setStateFilter(StateFilter filter) {
        this.stateFilter = filter == null ? StateFilter.ALL : filter;
        refreshView();
    }

    public StateFilter getStateFilter() {
        return stateFilter;
    }

    public boolean isRowMode() {
        return rowMode;
    }

    public void setRowMode(boolean rowMode) {
        this.rowMode = rowMode;
        setVgap(rowMode ? 6 : V_GAP);
        refreshView();
    }

    /** The filter saved in the settings of the post. */
    public void filter(Predicate<PostIt> postItPredicate) {
        this.savedFilter = postItPredicate == null ? postIt -> true : postItPredicate;
        refreshView();
    }

    public boolean hasSavedFilter() {
        return savedFilter != null;
    }

    // ------------------------------------------------------------------ interaction

    public void addListenerToPostItViewer(PostItViewer postItViewer) {
        postItViewer.getDocumentButton().setOnAction(event -> openDocumentEditor(postItViewer.getPostIt()));
        postItViewer.getDoneButton().setOnAction(event -> toggleDone(postItViewer));
        postItViewer.addEventHandler(MouseEvent.MOUSE_CLICKED, mouseEvent -> {
            select(postItViewer);
            requestFocus();
            // A click opens the document directly: several can be open side by side
            if (mouseEvent.getButton() == MouseButton.PRIMARY)
                openDocumentEditor(postItViewer.getPostIt());
        });
        postItViewer.setOnContextMenuRequested(event -> {
            select(postItViewer);
            requestFocus();
            PostItActions.menu(this, postItViewer).show(postItViewer, event.getScreenX(), event.getScreenY());
            event.consume();
        });
    }

    public void toggleDone(PostItViewer postItViewer) {
        postItViewer.changePostItAspectBasedOnStateAndSaveToDatabase(postItOrganizer.getDataMiner());
        Main.notifyDataChanged();
        // A post-it that no longer matches the chip (e.g. done while showing "Da fare") leaves the board
        if (stateFilter != StateFilter.ALL) refreshView();
    }

    // ------------------------------------------------------------------ keyboard

    public void select(PostItViewer viewer) {
        if (selectedViewer != null) selectedViewer.pseudoClassStateChanged(SELECTED, false);
        selectedViewer = viewer;
        if (viewer != null) viewer.pseudoClassStateChanged(SELECTED, true);
    }

    public Optional<PostItViewer> getSelected() {
        return Optional.ofNullable(selectedViewer);
    }

    private List<PostItViewer> shownViewers() {
        List<PostItViewer> shown = new ArrayList<>();
        for (Node node : getChildren()) if (node instanceof PostItViewer) shown.add((PostItViewer) node);
        return shown;
    }

    /** Selects the first post-it and takes the keyboard (e.g. ↓ from the search field). */
    public void focusFirst() {
        List<PostItViewer> shown = shownViewers();
        if (shown.isEmpty()) return;
        if (selectedViewer == null || !shown.contains(selectedViewer)) select(shown.get(0));
        requestFocus();
    }

    private int columns() {
        if (rowMode) return 1;
        double usable = getWidth() - PADDING * 2 + H_GAP;
        return Math.max(1, (int) (usable / (PostItViewer.CARD_WIDTH + H_GAP)));
    }

    private void onKey(javafx.scene.input.KeyEvent event) {
        List<PostItViewer> shown = shownViewers();
        if (shown.isEmpty()) return;
        int index = selectedViewer == null ? -1 : shown.indexOf(selectedViewer);
        int move = 0;
        switch (event.getCode()) {
            case RIGHT: move = 1; break;
            case LEFT: move = -1; break;
            case DOWN: move = columns(); break;
            case UP: move = -columns(); break;
            case HOME: select(shown.get(0)); event.consume(); return;
            case END: select(shown.get(shown.size() - 1)); event.consume(); return;
            case ESCAPE: select(null); event.consume(); return;
            default:
        }
        if (move != 0 && !event.isAltDown()) {
            int next = index < 0 ? 0 : Math.max(0, Math.min(shown.size() - 1, index + move));
            select(shown.get(next));
            ensureVisible(shown.get(next));
            event.consume();
            return;
        }
        if (selectedViewer == null) return;
        PostItViewer viewer = selectedViewer;
        PostIt postIt = viewer.getPostIt();
        // Ctrl+D (the document editor) and Ctrl+Shift+D (the preview) come from the menu of the window
        if (event.isShortcutDown() || event.isAltDown()) return;
        switch (event.getCode()) {
            case F2: PostController.openPostItController(viewer, this); break;
            case ENTER: openDocumentEditor(postIt); break;
            case SPACE: toggleDone(viewer); break;
            case DELETE: case BACK_SPACE: delete(postIt); break;
            case CONTEXT_MENU: {
                javafx.geometry.Bounds bounds = viewer.localToScreen(viewer.getBoundsInLocal());
                PostItActions.menu(this, viewer).show(viewer, bounds.getMinX() + 20, bounds.getMinY() + 20);
                break;
            }
            default:
                if (event.getText() == null) return;
                switch (event.getText().toLowerCase(java.util.Locale.ROOT)) {
                    case "t": postpone(postIt, PostItActions.tomorrowMorning()); break;
                    case "d": openAsDocument(postIt); break;
                    default: return;
                }
        }
        event.consume();
    }

    private void ensureVisible(Node node) {
        if (!(getParent() != null && getParent().getParent() instanceof javafx.scene.control.ScrollPane)) return;
        javafx.scene.control.ScrollPane scroll = (javafx.scene.control.ScrollPane) getParent().getParent();
        double contentHeight = getHeight();
        double viewport = scroll.getViewportBounds().getHeight();
        if (contentHeight <= viewport) return;
        double visibleTop = scroll.getVvalue() * (contentHeight - viewport);
        double top = node.getBoundsInParent().getMinY() - 10;
        double bottom = node.getBoundsInParent().getMaxY() + 10;
        if (top < visibleTop) scroll.setVvalue(top / (contentHeight - viewport));
        else if (bottom > visibleTop + viewport) scroll.setVvalue((bottom - viewport) / (contentHeight - viewport));
    }

    // ------------------------------------------------------------------ quick changes (menu and keys)

    /** Saves the changed fields of a post-it (deadline, priority, color...). */
    public void save(PostIt postIt) {
        org.uygar.postit.data.query_utils.QueryUtils.tryModifyPostItOnDB(postItOrganizer.getDataMiner(), postIt);
        refreshView();
        Main.notifyDataChanged();
    }

    public void postpone(PostIt postIt, java.time.LocalDateTime due) {
        postIt.setDataScadenza(due);
        save(postIt);
    }

    /** Creates a post-it from the quick add bar. */
    public PostIt create(String title, String text, java.time.LocalDateTime due, int priority,
                         org.uygar.postit.post.properties.Colore colore) {
        PostIt postIt = PostIt.empty();
        postIt.setTitolo(title);
        postIt.setTesto(text);
        postIt.setPostFatherId(postItOrganizer.getFatherPost().getId());
        postIt.setDataCreazione(java.time.LocalDateTime.now());
        postIt.setDataScadenza(due);
        postIt.setPriority(priority);
        postIt.setColore(colore == null ? org.uygar.postit.post.properties.Colore.GIALLO : colore);
        postIt.setReminder(Main.defaultReminderMinutes());
        if (!org.uygar.postit.data.query_utils.QueryUtils.tryCreateNewPostItOnDB(postItOrganizer.getDataMiner(), postIt))
            return null;
        add(postIt);
        Main.notifyDataChanged();
        select(viewers.get(postIt));
        if (viewers.get(postIt) != null) viewers.get(postIt).flash();
        return postIt;
    }

    public void duplicate(PostIt original) {
        PostIt copy = create(original.getTitolo() + " (copia)", original.getTesto(), original.getDataScadenza(),
                original.getPriority(), original.getColore());
        if (copy == null) return;
        copy.setReminder(original.getReminder());
        save(copy);
        String from = original.getDataCreazione().toString();
        String to = copy.getDataCreazione().toString();
        String document = ContentStore.loadDocument(postItOrganizer.getDataMiner(), from);
        if (document != null && !document.isBlank()) {
            ContentStore.saveDocument(postItOrganizer.getDataMiner(), to, document);
            copy.setHasDocument(true);
        }
        if (!original.getLinks().isEmpty())
            copy.getLinks().setAll(ContentStore.saveLinks(postItOrganizer.getDataMiner(), to, new ArrayList<>(original.getLinks())));
    }

    public void delete(PostIt postIt) {
        String title = postIt.getTitolo() == null || postIt.getTitolo().isBlank() ? "questo post-it" : "\"" + postIt.getTitolo() + "\"";
        if (!org.uygar.postit.controllers.application.utils.Dialogs.confirmDanger(getScene().getWindow(),
                "Eliminare " + title + "?", "L'operazione non si può annullare.", "Elimina")) return;
        int index = shownViewers().indexOf(viewers.get(postIt));
        org.uygar.postit.data.query_utils.QueryUtils.tryRemovePostItFromDB(postItOrganizer.getDataMiner(), postIt);
        remove(postIt);
        Main.notifyDataChanged();
        // Keeps the keyboard where it was
        List<PostItViewer> shown = shownViewers();
        if (!shown.isEmpty()) select(shown.get(Math.max(0, Math.min(index, shown.size() - 1))));
    }

    /** Moves the post-it to another post. */
    public void moveTo(PostIt postIt, Post target) {
        if (!postItOrganizer.getDataMiner().tryExecuteUpdate("UPDATE postit SET postId = ? WHERE creationDate = ?",
                target.getId(), postIt.getDataCreazione().toString())) return;
        postIt.setPostFatherId(target.getId());
        remove(postIt);
        org.uygar.postit.controllers.application.app_controller.AppController.current()
                .ifPresent(app -> app.onPostItMovedIn(target.getId(), postIt));
        Main.notifyDataChanged();
    }

    /** Reads the post-its again from the database (after changes made from the agenda). */
    public void reload() {
        postItOrganizer.reload();
        viewers.clear();
        selectedViewer = null;
        refreshView();
    }

    public Optional<PostIt> selectedPostIt() {
        return Optional.ofNullable(selectedViewer).map(PostItViewer::getPostIt);
    }

    public void openAsDocument(PostIt postIt) {
        openAsDocument(postIt, null);
    }

    /** Opens the post-it as a document, showing first that attachment (e.g. a PDF to annotate). */
    public void openAsDocument(PostIt postIt, org.uygar.postit.post.attachments.Attachment show) {
        String creationDate = postIt.getDataCreazione().toString();
        DocumentViewer.show(creationDate, getScene().getWindow(), postIt, postItOrganizer.getFatherPost().getName(),
                AttachmentStore.list(postItOrganizer.getDataMiner(), creationDate), show,
                ContentStore.loadDocument(postItOrganizer.getDataMiner(), creationDate), postIt.getLinks(),
                () -> openDocumentEditor(postIt));
    }

    /** Chooses a PDF, attaches it to the post-it and opens it with the annotation tools. */
    public void attachAndAnnotatePdf(PostIt postIt) {
        javafx.stage.FileChooser chooser = new javafx.stage.FileChooser();
        chooser.setTitle("Scegli il PDF da annotare");
        chooser.getExtensionFilters().add(new javafx.stage.FileChooser.ExtensionFilter("PDF", "*.pdf", "*.PDF"));
        java.io.File file = chooser.showOpenDialog(getScene().getWindow());
        if (file == null) return;
        AttachmentStore.add(postItOrganizer.getDataMiner(), postIt.getDataCreazione().toString(), file.toPath())
                .ifPresentOrElse(attachment -> {
                    postIt.setAttachmentCount(postIt.getAttachmentCount() + 1);
                    openAsDocument(postIt, attachment);
                }, () -> org.uygar.postit.controllers.application.utils.Dialogs.error(getScene().getWindow(),
                        "PDF non allegato", "Non è stato possibile allegare " + file.getName() + "."));
    }

    static final String NEW_DOCUMENT_TITLE = "Nuovo documento";
    /** Documents have no deadline: a date so far away it is never shown nor reached. */
    public static final java.time.LocalDateTime NO_DEADLINE = java.time.LocalDateTime.of(2999, 12, 31, 23, 59);

    /** A new, empty document: created on the board and opened right away. */
    public void newDocument() {
        PostIt postIt = PostIt.empty();
        postIt.setTitolo(NEW_DOCUMENT_TITLE);
        postIt.setTesto("");
        postIt.setPostFatherId(postItOrganizer.getFatherPost().getId());
        postIt.setDataCreazione(java.time.LocalDateTime.now());
        postIt.setDataScadenza(NO_DEADLINE);
        postIt.setPriority(0);
        postIt.setColore(org.uygar.postit.post.properties.Colore.GIALLO);
        postIt.setReminder(-1);
        if (!org.uygar.postit.data.query_utils.QueryUtils.tryCreateNewPostItOnDB(postItOrganizer.getDataMiner(), postIt)) {
            org.uygar.postit.controllers.application.utils.Dialogs.error(getScene().getWindow(),
                    "Documento non creato", "Non è stato possibile creare il documento.");
            return;
        }
        add(postIt);
        Main.notifyDataChanged();
        select(viewers.get(postIt));
        openDocumentEditor(postIt);
    }

    /**
     * After a save, the card follows the document: its title becomes the first line of the
     * document and its text a short excerpt. Only when nothing is lost by it: a title or text
     * written separately (not found in the document) is kept.
     */
    private void followDocument(PostIt postIt, String html) {
        // A line break after every paragraph, heading, list item...: wholeText() keeps them
        String lined = html.replaceAll("(?i)</(p|h[1-6]|li|div|tr|pre|blockquote|ul|ol|table)>|<br\\s*/?>", "$0\n");
        String plain = org.jsoup.Jsoup.parse(lined).body().wholeText().replace('\u00a0', ' ');
        java.util.List<String> lines = new java.util.ArrayList<>();
        for (String line : plain.split("\\R")) if (!line.isBlank()) lines.add(line.strip().replaceAll("\\s+", " "));
        if (lines.isEmpty()) return;
        String flat = String.join(" ", lines).toLowerCase(java.util.Locale.ROOT);
        boolean changed = false;

        String oldTitle = postIt.getTitolo() == null ? "" : postIt.getTitolo().strip();
        String newTitle = lines.get(0).length() > 100 ? lines.get(0).substring(0, 99) + "…" : lines.get(0);
        if (!newTitle.equals(oldTitle) && (oldTitle.isEmpty() || oldTitle.equals(NEW_DOCUMENT_TITLE)
                || flat.contains(oldTitle.replaceAll("\\s+", " ").toLowerCase(java.util.Locale.ROOT)))) {
            postIt.setTitolo(newTitle);
            changed = true;
        }

        String oldText = postIt.getTesto() == null ? "" : postIt.getTesto().strip();
        String rest = String.join(" ", lines.subList(1, lines.size()));
        String excerpt = rest.length() > 300 ? rest.substring(0, 299) + "…" : rest;
        String oldFlat = oldText.replace("…", "").replaceAll("\\s+", " ").toLowerCase(java.util.Locale.ROOT);
        if (!excerpt.equals(oldText) && (oldText.isEmpty() || flat.contains(oldFlat))) {
            postIt.setTesto(excerpt);
            changed = true;
        }
        if (changed) save(postIt);
    }

    /** Writes the post-it as a document, directly from the board. */
    public void openDocumentEditor(PostIt postIt) {
        String creationDate = postIt.getDataCreazione().toString();
        DocumentEditor.open(creationDate, getScene().getWindow(), postIt.getTitolo(), postIt.getColore(), postIt.getTitolo(), postIt.getTesto(),
                new DocumentEditor.Storage() {
                    @Override
                    public String load() {
                        return ContentStore.loadDocument(postItOrganizer.getDataMiner(), creationDate);
                    }

                    @Override
                    public boolean save(String html) {
                        boolean saved = ContentStore.saveDocument(postItOrganizer.getDataMiner(), creationDate, html);
                        if (saved) {
                            postIt.setHasDocument(true);
                            followDocument(postIt, html);
                        }
                        return saved;
                    }
                },
                documentLinks -> postIt.getLinks().setAll(
                        ContentStore.mergeLinks(postItOrganizer.getDataMiner(), creationDate, documentLinks)));
    }

    /** The post-it was completed elsewhere (e.g. from a notification): show it as done. */
    public void markDone(int postItId) {
        postItOrganizer.getList().stream()
                .filter(postIt -> postIt.getId() == postItId && !postIt.isFatto())
                .findFirst()
                .ifPresent(postIt -> {
                    postIt.setFatto(true);
                    if (stateFilter != StateFilter.ALL) refreshView();
                });
    }

    /** Shows the post-it (clearing search and chips if they hide it) and highlights it. */
    public Optional<PostItViewer> reveal(int postItId) {
        Optional<PostIt> postIt = postItOrganizer.getList().stream().filter(p -> p.getId() == postItId).findFirst();
        if (postIt.isEmpty()) return Optional.empty();
        if (!getChildren().contains(viewers.get(postIt.get()))) {
            search = "";
            stateFilter = StateFilter.ALL;
            savedFilter = p -> true;
            refreshView();
        }
        PostItViewer viewer = viewers.get(postIt.get());
        if (viewer != null) viewer.flash();
        return Optional.ofNullable(viewer);
    }

    public void add(PostIt postIt) {
        this.postItOrganizer.add(postIt);
        refreshView();
    }

    public void remove(PostIt postIt) {
        this.postItOrganizer.remove(postIt);
        viewers.remove(postIt);
        refreshView();
    }

    public PostItContainerOrganizer getPostItOrganizer() {
        return postItOrganizer;
    }

}
