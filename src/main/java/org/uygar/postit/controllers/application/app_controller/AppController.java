package org.uygar.postit.controllers.application.app_controller;

import javafx.application.Platform;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.collections.ListChangeListener;
import javafx.fxml.FXML;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.StackPane;
import javafx.util.Duration;
import org.uygar.postit.controllers.WindowDimensions;
import org.uygar.postit.controllers.application.FXLoader;
import javafx.scene.control.*;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.scene.text.Text;
import javafx.stage.DirectoryChooser;
import javafx.stage.Stage;
import org.uygar.postit.Main;
import org.uygar.postit.controllers.BaseController;
import org.uygar.postit.controllers.application.app_controller.app_controller_managers.AppControllerManager;
import org.uygar.postit.controllers.application.app_controller.app_controller_managers.AgendaView;
import org.uygar.postit.controllers.application.app_controller.app_controller_managers.AppStyleManager;
import org.uygar.postit.controllers.application.app_controller.app_controller_managers.UpcomingDeadlinesView;
import org.uygar.postit.controllers.application.utils.AboutDialog;
import org.uygar.postit.controllers.application.utils.Dialogs;
import org.uygar.postit.controllers.application.utils.app_loader.*;
import org.uygar.postit.controllers.application.utils.ButtonDisableBinding;
import org.uygar.postit.controllers.post.PostController;
import org.uygar.postit.data.database.DataMiner;
import org.uygar.postit.data.properties.LogProperties;
import org.uygar.postit.data.properties.PostManagerProperties;
import org.uygar.postit.data.recoveries.post.recovery_db.RecoveryDBExport;
import org.uygar.postit.data.recoveries.post.recovery_folder.writer.RecoveryWriter;
import org.uygar.postit.data.structures.PostContainerOrganizer;
import org.uygar.postit.data.structures.PostItContainerOrganizer;
import org.uygar.postit.post.Post;
import org.uygar.postit.post.viewers.post.PostGridViewer;
import org.uygar.postit.integrations.ConnectionStore;
import org.uygar.postit.integrations.Presets;
import org.uygar.postit.system.AppPaths;
import org.uygar.postit.system.DesktopIntegration;
import org.uygar.postit.system.ThemeRegistry;
import org.uygar.postit.system.notification.Notification;
import org.uygar.postit.system.notification.NotificationCenter;

import java.io.File;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

public class AppController extends BaseController {

    @FXML
    public BorderPane application;
    @FXML
    public HBox titleBar;
    @FXML
    public Text title;
    @FXML
    public Label postCountLabel, reminderStatusLabel;
    @FXML
    public ScrollPane scrollPane;
    @FXML
    public Button addButton, importButton, filterButton, statisticaBtn, esciBtn;
    @FXML
    public Button minimizeBtn, maximizeBtn, closeBtn;
    @FXML
    public TextField searchField;
    @FXML
    public MenuBar menuBar;
    @FXML
    public VBox pannelloModifica, sidePanel, upcomingBox;
    private static final double SIDEBAR = 264, NARROW_SIDEBAR = 210, NARROW_WINDOW = 820;
    @FXML
    public RadioMenuItem themeLightItem, themeDarkItem, themeBlueItem;
    @FXML
    public StackPane workspaceArea;
    @FXML
    public VBox emptyWorkspace;

    @FXML
    public HBox agendaRow, assistantRow, assistantAvatar;
    @FXML
    public Label assistantName;
    @FXML
    public MenuItem assistantMenuItem;
    @FXML
    public Label agendaExpired, agendaToday;

    public static final String LAST_POST = "last_post";
    private static final int AGENDA_ID = -2;
    private static final javafx.css.PseudoClass SELECTED = javafx.css.PseudoClass.getPseudoClass("selected");
    private static AppController instance;
    private AgendaView agenda;
    /** The workspace of every post opened so far: switching back is instant. */
    private final Map<Integer, PostController> workspaces = new HashMap<>();
    private PostController currentWorkspace;

    public LogProperties properties;
    public PostManagerProperties appProperties;
    public StatisticaLoader statisticaLoader;
    public FilterLoader filterLoader;
    public AggiungiLoader aggiungiLoader;
    public ImportLoader importLoader;

    public PostGridViewer postGrid;
    public DataMiner dataMiner = new DataMiner();
    public PostContainerOrganizer postOrganizer = new PostContainerOrganizer(dataMiner);

    public AppControllerManager controllerManager;
    public AppStyleManager styleManager;
    public UpcomingDeadlinesView upcomingDeadlines;

