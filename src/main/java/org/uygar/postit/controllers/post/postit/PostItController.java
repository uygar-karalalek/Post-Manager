package org.uygar.postit.controllers.post.postit;

import javafx.fxml.FXML;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;
import javafx.scene.shape.Rectangle;
import org.uygar.postit.Main;
import org.uygar.postit.controllers.BaseController;
import org.uygar.postit.controllers.application.utils.Dialogs;
import org.uygar.postit.controllers.ControllerType;
import org.uygar.postit.controllers.exception.WindowCoordinatesContainer;
import org.uygar.postit.controllers.exception.WrongFieldsException;
import org.uygar.postit.controllers.post.postit.editor_manager.PostItEditorManager;
import org.uygar.postit.data.database.DataMiner;
import org.uygar.postit.post.PostIt;
import org.uygar.postit.post.properties.Colore;
import org.uygar.postit.post.properties.Reminder;
import org.uygar.postit.post.viewers.post_it.PostItGridViewer;

import java.util.Optional;
import java.util.function.Predicate;

import static org.uygar.postit.data.query_utils.QueryUtils.*;

public class PostItController extends BaseController {

    @FXML
    public BorderPane postIt;
    @FXML
    public Rectangle postItRectangle;
    @FXML
    public DatePicker dataField;
    @FXML
    public TextField titoloField, oraField, minutoField;
    @FXML
    public Spinner<Integer> prioritySpinner;
    @FXML
    public ComboBox<Reminder> reminderChoice;
    @FXML
    public TextArea compitoField;
    @FXML
    public Button annullaBtn, salvaBtn, rimuoviBtn;
    @FXML
    public HBox coloriTopHBox, headerBar;
    @FXML
    public GridPane propertyBox;
    @FXML
    public StackPane noteStack;
    @FXML
    public VBox noteContent;
    @FXML
    public FlowPane attachmentsPane;
    @FXML
    public Button addAttachmentBtn, documentBtn, editDocumentBtn, addLinkBtn;
    @FXML
    public FlowPane linksPane;
    @FXML
    public Label dropHint;

    public final DataMiner miner = new DataMiner();
    public PostItEditorManager postItEditorManager;
    public PostIt loadedPostIt;
    public PostItGridViewer postItGrid;
    public boolean modifying;

    public void init(Optional<PostIt> loadingPostIt, PostItGridViewer containerOrganizer) {
        this.postIt.getProperties().put(PostItController.class, this);
        this.loadedPostIt = loadingPostIt.orElse(null);
        this.postItGrid = containerOrganizer;
        this.modifying = loadingPostIt.isPresent();

        // The paper follows the size of the editor
        this.postItRectangle.widthProperty().bind(this.noteStack.widthProperty());
        this.postItRectangle.heightProperty().bind(this.noteStack.heightProperty());
        this.postItRectangle.setManaged(false);

        // The shortcuts work from anywhere in the editor, even while writing its text
        this.postIt.addEventFilter(KeyEvent.KEY_PRESSED, this::onShortcut);
        this.salvaBtn.setTooltip(new Tooltip("Salva (Ctrl+Invio o Ctrl+S)"));
        this.annullaBtn.setTooltip(new Tooltip("Chiudi senza salvare (Esc o Ctrl+W)"));
        this.editDocumentBtn.getTooltip().setText(this.editDocumentBtn.getTooltip().getText() + " (Ctrl+D)");
        this.documentBtn.getTooltip().setText(this.documentBtn.getTooltip().getText() + " (Ctrl+Shift+D)");
        this.addAttachmentBtn.getTooltip().setText(this.addAttachmentBtn.getTooltip().getText() + " (Ctrl+O)");
        this.addLinkBtn.getTooltip().setText(this.addLinkBtn.getTooltip().getText() + " (Ctrl+K)");
        this.rimuoviBtn.getTooltip().setText(this.rimuoviBtn.getTooltip().getText() + " (Ctrl+Canc)");

        this.postItEditorManager = new PostItEditorManager(this);
        this.postItEditorManager.initialize();
    }

