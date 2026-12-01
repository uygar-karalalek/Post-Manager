package org.uygar.postit.controllers.post;

import javafx.fxml.FXML;
import javafx.geometry.Dimension2D;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.DirectoryChooser;
import org.apache.commons.lang.StringUtils;
import org.uygar.postit.Main;
import org.uygar.postit.controllers.BaseController;
import org.uygar.postit.controllers.application.utils.Dialogs;
import org.uygar.postit.controllers.exception.WindowCoordinatesContainer;
import org.uygar.postit.controllers.exception.WrongFieldsException;
import org.uygar.postit.controllers.filter.FilterUnitContainer;
import org.uygar.postit.controllers.filter.postit.PostItFilter;
import org.uygar.postit.controllers.post.connections.ConnectionsTab;
import org.uygar.postit.controllers.post.controller_utilities.controller_manager.PostTabManager;
import org.uygar.postit.controllers.post.controller_utilities.loader.PostItCreator;
import org.uygar.postit.data.database.DataMiner;
import org.uygar.postit.data.query_utils.QueryUtils;
import org.uygar.postit.data.recoveries.post.recovery_db.RecoveryDBExport;
import org.uygar.postit.data.recoveries.post.recovery_folder.writer.RecoveryWriter;
import org.uygar.postit.post.Post;
import org.uygar.postit.post.properties.Sort;
import org.uygar.postit.post.viewers.post_it.PostItGridViewer;
import org.uygar.postit.post.viewers.post_it.post_it_viewer.PostItViewer;

import java.io.File;
import java.time.LocalDate;

import static org.uygar.postit.controllers.post.postit.editor_manager.managers.InitialValuesManager.isPriorityValid;

public class PostController extends BaseController {

    @FXML
    public VBox post;
    @FXML
    public TabPane rootTabPane;
    @FXML
    public ScrollPane gridFatherScroll;
    @FXML
    public HBox postHeader, stateChips;
    @FXML
    public FlowPane boardToolbar;
    @FXML
    public HBox quickAddBar;
    @FXML
    public TextField quickAddField;
    @FXML
    public Label quickAddPreview;
    @FXML
    public Label postTitle, postSummary, postAvatar, filterBadge;
    @FXML
    public Button newPostItButton;
    @FXML
    public Button syncButton;
    @FXML
    public ComboBox<Sort> quickSortBox;
    @FXML
    public ToggleButton cardsViewButton, listViewButton;
    @FXML
    public Tab postTab, settingsTab, statsTab;
    @FXML
    public TextField srcBar;

    @FXML
    public TextField nomePostField, exportFolderField;
    @FXML
    public ComboBox<Sort> tipoOrdinamentoField;
    @FXML
    public Button postResetButton, postSaveButton, postRemoveButton;
    @FXML
    public TextField postItTitleContains, postItPriorityField, postItTitleBegins;
    @FXML
    public DatePicker postTraField1, postTraField2;
    @FXML
    public Button filterResetButton, filterSaveButton, filterButton;

    @FXML
    public ScrollPane statsScrollPane;
    @FXML
    public FlowPane statsPane;

    public static final String EXPORT_FOLDER = "export_folder";
    public static final String BOARD_VIEW = "board_view";

    public Post loadedPost;
    public DataMiner dataMiner;
    public Dimension2D minDimension;
    public PostItFilter postItFilter;
    public PostItGridViewer postItGrid;
    public PostTabManager postTabManager;
    public ConnectionsTab connectionsTab;
    /** What "Chiudi" does: in the main window it just deselects the post. */
    public Runnable onClose;

    public void init(Post fatherPost, DataMiner miner, Dimension2D initialWindowDimension) {
        this.post.setUserData(fatherPost);   // Identify a post pane in Stage windows
        this.post.getProperties().put(PostController.class, this);

        this.dataMiner = miner;
        this.loadedPost = fatherPost;
        this.minDimension = initialWindowDimension;
        this.postTabManager = new PostTabManager(this);
        this.postTabManager.initPostControllerTabs();

        // Services connected to the post (news, feeds, web pages, webhook)
        this.connectionsTab = new ConnectionsTab(this);
        this.rootTabPane.getTabs().add(1, connectionsTab.getTab());

        this.postItFilter = new PostItFilter(this, new FilterUnitContainer<>());
        this.deserializePostItFilter();
    }

    private void deserializePostItFilter() {
        PostItFilter deserialized = (PostItFilter) this.postItFilter.deserialize();
        if (deserialized != null) {
            deserialized.setFilterController(this);
            deserialized.applyFilterToController();
        }
        this.postItFilter = deserialized == null ? this.postItFilter : deserialized;
    }

