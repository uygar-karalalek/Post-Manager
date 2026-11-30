package org.uygar.postit.controllers.post.postit.editor_manager.managers;

import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import org.uygar.postit.controllers.application.utils.Dialogs;
import org.uygar.postit.controllers.post.document.DocumentEditor;
import org.uygar.postit.controllers.post.document.DocumentHtml;
import org.uygar.postit.controllers.post.postit.PostItController;
import org.uygar.postit.controllers.post.postit.editor_manager.PostItEditorManager;
import org.uygar.postit.post.PostIt;
import org.uygar.postit.post.attachments.ContentStore;
import org.uygar.postit.post.attachments.WebLink;
import org.uygar.postit.post.viewers.links.LinkIcons;

import java.util.List;
import java.util.Optional;

/**
 * The document (rich text written like in a word processor) and the web links of
 * the post-it being edited.
 *
 * For a post-it that already exists the document is saved as soon as the user saves
 * it in the document window (as in any word processor). For a new post-it, which is
 * not in the database yet, it is kept here and stored together with the post-it.
 * Links are stored when the post-it is saved.
 */
public class EditorContentManager extends EditorManager {

    private final ObservableList<WebLink> links = FXCollections.observableArrayList();
    private String pendingDocument;

    public EditorContentManager(PostItEditorManager manager) {
        super(manager);
    }

    private PostItController controller() {
        return getManager().getPostItController();
    }

    @Override
    public void initialize() {
        if (controller().modifying)
            links.setAll(ContentStore.listLinks(controller().miner, creationDate()));
        links.addListener((ListChangeListener<WebLink>) change -> refreshLinks());
        refreshLinks();
        refreshDocumentButton();
    }

    /** Identifies the document of this post-it, so that only one editor at a time opens it. */
    public String documentKey() {
        return controller().modifying ? creationDate() : "new@" + System.identityHashCode(controller());
    }

    private String creationDate() {
        return controller().loadedPostIt.getDataCreazione().toString();
    }

    private boolean hasDocument() {
        return controller().modifying ? controller().loadedPostIt.hasDocument() : pendingDocument != null;
    }

    private void refreshDocumentButton() {
        controller().editDocumentBtn.setText(hasDocument() ? "✎ Apri documento" : "✎ Documento");
    }

    // ------------------------------------------------------------------ links

    private void refreshLinks() {
        controller().linksPane.getChildren().removeIf(node -> node != controller().addLinkBtn);
        int index = 0;
        for (WebLink link : links)
            controller().linksPane.getChildren().add(index++, LinkIcons.chip(link, () -> links.remove(link)));
        controller().addLinkBtn.setText(links.isEmpty() ? "+ Link" : "+");
    }

    public void addLink() {
        TextField url = new TextField();
        url.setPromptText("https://...");
        TextField title = new TextField();
        title.setPromptText("Nome (facoltativo)");
        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(10);
        grid.addRow(0, new Label("Indirizzo"), url);
        grid.addRow(1, new Label("Nome"), title);
        GridPane.setHgrow(url, Priority.ALWAYS);
        grid.setPadding(new Insets(10, 0, 0, 0));

        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(controller().getStage());
        dialog.setTitle("Salva un link");
        dialog.setHeaderText("Il link comparirà come icona sul post-it: cliccala per aprirlo.");
        dialog.getDialogPane().setContent(grid);
        dialog.getDialogPane().getButtonTypes().setAll(new ButtonType("Salva il link", ButtonBar.ButtonData.OK_DONE), ButtonType.CANCEL);
        Dialogs.style(dialog.getDialogPane());
        // A link copied just before is the most likely one
        String clipboard = javafx.scene.input.Clipboard.getSystemClipboard().getString();
        if (clipboard != null && clipboard.strip().matches("(?i)^(https?://|www\\.)\\S+$")) url.setText(clipboard.strip());
        Platform.runLater(url::requestFocus);

        Optional<ButtonType> result = dialog.showAndWait();
        if (result.isEmpty() || result.get().getButtonData() != ButtonBar.ButtonData.OK_DONE) return;
        if (!WebLink.isValid(url.getText())) {
            Dialogs.error(controller().getStage(), "Link non valido", "Scrivi un indirizzo come https://www.esempio.it");
            return;
        }
        WebLink link = new WebLink(-1, WebLink.normalize(url.getText()), title.getText().isBlank() ? null : title.getText().strip());
        if (!links.contains(link)) links.add(link);
    }