    private void onShortcut(KeyEvent event) {
        Runnable action = null;
        KeyCode code = event.getCode();
        if (code == KeyCode.F1) {
            action = this::showShortcuts;
        } else if (event.isShortcutDown() && !event.isAltDown()) {
            if (event.isShiftDown()) {
                if (code == KeyCode.D) action = this::onOpenDocument;
            } else if (code == KeyCode.ENTER || code == KeyCode.S) {
                action = this::saveShowingErrors;
            } else if (code == KeyCode.D) {
                action = this::onEditDocument;
            } else if (code == KeyCode.K) {
                action = this::onAddLink;
            } else if (code == KeyCode.O) {
                action = this::onAddAttachment;
            } else if (code == KeyCode.W) {
                action = this::onAnnulla;
            } else if (code == KeyCode.DELETE && modifying && !rimuoviBtn.isDisabled()) {
                action = this::onRimuovi;
            } else if (code.isDigitKey() && code != KeyCode.DIGIT0 && code != KeyCode.NUMPAD0) {
                // Ctrl+1..9: the colors, in the order of the color choices
                String name = code.getName();
                int index = name.charAt(name.length() - 1) - '1';
                Colore[] colors = Colore.values();
                if (index < colors.length) action = () -> postItEditorManager.rectangleColor.set(colors[index]);
            }
        }
        if (action == null) return;
        event.consume();
        // After the key event: closing the window or opening a dialog while GTK is still
        // delivering this key crashes JavaFX 14 (native SIGSEGV in the input method)
        javafx.application.Platform.runLater(action);
    }

    private void saveShowingErrors() {
        try {
            onSalva();
        } catch (WrongFieldsException ignored) {
            // the error has already been shown to the user
        }
    }

    private void showShortcuts() {
        Dialogs.shortcuts(getStage(), "Editor del post-it",
                new String[]{"Post-it"},
                new String[]{"Ctrl+Invio  ·  Ctrl+S", "Salva e chiudi"},
                new String[]{"Esc  ·  Ctrl+W", "Chiudi senza salvare"},
                new String[]{"Ctrl+Canc", "Elimina il post-it"},
                new String[]{"Ctrl+1 … 9", "Cambia colore (nell'ordine dei quadratini)"},
                new String[]{"Contenuto"},
                new String[]{"Ctrl+D", "Scrivi come documento"},
                new String[]{"Ctrl+Shift+D", "Anteprima: post-it, documento e allegati"},
                new String[]{"Ctrl+O", "Allega un PDF o un altro file"},
                new String[]{"Ctrl+K", "Aggiungi un link"},
                new String[]{"Finestra"},
                new String[]{"Bordo della finestra", "Trascinalo per ridimensionare il post-it"},
                new String[]{"F1", "Queste scorciatoie"});
    }

    @FXML
    public void onSalva() throws WrongFieldsException {
        Optional<PostIt> postItFromController = modifying ?
                PostItUtils.getPostItFromControllerWhenModifying(this)
                : PostItUtils.getPostItFromControllerWhenCreating(this);

        Predicate<PostIt> trySavePostIt = postItEditorManager::trySavePostIt;

        Optional<String> problem = PostItUtils.validate(this);
        if (problem.isPresent())
            throw new WrongFieldsException(problem.get(), new WindowCoordinatesContainer(this.postIt.getScene().getWindow()));

        if (postItFromController.isPresent() && trySavePostIt.test(postItFromController.get())) {
            PostIt saved = postItFromController.get();
            int attachments = postItEditorManager.commitAttachments(saved.getDataCreazione().toString());
            // The object shown on the board: the loaded one when modifying, the new one otherwise
            PostIt shownOnBoard = modifying ? loadedPostIt : saved;
            shownOnBoard.setAttachmentCount(attachments);
            postItEditorManager.commitContent(shownOnBoard, saved.getDataCreazione().toString());
            postItEditorManager.closePostItEditor();
            Main.notifyDataChanged();
        } else {
            throw new WrongFieldsException("Non è stato possibile salvare il post-it. Controlla i campi e riprova.",
                    new WindowCoordinatesContainer(this.postIt.getScene().getWindow()));
        }
    }

    @FXML
    public void onAddAttachment() {
        postItEditorManager.chooseAttachments();
    }

    @FXML
    public void onEditDocument() {
        postItEditorManager.openDocumentEditor();
    }

    @FXML
    public void onAddLink() {
        postItEditorManager.addLink();
    }

    @FXML
    public void onOpenDocument() {
        postItEditorManager.openAsDocument(null);
    }

    @FXML
    public void onAnnulla() {
        if (!postItEditorManager.getContentManager().confirmDiscard()) return;
        postItEditorManager.closePostItEditor();
    }

    @FXML
    public void onRimuovi() {
        String title = loadedPostIt.getTitolo() == null || loadedPostIt.getTitolo().isBlank() ? "questo post-it" : "\"" + loadedPostIt.getTitolo() + "\"";
        if (!Dialogs.confirmDanger(getStage(), "Eliminare " + title + "?", "L'operazione non si può annullare.", "Elimina"))
            return;
        tryRemovePostItFromDB(miner, loadedPostIt);
        postItGrid.remove(loadedPostIt);
        postItEditorManager.closePostItEditor();
        Main.notifyDataChanged();
    }

}