    public static void openPostItController(PostItViewer postIt, PostItGridViewer postItGrid) {
        PostItCreator loader = new PostItCreator(postIt, postItGrid);
        loader.load();
    }

    @FXML
    public void onSyncNow() {
        syncButton.setDisable(true);
        syncButton.setText("⟳ Sincronizzo...");
        org.uygar.postit.sync.PcSync.syncNow((ok, text) -> {
            syncButton.setDisable(false);
            syncButton.setText(ok ? "✓ Sincronizzato" : "⟳ Sincronizza");
            syncButton.setTooltip(new Tooltip(text));
            if (!ok) org.uygar.postit.controllers.application.utils.Dialogs.error(
                    syncButton.getScene() == null ? null : syncButton.getScene().getWindow(), "Sincronizzazione non riuscita", text);
            else {
                javafx.animation.PauseTransition back = new javafx.animation.PauseTransition(javafx.util.Duration.seconds(4));
                back.setOnFinished(e -> syncButton.setText("⟳ Sincronizza"));
                back.play();
            }
        });
    }

    @FXML
    public void onAggiungi() {
        // Documents only: a new item opens straight in the document editor
        this.postItGrid.newDocument();
    }

    @FXML
    public void onOrdina() {
        this.postItGrid.sortVisiblePostIts();
    }

    /** Opens the "Fonti" tab (e.g. right after a preset was created). */
    public void showConnections() {
        this.rootTabPane.getSelectionModel().select(connectionsTab.getTab());
    }

    @FXML
    public void onSettings() {
        this.rootTabPane.getSelectionModel().select(settingsTab);
    }

    @FXML
    public void onExit() {
        this.exitFromPost();
    }

    @FXML
    public void onSavePostSettings() throws WrongFieldsException {
        this.postTabManager.postTabInitializer.changePostBasedOnSettings();
        this.rootTabPane.getSelectionModel().select(postTab);
    }

    @FXML
    public void onResetPostSettings() {
        this.postTabManager.postSettingsInitializer.setInitialFields();
    }

    @FXML
    public void onRemovePost() {
        int postIts = postItGrid.getPostItOrganizer().getList().size();
        boolean confirmed = Dialogs.confirmDanger(getStage(), "Eliminare \"" + loadedPost.getName() + "\"?",
                "Verranno eliminati il post e " + (postIts == 1 ? "il suo post-it" : "i suoi " + postIts + " post-it")
                        + ". L'operazione non si può annullare.\nSe vuoi tenerne una copia usa prima \"Esporta\".",
                "Elimina");
        if (!confirmed) return;
        this.exitFromPost();
        QueryUtils.tryRemovePostFromDB(dataMiner, loadedPost);
        this.loadedPost.setDeleted(true);
        Main.notifyDataChanged();
    }

    @FXML
    public void onFilter() throws WrongFieldsException {
        if (fieldsAreNotValid())
            throw new WrongFieldsException("Devi inserire le date in modo corretto!",
                    new WindowCoordinatesContainer(this.post.getScene().getWindow()));
        this.postItFilter.resetUnitContainer();
        this.postItFilter.buildFilterSettingUnits();
        this.postItGrid.filter(postItFilter.getResult());
        this.filterBadge.setVisible(true);
        this.rootTabPane.getSelectionModel().select(postTab);
        this.postItFilter.serialize();
    }

    @FXML
    public void onSaveFilter() throws WrongFieldsException {
        if (fieldsAreNotValid())
            throw new WrongFieldsException("Devi inserire le date in modo corretto!",
                    new WindowCoordinatesContainer(this.post.getScene().getWindow()));
        this.postItFilter.buildFilterSettingUnits();
        this.postItFilter.serialize();
    }

    @FXML
    public void onFilterReset() {
        this.resetFilterFields();
        this.postItGrid.filter(postIt -> true);
        this.filterBadge.setVisible(false);
        this.serializedFilterFileDeleteIfExists();
    }

    private void resetFilterFields() {
        this.postItTitleContains.setText("");
        this.postItPriorityField.setText("");
        this.postItTitleBegins.setText("");
        this.postTraField1.setValue(null);
        this.postTraField2.setValue(null);
    }

    public void initExportFolder() {
        Main.current().map(main -> main.getApplicationProperties().getStringProperty(EXPORT_FOLDER))
                .ifPresent(exportFolderField::setText);
    }

