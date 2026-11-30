package org.uygar.postit.controllers.post.postit.editor_manager.managers;

import javafx.collections.FXCollections;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.css.PseudoClass;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.input.DragEvent;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.HBox;
import javafx.stage.FileChooser;
import org.uygar.postit.controllers.post.document.DocumentViewer;
import org.uygar.postit.controllers.post.postit.PostItController;
import org.uygar.postit.controllers.post.postit.PostItUtils;
import org.uygar.postit.controllers.post.postit.editor_manager.PostItEditorManager;
import org.uygar.postit.post.PostIt;
import org.uygar.postit.post.attachments.Attachment;
import org.uygar.postit.post.attachments.AttachmentStore;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * The attachments of the post-it being edited. Changes (added or removed files)
 * stay pending until the post-it is saved, so "Annulla" really discards them.
 */
public class EditorAttachmentManager extends EditorManager {

    private static final PseudoClass DRAG_OVER = PseudoClass.getPseudoClass("drag-over");
    private static File lastFolder;

    private final ObservableList<Attachment> attachments = FXCollections.observableArrayList();
    private final List<Attachment> removed = new ArrayList<>();

    public EditorAttachmentManager(PostItEditorManager manager) {
        super(manager);
    }

    private PostItController controller() {
        return getManager().getPostItController();
    }

    @Override
    public void initialize() {
        if (controller().modifying)
            attachments.setAll(AttachmentStore.list(controller().miner, controller().loadedPostIt.getDataCreazione().toString()));
        attachments.addListener((ListChangeListener<Attachment>) change -> refreshChips());
        refreshChips();
        initDragAndDrop();
    }

    private void refreshChips() {
        controller().attachmentsPane.getChildren().removeIf(node -> node != controller().addAttachmentBtn);
        int index = 0;
        for (Attachment attachment : attachments)
            controller().attachmentsPane.getChildren().add(index++, chip(attachment));
        controller().addAttachmentBtn.setText(attachments.isEmpty() ? "+ Allega PDF" : "+");
    }

    private HBox chip(Attachment attachment) {
        Label name = new Label((attachment.isPdf() ? "PDF  " : "") + attachment.getName());
        name.getStyleClass().add("attachment-name");
        name.setMaxWidth(150);
        name.setTooltip(new Tooltip(attachment.getName() + (attachment.isPending() ? "\n(verrà allegato al salvataggio)" : "")
                + "\nClicca per aprirlo"));
        name.setOnMouseClicked(e -> openAsDocument(attachment));

        Button remove = new Button("✕");
        remove.getStyleClass().add("attachment-remove");
        remove.setTooltip(new Tooltip("Rimuovi l'allegato"));
        remove.setOnAction(e -> {
            attachments.remove(attachment);
            if (!attachment.isPending()) removed.add(attachment);
        });

        HBox chip = new HBox(4, name, remove);
        chip.setAlignment(Pos.CENTER_LEFT);
        chip.getStyleClass().add("attachment-chip");
        if (attachment.isPending()) chip.getStyleClass().add("pending");
        return chip;
    }

    public void chooseAttachments() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Allega al post-it");
        chooser.getExtensionFilters().addAll(
                new FileChooser.ExtensionFilter("Documenti PDF", "*.pdf", "*.PDF"),
                new FileChooser.ExtensionFilter("Immagini", "*.png", "*.jpg", "*.jpeg", "*.gif"),
                new FileChooser.ExtensionFilter("Tutti i file", "*.*"));
        if (lastFolder != null && lastFolder.isDirectory()) chooser.setInitialDirectory(lastFolder);
        List<File> files = chooser.showOpenMultipleDialog(controller().getStage());
        if (files == null) return;
        files.forEach(this::addPending);
    }

    public void addPending(File file) {
        if (!file.isFile()) return;
        lastFolder = file.getParentFile();
        attachments.add(Attachment.pending(file.toPath()));
    }

    private void initDragAndDrop() {
        controller().postIt.addEventHandler(DragEvent.DRAG_OVER, event -> {
            if (event.getDragboard().hasFiles()) {
                event.acceptTransferModes(TransferMode.COPY);
                controller().noteStack.pseudoClassStateChanged(DRAG_OVER, true);
            }
            event.consume();
        });
        controller().postIt.addEventHandler(DragEvent.DRAG_EXITED, event ->
                controller().noteStack.pseudoClassStateChanged(DRAG_OVER, false));
        controller().postIt.addEventHandler(DragEvent.DRAG_DROPPED, event -> {
            boolean accepted = event.getDragboard().hasFiles();
            if (accepted) event.getDragboard().getFiles().forEach(this::addPending);
            controller().noteStack.pseudoClassStateChanged(DRAG_OVER, false);
            event.setDropCompleted(accepted);
            event.consume();
        });
    }

    /** Stores the pending changes. @return how many attachments the post-it has now */
    public int commit(String postItCreationDate) {
        removed.forEach(attachment -> AttachmentStore.remove(controller().miner, attachment));
        removed.clear();
        List<Attachment> stored = new ArrayList<>();
        for (Attachment attachment : attachments) {
            if (attachment.isPending())
                AttachmentStore.add(controller().miner, postItCreationDate, attachment.getPath()).ifPresent(stored::add);
            else
                stored.add(attachment);
        }
        attachments.setAll(stored);
        return stored.size();
    }

    /** Shows what is in the editor right now (even unsaved) as a document. */
    public void openAsDocument(Attachment selected) {
        PostIt snapshot = PostItUtils.getPostItFromControllerWhenCreating(controller()).orElseGet(() -> {
            PostIt fallback = controller().modifying ? controller().loadedPostIt : PostIt.empty();
            PostIt copy = PostIt.empty();
            PostItUtils.copyFirstToSecond(fallback, copy);
            copy.setTitolo(controller().titoloField.getText());
            copy.setTesto(controller().compitoField.getText());
            copy.setColore(getManager().rectangleColor.get());
            return copy;
        });
        if (controller().modifying) {
            snapshot.setDataCreazione(controller().loadedPostIt.getDataCreazione());
            snapshot.setFatto(controller().loadedPostIt.isFatto());
        }
        String postName = controller().postItGrid.getPostItOrganizer().getFatherPost().getName();
        EditorContentManager content = getManager().getContentManager();
        DocumentViewer.show(content.documentKey(), controller().getStage(), snapshot, postName, attachments, selected,
                content.currentDocument(), content.currentLinks(), content::openDocumentEditor);
    }

}