    public void init() {
        instance = this;
        controllerManager = new AppControllerManager(this);
        styleManager = new AppStyleManager(this);
        controllerManager.appInitializer.initialize();

        upcomingDeadlines = new UpcomingDeadlinesView(upcomingBox, dataMiner, this::openPostIt);
        // The posts are shown inside the main window, so it also needs their styles
        ThemeRegistry.apply(application, "app", "post");
        initWorkspace();
        selectCurrentThemeItem();
        ThemeRegistry.themeProperty().addListener((obs, oldTheme, newTheme) -> selectCurrentThemeItem());
        getStage().maximizedProperty().addListener((obs, oldVal, maximized) -> maximizeBtn.setText(maximized ? "❐" : "▢"));
        // In a narrow window (e.g. half of the screen) the list of posts leaves more room to the board
        application.widthProperty().addListener((obs, oldWidth, width) -> {
            double sidebar = width.doubleValue() < NARROW_WINDOW ? NARROW_SIDEBAR : SIDEBAR;
            sidePanel.setMinWidth(sidebar);
            sidePanel.setPrefWidth(sidebar);
            sidePanel.setMaxWidth(sidebar);
        });
    }

    private void selectCurrentThemeItem() {
        switch (ThemeRegistry.getTheme()) {
            case DARK:
                themeDarkItem.setSelected(true);
                break;
            case BLUE:
                themeBlueItem.setSelected(true);
                break;
            default:
                themeLightItem.setSelected(true);
        }
    }

    // ------------------------------------------------------------ workspace

    private void initWorkspace() {
        postOrganizer.getPostList().addListener((ListChangeListener<Post>) change -> {
            Post added = null;
            while (change.next()) {
                change.getRemoved().forEach(this::disposeWorkspace);
                if (change.wasAdded() && !change.getAddedSubList().isEmpty())
                    added = change.getAddedSubList().get(change.getAddedSubList().size() - 1);
            }
            // A new (or imported) post opens right away; one arriving from another device does not
            if (added != null && !addingFromSync) postGrid.openPost(added);
            else if (postGrid.selected.get() != null && !postOrganizer.getPostList().contains(postGrid.selected.get()))
                postGrid.noPostSelected();
        });

        application.addEventFilter(KeyEvent.KEY_PRESSED, this::onShortcut);
        Tooltip.install(assistantRow, new Tooltip("Domande, articoli, testi da rielaborare, riassunti e domande sui tuoi post (Ctrl+J).\n"
                + "Nome, simbolo e colori si cambiano in Impostazioni."));
        // the assistant's look (Settings): avatar and name in the sidebar, the menu entry
        Runnable assistantLook = () -> {
            org.uygar.postit.assistant.AssistantLook look = org.uygar.postit.assistant.AssistantLook.get();
            assistantAvatar.getChildren().setAll(look.badge(28));
            assistantName.setText(look.name);
            assistantMenuItem.setText(look.name + "...");
        };
        assistantLook.run();
        org.uygar.postit.assistant.AssistantLook.property().addListener((obs, old, look) -> assistantLook.run());
        searchField.setOnKeyPressed(event -> {
            switch (event.getCode()) {
                case DOWN:
                    postGrid.selectRelative(1);
                    event.consume();
                    break;
                case UP:
                    postGrid.selectRelative(-1);
                    event.consume();
                    break;
                case ENTER:
                    // Opens the first match and goes to its post-its
                    if (postGrid.selected.get() == null || !postGrid.visiblePosts().contains(postGrid.selected.get()))
                        postGrid.firstVisible().ifPresent(postGrid::openPost);
                    if (currentWorkspace != null) currentWorkspace.focusSearch();
                    event.consume();
                    break;
                case ESCAPE:
                    searchField.clear();
                    event.consume();
                    break;
                default:
            }
        });

        Timeline counters = new Timeline(new KeyFrame(Duration.minutes(1), e -> {
            postGrid.refreshCounts(dataMiner);
            refreshAgendaCounts();
        }));
        counters.setCycleCount(Timeline.INDEFINITE);
        counters.play();
        postGrid.refreshCounts(dataMiner);

        agenda = new AgendaView(dataMiner, new AgendaView.Actions() {
            @Override
            public void open(int postId, int postItId) {
                openPostIt(postId, postItId);
            }

            @Override
            public void changed(int postId) {
                PostController workspace = workspaces.get(postId);
                if (workspace != null) workspace.postItGrid.reload();
                Main.notifyDataChanged();
            }
        });
        refreshAgendaCounts();

        // Opens the post (or the agenda) used last time, or the first post
        int lastPost = appProperties == null ? -1 : appProperties.getIntPropertyOr(LAST_POST, -1);
        if (lastPost == AGENDA_ID) {
            onShowAgenda();
            return;
        }
        Post initial = postOrganizer.getPostList().stream().filter(p -> p.getId() == lastPost).findFirst()
                .orElse(postOrganizer.getPostList().isEmpty() ? null : postOrganizer.getPostList().get(0));
        if (initial != null) postGrid.openPost(initial);
    }

    // Ctrl+1..9: the first nine posts of the list
    private void onShortcut(KeyEvent event) {
        if (event.isShortcutDown() && !event.isShiftDown() && !event.isAltDown()) {
            String digit = event.getText();
            if (digit != null && digit.length() == 1 && digit.charAt(0) >= '1' && digit.charAt(0) <= '9') {
                postGrid.selectNumber(digit.charAt(0) - '0');
                event.consume();
            } else if (event.getCode().isDigitKey() && event.getCode() != KeyCode.DIGIT0 && event.getCode() != KeyCode.NUMPAD0) {
                String name = event.getCode().getName();
                postGrid.selectNumber(name.charAt(name.length() - 1) - '0');
                event.consume();
            }
        }
    }

