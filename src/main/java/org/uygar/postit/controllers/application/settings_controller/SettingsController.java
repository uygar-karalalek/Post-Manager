package org.uygar.postit.controllers.application.settings_controller;

import javafx.application.Platform;
import javafx.fxml.FXML;
import javafx.scene.control.*;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.layout.BorderPane;
import org.uygar.postit.Main;
import org.uygar.postit.controllers.BaseController;
import org.uygar.postit.controllers.application.app_controller.AppController;
import org.uygar.postit.controllers.application.utils.Dialogs;
import org.uygar.postit.data.properties.PostManagerProperties;
import org.uygar.postit.post.properties.Reminder;
import org.uygar.postit.integrations.IntegrationContext;
import org.uygar.postit.integrations.ai.Judge;
import org.uygar.postit.integrations.ai.OllamaClient;
import org.uygar.postit.integrations.ai.StrikeJudge;

import java.util.Optional;
import org.uygar.postit.integrations.IntegrationService;
import org.uygar.postit.system.AppPaths;
import org.uygar.postit.system.DesktopIntegration;
import org.uygar.postit.system.ThemeRegistry;
import org.uygar.postit.system.notification.NotificationCenter;

public class SettingsController extends BaseController {

    @FXML
    public BorderPane settings;
    @FXML
    public ComboBox<ThemeRegistry.Theme> themeChoice;
    @FXML
    public javafx.scene.layout.VBox assistantLookHolder;
    @FXML
    public ComboBox<Reminder> defaultReminderChoice;
    @FXML
    public CheckBox remindersEnabled, remindersPersistent, runInBackground, autostart;
    @FXML
    public Label notifierLabel, launcherLabel, dataFolderLabel;
    @FXML
    public Button launcherButton, checkKeyButton;
    @FXML
    public PasswordField scrapingBeeKeyField;
    @FXML
    public TextField scrapingBeeKeyVisible;
    @FXML
    public ToggleButton showKeyButton;
    @FXML
    public Label scrapingBeeStatus;
    @FXML
    public Hyperlink scrapingBeeSignup;
    @FXML
    public Spinner<Integer> webhookPortSpinner;
    @FXML
    public PasswordField claudeKeyField;
    @FXML
    public ComboBox<String> aiEngineChoice, ollamaModelChoice;
    @FXML
    public javafx.scene.layout.HBox ollamaRow, claudeRow;
    @FXML
    public Label claudeStatus;
    @FXML
    public Hyperlink claudeSignup;
    @FXML
    public Button checkClaudeButton;

    private AppController appController;
    private PostManagerProperties properties;

    public void init(AppController appController) {
        this.appController = appController;
        this.properties = appController.appProperties;

        themeChoice.getItems().setAll(ThemeRegistry.Theme.values());
        themeChoice.setValue(ThemeRegistry.getTheme());
        themeChoice.valueProperty().addListener((obs, oldTheme, theme) -> appController.styleManager.setTheme(theme));

        remindersEnabled.setSelected(properties.getBooleanPropertyOr(Main.REMINDERS_ENABLED, true));
        remindersEnabled.selectedProperty().addListener((obs, oldVal, enabled) -> {
            save(Main.REMINDERS_ENABLED, enabled);
            remindersPersistent.setDisable(!enabled);
        });
        remindersPersistent.setDisable(!remindersEnabled.isSelected());
        remindersPersistent.setSelected(properties.getBooleanPropertyOr(Main.REMINDERS_PERSISTENT, true));
        remindersPersistent.selectedProperty().addListener((obs, oldVal, persistent) -> save(Main.REMINDERS_PERSISTENT, persistent));

        defaultReminderChoice.getItems().setAll(Reminder.values());
        defaultReminderChoice.setValue(Reminder.fromMinutes(
                properties.getIntPropertyOr(Main.DEFAULT_REMINDER, Reminder.AT_DEADLINE.minutesBefore)));
        defaultReminderChoice.valueProperty().addListener((obs, oldVal, reminder) ->
                save(Main.DEFAULT_REMINDER, reminder.minutesBefore));

        notifierLabel.setText("Le notifiche usano: " + NotificationCenter.get().describe() + ".");

        runInBackground.setSelected(properties.getBooleanPropertyOr(Main.RUN_IN_BACKGROUND, true));
        runInBackground.selectedProperty().addListener((obs, oldVal, background) -> save(Main.RUN_IN_BACKGROUND, background));

        autostart.setSelected(DesktopIntegration.isAutostartEnabled());
        autostart.setDisable(AppPaths.os() == AppPaths.OS.OTHER);
        autostart.selectedProperty().addListener((obs, oldVal, enabled) -> {
            try {
                DesktopIntegration.setAutostart(enabled);
            } catch (Exception e) {
                Dialogs.error(getStage(), "Impossibile cambiare l'avvio automatico", String.valueOf(e.getMessage()));
                autostart.setSelected(DesktopIntegration.isAutostartEnabled());
            }
        });

        dataFolderLabel.setText("Dati salvati in: " + AppPaths.dataDir());
        initServices();
        updateLauncherRow();
        assistantLookHolder.getChildren().setAll(org.uygar.postit.assistant.AssistantLook.settingsPane(getStage()));
    }