    // ------------------------------------------------------------------ document

    private boolean closeGuardInstalled;

    /**
     * Before the post-it editor closes without saving ("Annulla", Esc, the X of the window):
     * an open document is saved first; a new post-it, whose document only exists until the
     * post-it is saved, asks before throwing the document away. True = it may close.
     */
    public boolean confirmDiscard() {
        DocumentEditor.saveIfOpen(documentKey());
        if (controller().modifying || pendingDocument == null
                || DocumentHtml.isEmpty(DocumentHtml.bodyOf(pendingDocument))) return true;
        return Dialogs.confirm(controller().getStage(), "Post-it non salvato", "Scartare il post-it e il suo documento?",
                "Questo post-it non è ancora stato salvato: se lo scarti, anche il documento che hai scritto andrà perso.\n"
                        + "Per tenerlo, torna al post-it e premi \"Salva\".", "Scarta tutto", "Torna al post-it");
    }

    public void openDocumentEditor() {
        if (!closeGuardInstalled && controller().getStage() != null) {
            closeGuardInstalled = true;
            controller().getStage().addEventFilter(javafx.stage.WindowEvent.WINDOW_CLOSE_REQUEST, event -> {
                if (!confirmDiscard()) event.consume();
            });
        }
        String title = controller().titoloField.getText();
        DocumentEditor.Storage storage = controller().modifying ? new DocumentEditor.Storage() {
            @Override
            public String load() {
                return ContentStore.loadDocument(controller().miner, creationDate());
            }

            @Override
            public boolean save(String html) {
                boolean saved = ContentStore.saveDocument(controller().miner, creationDate(), html);
                if (saved) {
                    controller().loadedPostIt.setHasDocument(true);
                    refreshDocumentButton();
                }
                return saved;
            }
        } : new DocumentEditor.Storage() {
            @Override
            public String load() {
                return pendingDocument;
            }

            @Override
            public boolean save(String html) {
                pendingDocument = html;
                refreshDocumentButton();
                return true;
            }
        };
        DocumentEditor.open(documentKey(), controller().getStage(), title, getManager().rectangleColor.get(), title,
                controller().compitoField.getText(), storage, this::onLinksWrittenInDocument);
    }

    // The links written in the document also become icons of the post-it
    private void onLinksWrittenInDocument(List<WebLink> documentLinks) {
        for (WebLink link : documentLinks)
            if (!links.contains(link)) links.add(link);
        if (controller().modifying) {
            List<WebLink> stored = ContentStore.mergeLinks(controller().miner, creationDate(), documentLinks);
            controller().loadedPostIt.getLinks().setAll(stored);
        }
    }

    /** The document shown by the preview: the saved one, or the one not stored yet. */
    public String currentDocument() {
        return controller().modifying ? ContentStore.loadDocument(controller().miner, creationDate()) : pendingDocument;
    }

    public List<WebLink> currentLinks() {
        return links;
    }

    /** Stores links and the document of a new post-it, and updates the post-it on the board. */
    public void commit(PostIt shownOnBoard, String postItCreationDate) {
        if (pendingDocument != null) {
            ContentStore.saveDocument(controller().miner, postItCreationDate, pendingDocument);
            pendingDocument = null;
        }
        List<WebLink> stored = ContentStore.saveLinks(controller().miner, postItCreationDate, links);
        shownOnBoard.getLinks().setAll(stored);
        shownOnBoard.setHasDocument(!ContentStore.loadDocument(controller().miner, postItCreationDate).isBlank());
    }

}