    public static Optional<AppController> current() {
        return Optional.ofNullable(instance);
    }

    /** Everything to do, from every post (Ctrl+0). */
    @FXML
    public void onShowAgenda() {
        postGrid.noPostSelected();
        agenda.refresh();
        workspaceArea.getChildren().setAll(agenda);
        agendaRow.pseudoClassStateChanged(SELECTED, true);
        if (appProperties != null) {
            appProperties.putProperty(LAST_POST, String.valueOf(AGENDA_ID));
            appProperties.storeProperties();
        }
    }

    private boolean agendaShown() {
        return agenda != null && workspaceArea.getChildren().contains(agenda);
    }

    private void refreshAgendaCounts() {
        int[] counts = AgendaView.dueCounts(dataMiner);
        agendaExpired.setText("! " + counts[0]);
        agendaExpired.setVisible(counts[0] > 0);
        agendaExpired.setManaged(counts[0] > 0);
        agendaToday.setText(String.valueOf(counts[1]));
        agendaToday.setVisible(counts[1] > 0);
        agendaToday.setManaged(counts[1] > 0);
        Tooltip.install(agendaRow, new Tooltip("Tutto ciò che scade, da tutti i post (Ctrl+0)\n"
                + counts[0] + " scaduti · " + counts[1] + " per oggi"));
    }

    /** A post-it was moved here from another post. */
    public void onPostItMovedIn(int postId, org.uygar.postit.post.PostIt postIt) {
        PostController workspace = workspaces.get(postId);
        if (workspace != null) workspace.postItGrid.add(postIt);
        postGrid.refreshCounts(dataMiner);
    }

    /** Shows the post-its of the post next to the list (or the welcome page when null). */
    public void showPost(Post post) {
        agendaRow.pseudoClassStateChanged(SELECTED, false);
        if (post == null) {
            currentWorkspace = null;
            workspaceArea.getChildren().setAll(emptyWorkspace);
            return;
        }
        PostController workspace = workspaces.computeIfAbsent(post.getId(), id -> createWorkspace(post));
        currentWorkspace = workspace;
        workspaceArea.getChildren().setAll(workspace.post);
        postGrid.rowOf(post).ifPresent(this::scrollSidebarTo);
        if (appProperties != null) {
            appProperties.putProperty(LAST_POST, String.valueOf(post.getId()));
            appProperties.storeProperties();
        }
    }

    private PostController createWorkspace(Post post) {
        PostController workspace = (PostController) FXLoader.getLoadedController("post", "post");
        workspace.setStage(getStage());
        workspace.init(post, dataMiner, WindowDimensions.POST_WINDOW_MIN_DIMENSION);
        workspace.onClose = postGrid::noPostSelected;
        return workspace;
    }

    private void disposeWorkspace(Post post) {
        PostController workspace = workspaces.remove(post.getId());
        if (workspace == null) return;
        workspace.connectionsTab.dispose();
        if (workspace == currentWorkspace) showPost(null);
    }

    private void scrollSidebarTo(javafx.scene.Node row) {
        double contentHeight = postGrid.getHeight();
        double viewport = scrollPane.getViewportBounds().getHeight();
        if (contentHeight <= viewport || viewport <= 0) return;
        double top = row.getBoundsInParent().getMinY();
        double bottom = row.getBoundsInParent().getMaxY();
        double visibleTop = scrollPane.getVvalue() * (contentHeight - viewport);
        if (top < visibleTop) scrollPane.setVvalue(top / (contentHeight - viewport));
        else if (bottom > visibleTop + viewport) scrollPane.setVvalue((bottom - viewport) / (contentHeight - viewport));
    }

    public Optional<PostController> currentWorkspace() {
        return Optional.ofNullable(currentWorkspace);
    }

    /** Ctrl+N: the one-line quick add of the current post. */
    @FXML
    public void onNewPostIt() {
        // Documents only: Ctrl+N makes a new document
        if (currentWorkspace != null) currentWorkspace.onAggiungi();
        else onAggiungiPostClicked();
    }

    /** Ctrl+Alt+N: the full editor. */
    @FXML
    public void onNewPostItFull() {
        if (currentWorkspace != null) currentWorkspace.onAggiungi();
        else onAggiungiPostClicked();
    }

    /** Ctrl+D: writes the chosen post-it as a document. */
    @FXML
    public void onEditSelectedDocument() {
        // After the key event: a window opened during it can crash JavaFX 14 on GTK
        Platform.runLater(() -> selectedPostIt().ifPresent(postIt -> currentWorkspace.postItGrid.openDocumentEditor(postIt)));
    }

    /** Ctrl+Shift+D: shows the chosen post-it with its document and attachments. */
    @FXML
    public void onOpenSelectedDocument() {
        Platform.runLater(() -> selectedPostIt().ifPresent(postIt -> currentWorkspace.postItGrid.openAsDocument(postIt)));
    }