    private void save(String key, Object value) {
        properties.putProperty(key, value.toString());
        properties.storeProperties();
        Main.current().ifPresent(Main::applyReminderSettings);
    }

    private void updateLauncherRow() {
        if (!DesktopIntegration.isLauncherSupported()) {
            launcherLabel.setText("Il collegamento nel menu non è disponibile su questo sistema.");
            launcherButton.setVisible(false);
            launcherButton.setManaged(false);
            return;
        }
        boolean installed = DesktopIntegration.isLauncherInstalled();
        launcherLabel.setText(installed ? "Post Manager è nel menu delle applicazioni."
                : "Post Manager non è nel menu delle applicazioni.");
        launcherButton.setText(installed ? "Rimuovi dal menu" : "Aggiungi al menu");
    }

    // ---------------------------------------------------------------- services

    private void initServices() {
        String key = properties.getStringProperty(Main.SCRAPINGBEE_KEY);
        scrapingBeeKeyField.setText(key == null ? "" : key);
        // "Mostra" swaps the password field with a plain one showing the same text
        scrapingBeeKeyVisible.textProperty().bindBidirectional(scrapingBeeKeyField.textProperty());
        showKeyButton.selectedProperty().addListener((obs, oldVal, show) -> {
            scrapingBeeKeyVisible.setVisible(show);
            scrapingBeeKeyVisible.setManaged(show);
            scrapingBeeKeyField.setVisible(!show);
            scrapingBeeKeyField.setManaged(!show);
            showKeyButton.setText(show ? "Nascondi" : "Mostra");
        });
        scrapingBeeStatus.setText(key == null || key.isBlank() ? "Nessuna chiave salvata." : "Chiave salvata.");
        scrapingBeeSignup.setOnAction(e -> DesktopIntegration.openUrl("https://www.scrapingbee.com/"));

        String claudeKey = properties.getStringProperty(Main.CLAUDE_KEY);
        claudeKeyField.setText(claudeKey == null ? "" : claudeKey);
        claudeSignup.setOnAction(e -> DesktopIntegration.openUrl("https://console.anthropic.com/settings/keys"));

        // Engine: the local model is the default (free, offline)
        aiEngineChoice.getItems().setAll(ENGINE_LOCAL, ENGINE_CLAUDE, ENGINE_OFF);
        String engine = properties.getStringProperty(IntegrationService.AI_ENGINE);
        aiEngineChoice.setValue("claude".equals(engine) ? ENGINE_CLAUDE : "off".equals(engine) ? ENGINE_OFF : ENGINE_LOCAL);
        aiEngineChoice.valueProperty().addListener((obs, old, value) -> {
            properties.putProperty(IntegrationService.AI_ENGINE,
                    ENGINE_CLAUDE.equals(value) ? "claude" : ENGINE_OFF.equals(value) ? "off" : "local");
            properties.storeProperties();
            updateAiRows();
        });

        // The models installed in Ollama (read in background: Ollama may be slow to answer)
        String model = properties.getStringProperty(IntegrationService.OLLAMA_MODEL);
        ollamaModelChoice.setValue(model == null || model.isBlank() ? OllamaClient.DEFAULT_CHAT_MODEL : model);
        ollamaModelChoice.valueProperty().addListener((obs, old, value) -> {
            if (value == null) return;
            properties.putProperty(IntegrationService.OLLAMA_MODEL, value);
            properties.storeProperties();
        });
        Main.current().map(Main::getIntegrationService).ifPresent(service -> {
            Thread list = new Thread(() -> {
                java.util.List<String> models = service.getOllama().models();
                Platform.runLater(() -> {
                    String chosen = ollamaModelChoice.getValue();
                    models.removeIf(name -> name.startsWith(OllamaClient.EMBEDDING_MODEL));
                    ollamaModelChoice.getItems().setAll(models);
                    ollamaModelChoice.setValue(chosen);
                    if (models.isEmpty() && aiEngineChoice.getValue().equals(ENGINE_LOCAL))
                        claudeStatus.setText("Ollama non risponde su 127.0.0.1:11434: avvialo (ollama serve) per usare il modello locale.");
                });
            }, "ollama-models");
            list.setDaemon(true);
            list.start();
        });
        updateAiRows();

        webhookPortSpinner.setValueFactory(new SpinnerValueFactory.IntegerSpinnerValueFactory(1024, 65535,
                properties.getIntPropertyOr(Main.WEBHOOK_PORT, IntegrationService.DEFAULT_WEBHOOK_PORT)));
        webhookPortSpinner.valueProperty().addListener((obs, oldPort, port) -> {
            properties.putProperty(Main.WEBHOOK_PORT, Integer.toString(port));
            properties.storeProperties();
            Main.current().map(Main::getIntegrationService).ifPresent(IntegrationService::refreshWebhook);
        });
    }

