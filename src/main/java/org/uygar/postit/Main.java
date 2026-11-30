package org.uygar.postit;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.scene.image.Image;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import org.uygar.postit.controllers.application.app_controller.AppController;
import org.uygar.postit.controllers.application.FXLoader;
import org.uygar.postit.controllers.application.utils.Dialogs;
import org.uygar.postit.controllers.application.utils.WindowInitializer;
import org.uygar.postit.controllers.application.utils.WindowResizer;
import org.uygar.postit.data.database.DatabaseSetup;
import org.uygar.postit.data.properties.LogProperties;
import org.uygar.postit.data.properties.PostManagerProperties;
import org.uygar.postit.system.AppPaths;
import org.uygar.postit.system.DesktopIntegration;
import org.uygar.postit.system.SingleInstance;
import org.uygar.postit.system.ThemeRegistry;
import org.uygar.postit.system.TrayIntegration;
import org.uygar.postit.system.notification.Notification;
import org.uygar.postit.system.notification.NotificationCenter;
import org.uygar.postit.system.reminder.ReminderService;
import org.uygar.postit.integrations.Connection;
import org.uygar.postit.integrations.IntegrationService;
import org.uygar.postit.post.PostIt;

import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

public class Main extends Application {

    public static final String SYSTEM_TITLE_BAR = "system_title_bar";
    // Small enough to put the window on half of a laptop screen
    public static final double MIN_WIDTH = 560;
    public static final double MIN_HEIGHT = 380;
    public static final double DEFAULT_WIDTH = 1000;
    public static final double DEFAULT_HEIGHT = 640;

    // Settings keys
    public static final String RUN_IN_BACKGROUND = "run_in_background";
    public static final String REMINDERS_ENABLED = "reminders_enabled";
    public static final String REMINDERS_PERSISTENT = "reminders_persistent";
    public static final String DEFAULT_REMINDER = "default_reminder";
    public static final String SCRAPINGBEE_KEY = "scrapingbee_key";
    public static final String CLAUDE_KEY = "anthropic_api_key";
    public static final String WEBHOOK_PORT = "webhook_port";
    private static final String FIRST_RUN_DONE = "first_run_done";
    private static final String BACKGROUND_HINT_SHOWN = "background_hint_shown";

    private static Main instance;

    private Stage stage;
    private LogProperties properties;
    private AppController appController;
    private PostManagerProperties applicationProperties;
    private ReminderService reminderService;
    private final TrayIntegration tray = new TrayIntegration();
    private boolean startInBackground;
    private boolean quitting;

    public static Main get() {
        return instance;
    }

    @Override
    public void init() {
        instance = this;
        // The interface is in Italian: dates, month names and the buttons of the
        // standard dialogs must match it
        Locale.setDefault(Locale.ITALY);
        List<String> args = getParameters().getRaw();
        startInBackground = args.contains(DesktopIntegration.BACKGROUND_ARG);

        // Another Post Manager is already running: bring it forward and stop here
        if (SingleInstance.sendToRunningInstance(startInBackground ? "background" : SingleInstance.SHOW)) {
            System.out.println("Post Manager è già in esecuzione.");
            System.exit(0);
        }

        DatabaseSetup.url();
        initLogProperties();
        applicationProperties = new PostManagerProperties();
        ThemeRegistry.setTheme(ThemeRegistry.Theme.fromProperty(applicationProperties.getStringProperty("theme")));
    }

    private void initLogProperties() {
        this.properties = new LogProperties();
        this.properties.addHourLog();
        this.properties.addMonthLog();
        this.properties.storeProperties();
        this.properties.calculateLogStatistics();
    }

    @Override
    public void start(Stage stage) {
        this.stage = stage;
        // The app lives on with the window hidden, to keep delivering reminders
        Platform.setImplicitExit(false);
        // If the window ever freezes, what it was doing is written down (to find the cause)
        org.uygar.postit.system.FreezeWatchdog.start();
        // A copy of the database every 30 minutes (if something changed), in backups/automatici
        org.uygar.postit.system.AutoBackup.start();
        // Two-finger pinch on the touchpad zooms (JavaFX does not get it on Linux by itself)
        org.uygar.postit.system.TouchpadPinch.start();

        // The system title bar (default): the window then follows every shortcut of the desktop
        // (Super+↑ maximize, Super+←/→ half screen, double click...). Off = the old custom bar.
        boolean systemTitleBar = applicationProperties.getBooleanPropertyOr(SYSTEM_TITLE_BAR, true);
        this.stage.initStyle(systemTitleBar ? StageStyle.DECORATED : StageStyle.UNDECORATED);
        this.stage.setTitle(AppPaths.APP_NAME);
        this.stage.getIcons().addAll(new Image("org/uygar/images/app_icon_256.png"),
                new Image("org/uygar/images/app_icon_64.png"), new Image("org/uygar/images/app_icon_32.png"));

        this.appController = (AppController) FXLoader.getLoadedController("app", "app");
        this.appController.setStage(this.stage);
        this.appController.setAppProperties(applicationProperties);
        this.appController.setLogProperties(properties);
        this.appController.init();
        this.appController.setSystemTitleBar(systemTitleBar);

        Scene scene = new Scene(this.appController.application);
        this.stage.setScene(scene);
        this.stage.setOnCloseRequest(event -> {
            event.consume();
            closeMainWindow();
        });

        initSizeProperties();
        startSystemIntegration();

        if (!startInBackground)
            showMainWindow();
    }