    private Optional<org.uygar.postit.post.PostIt> selectedPostIt() {
        Optional<org.uygar.postit.post.PostIt> selected = currentWorkspace == null ? Optional.empty()
                : currentWorkspace.postItGrid.selectedPostIt();
        if (selected.isEmpty())
            Dialogs.info(getStage(), "Nessun post-it scelto",
                    "Clicca un post-it (o spostati con le frecce) e poi premi di nuovo la scorciatoia.");
        return selected;
    }

    @FXML
    public void onShowShortcuts() {
        Platform.runLater(this::showShortcuts);
    }

    private void showShortcuts() {
        Dialogs.shortcuts(getStage(), "Finestra principale",
                new String[]{"Post-it"},
                new String[]{"Ctrl+N", "Nuovo documento"},
                new String[]{"Ctrl+Alt+N", "Nuovo documento"},
                new String[]{"Ctrl+D", "Scrivi il post-it scelto come documento"},
                new String[]{"Ctrl+Shift+D  ·  D", "Mostra il post-it scelto come documento"},
                new String[]{"Invio  ·  F2", "Modifica il post-it scelto"},
                new String[]{"Spazio", "Fatto / da fare"},
                new String[]{"T", "Rimanda a domani mattina"},
                new String[]{"Canc", "Elimina il post-it scelto"},
                new String[]{"Frecce  ·  Home  ·  Fine", "Scegli un altro post-it"},
                new String[]{"Esc", "Nessun post-it scelto"},
                new String[]{"Post"},
                new String[]{"Ctrl+Shift+N", "Nuovo post"},
                new String[]{"Ctrl+Shift+F", "Cerca in tutti i post (titoli, testi e documenti interi)"},
                new String[]{"Ctrl+1 … 9", "Apri uno dei primi nove post"},
                new String[]{"Alt+↑  ·  Alt+↓", "Post precedente, successivo"},
                new String[]{"Ctrl+0", "Agenda"},
                new String[]{"Ctrl+J", "Assistente"},
                new String[]{"Cerca e vista"},
                new String[]{"Ctrl+K", "Cerca un post"},
                new String[]{"Ctrl+F", "Cerca nei post-it"},
                new String[]{"Ctrl+Shift+F", "Filtra i post"},
                new String[]{"Ctrl+L", "Schede / lista"},
                new String[]{"F11", "Schermo intero"},
                new String[]{"Applicazione"},
                new String[]{"Ctrl+I  ·  Ctrl+E", "Importa, esporta i post"},
                new String[]{"Ctrl+,", "Impostazioni"},
                new String[]{"Ctrl+W", "Chiudi la finestra (l'app resta attiva)"},
                new String[]{"Ctrl+Q", "Esci"},
                new String[]{"F1", "Queste scorciatoie"},
                new String[]{"Nell'editor del post-it e del documento premi F1 per le loro scorciatoie."});
    }

    @FXML
    public void onFocusPostSearch() {
        searchField.requestFocus();
        searchField.selectAll();
    }

    /** "Cerca in tutti i post": any word in the titles, texts and whole documents of every post. */
    @FXML
    public void onSearchEverywhere() {
        String typed = searchField.getText();
        org.uygar.postit.controllers.application.GlobalSearchWindow.show(getStage(), dataMiner, this::openDocumentAndFind, typed);
    }

    /** Shows the post-it in its post and opens its document with the query searched in it. */
    public void openDocumentAndFind(int postId, int postItId, String query) {
        openPostIt(postId, postItId);
        PostController workspace = workspaces.get(postId);
        if (workspace == null) return;
        workspace.postItGrid.getPostItOrganizer().getList().stream().filter(p -> p.getId() == postItId).findFirst()
                .filter(org.uygar.postit.post.PostIt::hasDocument)
                .ifPresent(postIt -> {
                    workspace.postItGrid.openDocumentEditor(postIt);
                    org.uygar.postit.controllers.post.document.BoardEditor.findOnOpen(postIt.getDataCreazione().toString(), query);
                });
    }

    @FXML
    public void onFocusPostItSearch() {
        if (currentWorkspace != null) currentWorkspace.focusSearch();
        else onFocusPostSearch();
    }

    @FXML
    public void onPreviousPost() {
        postGrid.selectRelative(-1);
    }

    @FXML
    public void onNextPost() {
        postGrid.selectRelative(1);
    }

    @FXML
    public void onToggleBoardView() {
        if (currentWorkspace == null) return;
        boolean rowMode = !currentWorkspace.postItGrid.isRowMode();
        // The same view for every post
        workspaces.values().forEach(workspace -> workspace.setRowMode(rowMode));
    }

    // ------------------------------------------------------------ main actions

    @FXML
    public void onAggiungiPostClicked() {
        aggiungiLoader = new AggiungiLoader(this);
        aggiungiLoader.load();
    }

    @FXML
    public void onOpenFilterClicked() {
        if (filterButton.isDisabled()) return;
        filterLoader = new FilterLoader(this);
        filterLoader.load();
    }

    @FXML
    public void onOpenStatisticaClicked() {
        if (statisticaBtn.isDisabled()) return;
        statisticaLoader = new StatisticaLoader(this);
        statisticaLoader.load();
    }