    @FXML
    public void onCheckScrapingBeeKey() {
        String key = scrapingBeeKeyField.getText() == null ? "" : scrapingBeeKeyField.getText().strip();
        properties.putProperty(Main.SCRAPINGBEE_KEY, key);
        properties.storeProperties();
        if (key.isEmpty()) {
            scrapingBeeStatus.setText("Chiave rimossa.");
            return;
        }
        scrapingBeeStatus.setText("Verifica in corso...");
        checkKeyButton.setDisable(true);
        Thread check = new Thread(() -> {
            String message;
            try {
                message = new IntegrationContext(() -> key).checkScrapingBeeKey(key);
                Main.current().map(Main::getIntegrationService).ifPresent(IntegrationService::onScrapingBeeKeyChanged);
            } catch (Exception e) {
                message = "Salvata, ma non verificata: " + e.getMessage();
            }
            String result = message;
            Platform.runLater(() -> {
                scrapingBeeStatus.setText(result);
                checkKeyButton.setDisable(false);
            });
        }, "scrapingbee-check");
        check.setDaemon(true);
        check.start();
    }

    private static final String ENGINE_LOCAL = "Modello locale (Ollama, gratis)";
    private static final String ENGINE_CLAUDE = "Claude (a pagamento)";
    private static final String ENGINE_OFF = "Spenta: solo parole chiave";

    private void updateAiRows() {
        boolean local = ENGINE_LOCAL.equals(aiEngineChoice.getValue());
        boolean claude = ENGINE_CLAUDE.equals(aiEngineChoice.getValue());
        ollamaRow.setVisible(local);
        ollamaRow.setManaged(local);
        claudeRow.setVisible(claude);
        claudeRow.setManaged(claude);
        checkClaudeButton.setDisable(ENGINE_OFF.equals(aiEngineChoice.getValue()));
        claudeStatus.setText(local ? "Il modello gira su questo computer: nessun costo, nessun dato inviato fuori."
                : claude ? "Ogni notizia costa una frazione di centesimo sul tuo credito Anthropic."
                : "Senza IA: restano i filtri a parole chiave, anche per notizie vecchie.");
    }

    @FXML
    public void onCheckClaudeKey() {
        String key = claudeKeyField.getText() == null ? "" : claudeKeyField.getText().strip();
        properties.putProperty(Main.CLAUDE_KEY, key);
        properties.storeProperties();
        Optional<IntegrationService> service = Main.current().map(Main::getIntegrationService);
        if (service.isEmpty() || service.get().judge() == null) return;
        Judge judge = service.get().judge();
        claudeStatus.setText("Chiedo a " + judge.describe() + " di valutare una notizia di prova... (il modello locale può impiegare un minuto)");
        checkClaudeButton.setDisable(true);
        Thread check = new Thread(() -> {
            String message;
            try {
                message = StrikeJudge.check(judge);
            } catch (Exception e) {
                message = "La prova non è riuscita: " + e.getMessage();
            }
            String result = message;
            Platform.runLater(() -> {
                claudeStatus.setText(result);
                checkClaudeButton.setDisable(false);
            });
        }, "ai-check");
        check.setDaemon(true);
        check.start();
    }

    @FXML
    public void onToggleLauncher() {
        try {
            if (DesktopIntegration.isLauncherInstalled()) DesktopIntegration.removeLauncher();
            else DesktopIntegration.installLauncher();
        } catch (Exception e) {
            Dialogs.error(getStage(), "Operazione non riuscita", String.valueOf(e.getMessage()));
        }
        updateLauncherRow();
    }

    @FXML
    public void onTestNotification() {
        appController.onTestNotification();
    }

    @FXML
    public void onOpenDataFolder() {
        DesktopIntegration.open(AppPaths.dataDir());
    }

    @FXML
    public void onClose() {
        settings.getScene().getWindow().hide();
    }

}