    @FXML
    public void onChooseExportFolder() {
        DirectoryChooser directoryChooser = new DirectoryChooser();
        directoryChooser.setTitle("Scegli dove esportare il post");
        File current = new File(exportFolderField.getText() == null ? "" : exportFolderField.getText());
        if (current.isDirectory()) directoryChooser.setInitialDirectory(current);
        File chosenDir = directoryChooser.showDialog(this.getStage());
        if (chosenDir == null) return;
        exportFolderField.setText(chosenDir.getAbsolutePath());
        Main.current().ifPresent(main -> {
            main.getApplicationProperties().putProperty(EXPORT_FOLDER, chosenDir.getAbsolutePath());
            main.getApplicationProperties().storeProperties();
        });
    }

    private boolean exportFolderIsNotValid() {
        String folder = exportFolderField.getText();
        return folder == null || folder.isBlank() || !new File(folder).isDirectory();
    }

    @FXML
    public void onExport() throws WrongFieldsException {
        if (exportFolderIsNotValid())
            throw new WrongFieldsException("Scegli prima una cartella in cui esportare il post.",
                    new WindowCoordinatesContainer(this.getStage()));
        getRecoveryExport().saveFiles();
        Dialogs.info(getStage(), "Post esportato", "\"" + loadedPost.getName() + "\" è stato salvato in:\n"
                + exportFolderField.getText());
    }

    @FXML
    public void onExportAndDelete() throws WrongFieldsException {
        if (exportFolderIsNotValid())
            throw new WrongFieldsException("Scegli prima una cartella in cui esportare il post.",
                    new WindowCoordinatesContainer(this.getStage()));
        boolean confirmed = Dialogs.confirmDanger(getStage(), "Esportare ed eliminare \"" + loadedPost.getName() + "\"?",
                "Il post verrà salvato in " + exportFolderField.getText()
                        + " e poi eliminato da Post Manager. Potrai reimportarlo da File › Importa post.",
                "Esporta ed elimina");
        if (!confirmed) return;

        RecoveryDBExport recoveryExport = getRecoveryExport();
        recoveryExport.saveFiles();
        recoveryExport.deleteDatabaseData();

        this.exitFromPost();
        this.loadedPost.setDeleted(true);
        Main.notifyDataChanged();
    }

    private RecoveryDBExport getRecoveryExport() {
        RecoveryWriter recoveryWriter = new RecoveryWriter(
                exportFolderField.getText(),
                postItGrid.getPostItOrganizer());

        return new RecoveryDBExport(recoveryWriter, dataMiner);
    }

    private void serializedFilterFileDeleteIfExists() {
        PostItFilter.fileFor(loadedPost).delete();
    }

    private void exitFromPost() {
        if (onClose != null) onClose.run();
        else this.rootTabPane.getScene().getWindow().hide();
    }

    /** Ctrl+N: write a post-it in one line. */
    public void focusQuickAdd() {
        rootTabPane.getSelectionModel().select(postTab);
        quickAddField.requestFocus();
    }

    /** Ctrl+F: the quick search of the board. */
    public void focusSearch() {
        rootTabPane.getSelectionModel().select(postTab);
        srcBar.requestFocus();
        srcBar.selectAll();
    }

    /** Cards or compact list, remembered for every post. */
    public void setRowMode(boolean rowMode) {
        postItGrid.setRowMode(rowMode);
        listViewButton.setSelected(rowMode);
        cardsViewButton.setSelected(!rowMode);
        Main.current().ifPresent(main -> {
            main.getApplicationProperties().putProperty(BOARD_VIEW, rowMode ? "list" : "cards");
            main.getApplicationProperties().storeProperties();
        });
    }

    public static boolean savedRowMode() {
        return Main.current().map(main -> "list".equals(main.getApplicationProperties().getStringProperty(BOARD_VIEW)))
                .orElse(false);
    }

    public void toggleRowMode() {
        setRowMode(!postItGrid.isRowMode());
    }

    public boolean fieldsAreNotValid() {
        return this.datesAreNotValid() || this.priorityIsNotValid();
    }

    private boolean datesAreNotValid() {
        LocalDate firstDateValue = this.postTraField1.getValue();
        LocalDate secondDateValue = this.postTraField2.getValue();
        return (firstDateValue != null && secondDateValue == null)
                || (firstDateValue == null && secondDateValue != null);
    }

    private boolean priorityIsNotValid() {
        String priorityText = this.postItPriorityField.getText();
        return isNotBlank(priorityText) && (isNotNumeric(priorityText) || isPriorityNotValid(priorityText));
    }

    private boolean isPriorityNotValid(String priorityText) {
        return !isPriorityValid(Integer.parseInt(priorityText));
    }

    public boolean isNotBlank(String string) {
        return !string.isBlank();
    }

    private boolean isNotNumeric(String number) {
        return !StringUtils.isNumeric(number);
    }

}