    @FXML
    public void onImport() {
        if (importButton.isDisabled()) return;
        importLoader = new ImportLoader(this, this.postGrid);
        importLoader.load();
    }

    @FXML
    public void onExportAll() {
        if (postOrganizer.getPostList().isEmpty()) {
            Dialogs.info(getStage(), "Niente da esportare", "Non hai ancora creato nessun post.");
            return;
        }
        DirectoryChooser chooser = new DirectoryChooser();
        chooser.setTitle("Scegli dove esportare i post");
        String lastFolder = appProperties.getStringProperty("export_folder");
        if (lastFolder != null && new File(lastFolder).isDirectory())
            chooser.setInitialDirectory(new File(lastFolder));
        File folder = chooser.showDialog(getStage());
        if (folder == null) return;

        appProperties.putProperty("export_folder", folder.getAbsolutePath());
        appProperties.storeProperties();

        int exported = 0;
        for (Post post : postOrganizer.getPostList()) {
            PostItContainerOrganizer postIts = new PostItContainerOrganizer(post, dataMiner);
            new RecoveryDBExport(new RecoveryWriter(folder.getAbsolutePath(), postIts), dataMiner).saveFiles();
            exported++;
        }
        Dialogs.info(getStage(), "Esportazione completata",
                exported + (exported == 1 ? " post esportato" : " post esportati") + " in:\n" + folder.getAbsolutePath()
                        + "\n\nPuoi reimportarli da File › Importa post.");
    }

    @FXML
    public void onSettings() {
        new SettingsLoader(this).load();
    }

    @FXML
    public void onAbout() {
        AboutDialog.show(getStage());
    }

    @FXML
    public void onTestNotification() {
        NotificationCenter.show(new Notification("⏰ Notifica di prova",
                "Se leggi questo messaggio i promemoria di Post Manager funzionano.")
                .onClick(() -> javafx.application.Platform.runLater(() -> Main.current().ifPresent(Main::showMainWindow))));
    }

    @FXML
    public void onOpenDataFolder() {
        DesktopIntegration.open(AppPaths.dataDir());
    }

    // ------------------------------------------------------------ window chrome

    @FXML
    public void onMousePressed(MouseEvent event) {
        controllerManager.positionManager.savePositionOnMousePressed(event);
    }

    @FXML
    public void onMouseDragged(MouseEvent event) {
        controllerManager.positionManager.changePositionOnMouseDragged(event);
    }

    @FXML
    public void onTitleBarClicked(MouseEvent event) {
        if (event.getButton() == MouseButton.PRIMARY && event.getClickCount() == 2
                && event.getTarget() != closeBtn && event.getTarget() != minimizeBtn)
            onToggleMaximize();
    }

    @FXML
    public void onMinimize() {
        getStage().setIconified(true);
    }