    private void initSizeProperties() {
        Rectangle2D screen = Screen.getPrimary().getVisualBounds();
        if (stage.getStyle() == StageStyle.UNDECORATED)
            WindowResizer.install(stage, 6);
        stage.setMinWidth(MIN_WIDTH);
        stage.setMinHeight(MIN_HEIGHT);

        double width = applicationProperties.getDoubleProperty("window_width").orElse(DEFAULT_WIDTH);
        double height = applicationProperties.getDoubleProperty("window_height").orElse(DEFAULT_HEIGHT);
        this.stage.setWidth(clamp(width, MIN_WIDTH, screen.getWidth()));
        this.stage.setHeight(clamp(height, MIN_HEIGHT, screen.getHeight()));
        this.stage.centerOnScreen();
        // Opens as it was left: maximized or full screen
        if (applicationProperties.getBooleanPropertyOr("window_maximized", false)) this.stage.setMaximized(true);
        if (applicationProperties.getBooleanPropertyOr("window_fullscreen", false)) this.stage.setFullScreen(true);
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(value, max));
    }

    private void startSystemIntegration() {
        SingleInstance.listen(message -> {
            if (SingleInstance.SHOW.equals(message)) Platform.runLater(this::showMainWindow);
        });

        tray.install(() -> Platform.runLater(this::showMainWindow),
                () -> Platform.runLater(() -> {
                    showMainWindow();
                    appController.onAggiungiPostClicked();
                }),
                () -> Platform.runLater(this::quit));
        NotificationCenter.init(tray);

        reminderService = new ReminderService(new ReminderService.Listener() {
            @Override
            public void onPostItMarkedDone(int postItId) {
                Platform.runLater(() -> appController.onPostItMarkedDoneExternally(postItId));
            }

            @Override
            public void onOpenPost(int postId) {
                Platform.runLater(() -> {
                    showMainWindow();
                    appController.openPostById(postId);
                });
            }
        });
        applyReminderSettings();
        reminderService.start();
        startIntegrations();
        // The Android app syncs over the local network (File › Collega il telefono...)
        org.uygar.postit.sync.SyncServer.Listener syncListener = new org.uygar.postit.sync.SyncServer.Listener() {
            @Override
            public void onChangedByPhone() {
                if (appController != null) appController.reloadAfterSync();
                notifyDataChanged();
            }

            @Override
            public boolean isOpenInEditor(String creationDate) {
                return org.uygar.postit.controllers.post.document.DocumentEditor.isOpen(creationDate);
            }
        };
        org.uygar.postit.sync.SyncServer.start(syncListener);
        // ...and with other PCs (File › Collega un altro PC...)
        org.uygar.postit.sync.PcSync.start(syncListener);

        Thread desktopThread = new Thread(this::integrateWithDesktop, "desktop-integration");
        desktopThread.setDaemon(true);
        desktopThread.start();
    }

    private void integrateWithDesktop() {
        DesktopIntegration.installIcon();
        boolean firstRun = !applicationProperties.getBooleanPropertyOr(FIRST_RUN_DONE, false);
        try {
            if (firstRun && DesktopIntegration.isLauncherSupported() && !DesktopIntegration.isLauncherInstalled())
                DesktopIntegration.installLauncher();
            else
                DesktopIntegration.refreshInstalledEntries();
        } catch (Exception e) {
            System.err.println("Integrazione con il desktop non riuscita: " + e.getMessage());
        }
        if (firstRun && !startInBackground)
            Platform.runLater(this::askForAutostart);
    }

    private void askForAutostart() {
        applicationProperties.putProperty(FIRST_RUN_DONE, "true");
        applicationProperties.storeProperties();
        if (DesktopIntegration.isAutostartEnabled()) return;
        boolean enable = Dialogs.confirm(stage, "Promemoria anche a finestra chiusa",
                "Vuoi che Post Manager si avvii in background quando accedi al computer?",
                "Così riceverai le notifiche delle scadenze dei tuoi post-it anche senza aprire l'app. "
                        + "Puoi cambiare idea in qualsiasi momento da File › Impostazioni.",
                "Sì, avvia all'accesso", "Non ora");
        if (enable) {
            try {
                DesktopIntegration.setAutostart(true);
            } catch (Exception e) {
                Dialogs.error(stage, "Impossibile attivare l'avvio automatico", e.getMessage());
            }
        }
    }

    public void applyReminderSettings() {
        reminderService.setEnabled(applicationProperties.getBooleanPropertyOr(REMINDERS_ENABLED, true));
        reminderService.setPersistent(applicationProperties.getBooleanPropertyOr(REMINDERS_PERSISTENT, true));
        reminderService.checkSoon();
        appController.refreshUpcoming();
    }

    public void showMainWindow() {
        if (!stage.isShowing()) {
            stage.show();
            WindowInitializer.fadeWindowEffect(this.appController.application, 0.4);
        }
        stage.setIconified(false);
        stage.toFront();
        stage.requestFocus();
        appController.refreshUpcoming();
    }

    /**
     * The close button of the window: keeps running in background (so reminders
     * keep arriving) unless the user disabled it in the settings.
     */
    public void closeMainWindow() {
        if (!applicationProperties.getBooleanPropertyOr(RUN_IN_BACKGROUND, true)) {
            quit();
            return;
        }
        saveWindowState();
        stage.hide();
        if (!applicationProperties.getBooleanPropertyOr(BACKGROUND_HINT_SHOWN, false)) {
            applicationProperties.putProperty(BACKGROUND_HINT_SHOWN, "true");
            applicationProperties.storeProperties();
            NotificationCenter.show(new Notification("Post Manager è ancora attivo",
                    "Continuerà a ricordarti le scadenze. Riaprilo dal menu delle applicazioni"
                            + (tray.isInstalled() ? " o dall'icona nella barra di sistema." : ".")
                            + " Per uscire del tutto usa File › Esci.")
                    .onClick(() -> Platform.runLater(this::showMainWindow)));
        }
    }

    public void quit() {
        if (quitting) return;
        quitting = true;
        Platform.exit();
    }

    private void saveWindowState() {
        applicationProperties.putProperty("window_maximized", Boolean.toString(stage.isMaximized()));
        applicationProperties.putProperty("window_fullscreen", Boolean.toString(stage.isFullScreen()));
        if (stage.isMaximized() || stage.isFullScreen() || stage.isIconified()) return;
        applicationProperties.putProperty("window_width", Double.toString(this.stage.getWidth()));
        applicationProperties.putProperty("window_height", Double.toString(this.stage.getHeight()));
    }

    @Override
    public void stop() {
        if (stage.isShowing()) saveWindowState();
        applicationProperties.putProperty("theme", ThemeRegistry.getTheme().id);
        applicationProperties.storeProperties();
        properties.storeProperties();

        // A last copy of what was written today
        try {
            org.uygar.postit.system.AutoBackup.backupIfChanged();
        } catch (Exception e) {
            System.err.println("Backup alla chiusura non riuscito: " + e);
        }
        org.uygar.postit.sync.PcSync.stopAll();
        org.uygar.postit.sync.SyncServer.stopAll();
        if (reminderService != null) reminderService.stop();
        if (integrationService != null) integrationService.stop();
        SingleInstance.release();
        boolean awtRunning = tray.isInstalled();
        tray.remove();
        // AWT (used by the tray icon) keeps the JVM alive on its own threads
        if (awtRunning) System.exit(0);
    }

    /**
     * Post-its were created, changed or removed: reminders and the
     * upcoming deadlines list must reflect it.
     */
    public static void notifyDataChanged() {
        current().ifPresent(main -> {
            if (main.reminderService != null) main.reminderService.checkSoon();
            if (main.appController != null) main.appController.refreshUpcoming();
        });
    }

    public static int defaultReminderMinutes() {
        return current().map(main -> main.applicationProperties.getIntPropertyOr(DEFAULT_REMINDER, 0)).orElse(0);
    }

    public PostManagerProperties getApplicationProperties() {
        return applicationProperties;
    }

    // ---------------------------------------------------------------- connected services

    private IntegrationService integrationService;
    private final List<Consumer<Connection>> connectionListeners = new CopyOnWriteArrayList<>();

    private void startIntegrations() {
        integrationService = new IntegrationService(new IntegrationService.Listener() {
            @Override
            public void onPostItsCreated(int postId, List<PostIt> postIts) {
                Platform.runLater(() -> {
                    appController.onPostItsCreatedExternally(postId, postIts);
                    notifyDataChanged();
                });
            }

            @Override
            public void onConnectionChanged(Connection connection) {
                Platform.runLater(() -> connectionListeners.forEach(listener -> listener.accept(connection)));
            }

            @Override
            public void onOpenPost(int postId) {
                Platform.runLater(() -> {
                    showMainWindow();
                    appController.openPostById(postId);
                });
            }
        }, key -> {
            String value = applicationProperties.getStringProperty(key);
            return value == null ? "" : value;
        }, SCRAPINGBEE_KEY, CLAUDE_KEY, WEBHOOK_PORT);
        integrationService.start();
    }

    public IntegrationService getIntegrationService() {
        return integrationService;
    }

    /** Windows showing connections register here to be refreshed after every run. */
    public void addConnectionListener(Consumer<Connection> listener) {
        connectionListeners.add(listener);
    }

    public void removeConnectionListener(Consumer<Connection> listener) {
        connectionListeners.remove(listener);
    }

    public ReminderService getReminderService() {
        return reminderService;
    }

    public TrayIntegration getTray() {
        return tray;
    }

    public Stage getStage() {
        return stage;
    }

    public static Optional<Main> current() {
        return Optional.ofNullable(instance);
    }

    public static void main(String[] args) {
        launch(args);
    }

}