    /** With the system title bar the custom one is hidden (it would be a second bar). */
    public void setSystemTitleBar(boolean system) {
        titleBar.setVisible(!system);
        titleBar.setManaged(!system);
        // Super+↑ / Super+↓ also from inside the app, in case the desktop passes them on
        application.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (!event.isMetaDown()) return;
            if (event.getCode() == KeyCode.UP) {
                getStage().setMaximized(true);
                event.consume();
            } else if (event.getCode() == KeyCode.DOWN) {
                if (getStage().isMaximized()) getStage().setMaximized(false);
                else getStage().setIconified(true);
                event.consume();
            }
        });
    }

    /** F11: the whole screen, without the bars of the system. */
    @FXML
    public void onToggleFullScreen() {
        getStage().setFullScreenExitHint("Premi F11 o Esc per uscire dallo schermo intero");
        getStage().setFullScreen(!getStage().isFullScreen());
    }

    @FXML
    public void onToggleMaximize() {
        getStage().setMaximized(!getStage().isMaximized());
    }

    @FXML
    public void onCloseWindow() {
        Main.current().ifPresent(Main::closeMainWindow);
    }

    @FXML
    public void onExitClicked() {
        Main.current().ifPresent(Main::quit);
    }

    public void setHidingStageEventAndShowAndWait(Stage stage, ButtonDisableBinding disableBinding) {
        if (disableBinding != null)
            stage.setOnHiding(disableBinding::enableButton);
        stage.showAndWait();
    }

    // ------------------------------------------------------------ themes

    @FXML
    public void onBlackStyleClicked() {
        styleManager.setTheme(ThemeRegistry.Theme.DARK);
    }

    @FXML
    public void onNormalStyleClicked() {
        styleManager.setTheme(ThemeRegistry.Theme.LIGHT);
    }

    @FXML
    public void onBlueStyleClicked() {
        styleManager.setTheme(ThemeRegistry.Theme.BLUE);
    }

    // ------------------------------------------------------------ reminders

    public void refreshUpcoming() {
        if (upcomingDeadlines == null) return;
        upcomingDeadlines.refresh();
        if (postGrid != null) postGrid.refreshCounts(dataMiner);
        if (agenda != null) {
            refreshAgendaCounts();
            if (agendaShown()) agenda.refresh();
        }
        boolean enabled = appProperties.getBooleanPropertyOr(Main.REMINDERS_ENABLED, true);
        reminderStatusLabel.setText(enabled ? "promemoria on" : "promemoria off");
        reminderStatusLabel.getStyleClass().removeAll("badge-on", "badge-off");
        reminderStatusLabel.getStyleClass().add(enabled ? "badge-on" : "badge-off");
    }

    /** Shows the post with that id in the main window. */
    public void openPostById(int postId) {
        Post post = postOrganizer.getPostList().stream().filter(p -> p.getId() == postId).findFirst().orElse(null);
        if (post == null) return;
        // A search or a filter of the list may hide it
        if (!postGrid.visiblePosts().contains(post)) searchField.clear();
        if (!postGrid.visiblePosts().contains(post)) postGrid.filterPostsNameContaining("");
        postGrid.openPost(post);
    }

    /** Shows the post and highlights one of its post-its (from the list of deadlines). */
    public void openPostIt(int postId, int postItId) {
        openPostById(postId);
        PostController workspace = workspaces.get(postId);
        if (workspace == null) return;
        workspace.rootTabPane.getSelectionModel().select(workspace.postTab);
        workspace.postItGrid.reveal(postItId).ifPresent(viewer -> javafx.application.Platform.runLater(() -> {
            ScrollPane board = workspace.gridFatherScroll;
            double contentHeight = workspace.postItGrid.getHeight();
            double viewport = board.getViewportBounds().getHeight();
            if (contentHeight > viewport)
                board.setVvalue(Math.min(1, viewer.getBoundsInParent().getMinY() / (contentHeight - viewport)));
        }));
    }

    /** A connected service created post-its: show them in their post. */
    /** The phone changed documents: read the open boards again from the database. */
    public void reloadAfterSync() {
        // posts created on another PC
        java.util.Set<Integer> known = new java.util.HashSet<>();
        postOrganizer.getPostList().forEach(p -> known.add(p.getId()));
        java.util.List<Post> arrived = new java.util.ArrayList<>();
        new org.uygar.postit.data.structures.PostContainerOrganizer(dataMiner).getPostList()
                .forEach(p -> { if (!known.contains(p.getId())) arrived.add(p); });
        if (!arrived.isEmpty()) {
            addingFromSync = true;
            try {
                arrived.forEach(postOrganizer::add);
            } finally {
                addingFromSync = false;
            }
        }
        workspaces.values().forEach(workspace -> workspace.postItGrid.reload());
        postGrid.refreshCounts(dataMiner);
    }

    private boolean addingFromSync;

    /** Pairs this PC with another PC running Post Manager, or shows the PCs already paired. */
    @FXML
    public void onConnectPc() {
        java.util.Optional<org.uygar.postit.sync.PcSync> sync = org.uygar.postit.sync.PcSync.get();
        if (sync.isEmpty()) {
            Dialogs.error(getStage(), "Sincronizzazione non disponibile", "Il database non permette la sincronizzazione tra PC.");
            return;
        }
        java.util.List<org.uygar.postit.sync.PcSync.Peer> peers = sync.get().peers();
        if (peers.isEmpty()) {
            pairPc(sync.get());
            return;
        }
        StringBuilder text = new StringBuilder();
        for (org.uygar.postit.sync.PcSync.Peer peer : peers)
            text.append("• ").append(peer.name).append(" (").append(peer.address).append(")\n   ")
                    .append(peer.lastResult.isEmpty() ? "non ancora sincronizzato in questa sessione" : peer.lastResult).append("\n");
        text.append("\nSi sincronizza da solo ogni 20 secondi quando i PC sono sulla stessa rete. "
                + "Se un documento è cambiato su entrambi, li tieni tutti e due (uno con \"(da NOME)\" nel titolo). "
                + "Un documento aperto qui riceve le modifiche dall'altro PC quando lo chiudi.");
        javafx.scene.control.ButtonType now = new javafx.scene.control.ButtonType("Sincronizza ora", javafx.scene.control.ButtonBar.ButtonData.OK_DONE);
        javafx.scene.control.ButtonType another = new javafx.scene.control.ButtonType("Collega un altro PC", javafx.scene.control.ButtonBar.ButtonData.OTHER);
        javafx.scene.control.ButtonType forget = new javafx.scene.control.ButtonType("Scollega", javafx.scene.control.ButtonBar.ButtonData.LEFT);
        javafx.scene.control.Alert alert = Dialogs.build(javafx.scene.control.Alert.AlertType.INFORMATION, getStage(),
                "Altri PC", "PC collegati", text.toString());
        alert.getButtonTypes().setAll(now, another, forget, javafx.scene.control.ButtonType.CLOSE);
        javafx.scene.control.ButtonType choice = alert.showAndWait().orElse(javafx.scene.control.ButtonType.CLOSE);
        if (choice == now) {
            runInBackground("Sincronizzazione", () -> String.join("\n", sync.get().syncAll()));
        } else if (choice == another) {
            pairPc(sync.get());
        } else if (choice == forget) {
            if (Dialogs.confirmDanger(getStage(), "Scollegare gli altri PC?",
                    "Questo PC smette di sincronizzarsi con " + peers.size() + (peers.size() == 1 ? " PC" : " PC")
                            + ". I documenti restano dove sono, su tutti e due.", "Scollega"))
                try {
                    for (org.uygar.postit.sync.PcSync.Peer peer : peers) sync.get().forget(peer);
                } catch (Exception e) {
                    Dialogs.error(getStage(), "Non riuscito", e.getMessage());
                }
        }
    }

    private void pairPc(org.uygar.postit.sync.PcSync sync) {
        javafx.scene.control.Dialog<javafx.scene.control.ButtonType> dialog = new javafx.scene.control.Dialog<>();
        dialog.initOwner(getStage());
        dialog.setTitle("Collega un altro PC");
        dialog.setHeaderText("Sincronizza i documenti con un altro PC sulla stessa rete");
        javafx.scene.control.ComboBox<String> address = new javafx.scene.control.ComboBox<>();
        address.setEditable(true);
        address.setPromptText("cerco i PC sulla rete...");
        address.setMaxWidth(Double.MAX_VALUE);
        javafx.scene.control.TextField code = new javafx.scene.control.TextField();
        code.setPromptText("123 456");
        javafx.scene.control.Label help = new javafx.scene.control.Label(
                "Sull'altro PC apri File › Collega il telefono... : ti mostra un codice di 6 cifre. Scrivilo qui.\n"
                        + "L'altro PC deve avere questa versione di Post Manager e la porta " + org.uygar.postit.sync.SyncServer.PORT
                        + " aperta nel firewall.");
        help.setWrapText(true);
        help.setMaxWidth(440);
        javafx.scene.layout.GridPane grid = new javafx.scene.layout.GridPane();
        grid.setHgap(10);
        grid.setVgap(10);
        grid.add(new javafx.scene.control.Label("PC:"), 0, 0);
        grid.add(address, 1, 0);
        grid.add(new javafx.scene.control.Label("Codice:"), 0, 1);
        grid.add(code, 1, 1);
        grid.add(help, 0, 2, 2, 1);
        javafx.scene.layout.GridPane.setHgrow(address, javafx.scene.layout.Priority.ALWAYS);
        dialog.getDialogPane().setContent(grid);
        javafx.scene.control.ButtonType connect = new javafx.scene.control.ButtonType("Collega", javafx.scene.control.ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().setAll(connect, javafx.scene.control.ButtonType.CANCEL);
        Dialogs.style(dialog.getDialogPane());
        java.util.Map<String, String> found = new java.util.LinkedHashMap<>();
        Thread search = new Thread(() -> {
            java.util.List<org.uygar.postit.sync.PcSync.Found> list = org.uygar.postit.sync.PcSync.discover();
            javafx.application.Platform.runLater(() -> {
                list.forEach(f -> found.put(f.toString(), f.address));
                address.getItems().setAll(found.keySet());
                if (!list.isEmpty() && (address.getEditor().getText() == null || address.getEditor().getText().isBlank()))
                    address.getSelectionModel().selectFirst();
                address.setPromptText(list.isEmpty() ? "nessun PC trovato: scrivi il suo indirizzo (es. 192.168.1.20)" : "scegli o scrivi l'indirizzo");
            });
        }, "cerca-pc");
        search.setDaemon(true);
        search.start();
        javafx.application.Platform.runLater(code::requestFocus);
        if (dialog.showAndWait().orElse(javafx.scene.control.ButtonType.CANCEL) != connect) return;
        String typed = address.getEditor().getText() == null ? "" : address.getEditor().getText().strip();
        String target = found.getOrDefault(typed, typed);
        String digits = code.getText() == null ? "" : code.getText().replaceAll("\\s", "");
        if (target.isEmpty() || !digits.matches("\\d{6}")) {
            Dialogs.error(getStage(), "Mancano dei dati", "Scegli il PC (o scrivi il suo indirizzo) e scrivi il codice di 6 cifre.");
            return;
        }
        runInBackground("Collegamento", () -> {
            org.uygar.postit.sync.PcSync.Peer peer = sync.pair(target, digits);
            return "Collegato a " + peer.name + ". I documenti si sincronizzano adesso e poi ogni 20 secondi.";
        });
    }

    private interface Job {
        String run() throws Exception;
    }

    /** Runs a network job off the JavaFX thread and shows how it went. */
    private void runInBackground(String what, Job job) {
        Thread thread = new Thread(() -> {
            String message;
            boolean ok;
            try {
                message = job.run();
                ok = true;
            } catch (Exception e) {
                message = e.getMessage() == null ? e.toString() : e.getMessage();
                if (e instanceof java.net.ConnectException || e instanceof java.net.http.HttpConnectTimeoutException)
                    message = "L'altro PC non risponde. È acceso, con Post Manager aperto, sulla stessa rete e con la porta "
                            + org.uygar.postit.sync.SyncServer.PORT + " aperta nel firewall?";
                ok = false;
            }
            String text = message;
            boolean success = ok;
            javafx.application.Platform.runLater(() -> {
                if (success) Dialogs.info(getStage(), what + " fatta", text);
                else Dialogs.error(getStage(), what + " non riuscita", text);
            });
        }, "sync-pc-manuale");
        thread.setDaemon(true);
        thread.start();
    }

    /** Pairs the Android app: shows a code to type on the phone. */
    @FXML
    public void onConnectPhone() {
        java.util.Optional<org.uygar.postit.sync.SyncServer> server = org.uygar.postit.sync.SyncServer.get();
        if (server.isEmpty()) {
            Dialogs.error(getStage(), "Sincronizzazione non disponibile",
                    "La porta " + org.uygar.postit.sync.SyncServer.PORT + " è già usata da un altro programma.");
            return;
        }
        String code = server.get().newPairingCode();
        java.util.List<String> phones = server.get().pairedPhones();
        String message = "Nell'app Post Manager sul telefono scegli \"Collega al PC\" e scrivi questo codice "
                + "(vale 10 minuti):\n\n        " + code.substring(0, 3) + " " + code.substring(3)
                + "\n\nIl telefono e il PC devono essere sulla stessa rete (lo stesso WiFi o l'hotspot del telefono). "
                + "Il telefono trova il PC da solo; se non lo trova, scrivi uno di questi indirizzi: "
                + String.join(", ", org.uygar.postit.sync.SyncServer.addresses())
                + "\n\nPer un altro PC: su quel PC scegli File › Collega un altro PC... e scrivi lo stesso codice."
                + "\n\nTelefoni e PC già collegati: " + (phones.isEmpty() ? "nessuno" : String.join(", ", phones))
                + (server.get().lastContact().isEmpty() ? "" : "\nUltima sincronizzazione: " + server.get().lastContact());
        javafx.scene.control.ButtonType forget = new javafx.scene.control.ButtonType("Scollega i telefoni",
                javafx.scene.control.ButtonBar.ButtonData.LEFT);
        javafx.scene.control.Alert alert = Dialogs.build(javafx.scene.control.Alert.AlertType.INFORMATION, getStage(),
                "Collega il telefono", "Codice per il telefono: " + code, message);
        if (!phones.isEmpty()) alert.getButtonTypes().add(forget);
        alert.showAndWait().filter(forget::equals).ifPresent(b -> {
            if (Dialogs.confirmDanger(getStage(), "Scollegare i telefoni?",
                    "I telefoni non si sincronizzeranno più finché non li colleghi di nuovo con un codice. I documenti restano dove sono.",
                    "Scollega"))
                try {
                    server.get().forgetPhones();
                } catch (java.io.IOException e) {
                    Dialogs.error(getStage(), "Non riuscito", e.getMessage());
                }
        });
    }

    public void onPostItsCreatedExternally(int postId, java.util.List<org.uygar.postit.post.PostIt> postIts) {
        PostController workspace = workspaces.get(postId);
        if (workspace != null) postIts.forEach(workspace.postItGrid::add);
        postGrid.refreshCounts(dataMiner);
    }

    /** Servizi › Assistente marxist.com. */
    @FXML
    public void onMarxistAssistant() {
        Main.current().map(Main::getIntegrationService).ifPresent(service ->
                org.uygar.postit.assistant.AssistantWindow.show(getStage(), service.getOllama()));
    }

    /** Creates (or opens) the post that watches strikes in Bern, and runs its services right away. */
    @FXML
    public void onBernStrikes() {
        boolean existed = postOrganizer.getPostList().stream().anyMatch(p -> p.getName().equals(Presets.BERN_STRIKES));
        Post post = Presets.createBernStrikes(dataMiner);
        if (!existed) postOrganizer.add(post);
        Main.current().map(Main::getIntegrationService).ifPresent(service -> service.runPost(post.getId()));
        openPostById(post.getId());
        PostController workspace = workspaces.get(post.getId());
        if (workspace != null) workspace.showConnections();
        if (!existed)
            Dialogs.info(getStage(), "Monitoraggio attivato",
                    "Il post \"" + Presets.BERN_STRIKES + "\" cerca gli scioperi a Berna in " + ConnectionStore.ofPost(dataMiner, post.getId()).size()
                            + " fonti: notizie in 4 lingue, giornali locali e sindacati.\n\n"
                            + "Ogni nuovo sciopero diventa un post-it e ti arriva una notifica. "
                            + "Le fonti sono nella scheda \"Fonti\" del post.\n\n"
                            + "Unia e USS/SGB si leggono solo con ScrapingBee: incolla la chiave in File › Impostazioni › Servizi.");
    }

    /** A post-it was marked as done from a notification: update the boards. */
    public void onPostItMarkedDoneExternally(int postItId) {
        workspaces.values().forEach(workspace -> workspace.postItGrid.markDone(postItId));
        refreshUpcoming();
    }

    public void setLogProperties(LogProperties properties) {
        this.properties = properties;
    }

    public void setAppProperties(PostManagerProperties applicationProperties) {
        this.appProperties = applicationProperties;
    }

}
