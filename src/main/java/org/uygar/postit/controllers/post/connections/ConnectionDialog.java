package org.uygar.postit.controllers.post.connections;

import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import org.uygar.postit.Main;
import org.uygar.postit.controllers.application.utils.Dialogs;
import org.uygar.postit.data.database.DataMiner;
import org.uygar.postit.integrations.*;
import org.uygar.postit.post.properties.Colore;

import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Future;

/**
 * Connects a service to a post (or changes it): the form is built from the fields the
 * chosen service declares, followed by the filters and the look of the created post-its.
 */
public final class ConnectionDialog {

    private ConnectionDialog() {
    }

    public static void create(Window owner, int postId, DataMiner miner, Runnable onSaved) {
        ChoiceDialog<ConnectionType> choose = new ChoiceDialog<>(ConnectionType.GOOGLE_NEWS, ConnectionType.values());
        choose.initOwner(owner);
        choose.setTitle("Collega un servizio");
        choose.setHeaderText("Quale servizio vuoi collegare a questo post?");
        Label description = new Label(ConnectionType.GOOGLE_NEWS.description);
        description.setWrapText(true);
        description.getStyleClass().add("muted");
        choose.selectedItemProperty().addListener((obs, old, type) -> description.setText(type.description));
        choose.getDialogPane().setContent(new VBox(10, choose.getDialogPane().getContent(), description));
        Dialogs.style(choose.getDialogPane());
        Optional<ConnectionType> type = choose.showAndWait();
        if (type.isEmpty()) return;

        Connection connection = new Connection();
        connection.postId = postId;
        connection.type = type.get();
        connection.name = type.get().label;
        connection.intervalMinutes = type.get() == ConnectionType.WEB_PAGE ? 120 : 30;
        connection.config.put(Connection.MAX_AGE_DAYS, "14");
        connection.config.put(Connection.NOTIFY, "true");
        if (type.get() == ConnectionType.WEBHOOK) {
            // The secret part of the address: only who knows it can send post-its
            byte[] token = new byte[16];
            new SecureRandom().nextBytes(token);
            StringBuilder hex = new StringBuilder();
            for (byte b : token) hex.append(String.format("%02x", b));
            connection.config.put("token", hex.toString());
        }
        edit(owner, connection, miner, onSaved);
    }

    public static void edit(Window owner, Connection connection, DataMiner miner, Runnable onSaved) {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle(connection.id < 0 ? "Collega un servizio" : "Modifica il servizio");
        dialog.setHeaderText(connection.type.label + (connection.id < 0 ? "" : ": " + connection.name));

        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(8);
        grid.setPadding(new Insets(6, 0, 0, 0));
        int row = 0;

        TextField name = new TextField(connection.name);
        grid.addRow(row++, new Label("Nome"), name);

        // Fields declared by the service
        Map<String, Control> fields = new HashMap<>();
        for (ConnectionType.Field field : connection.type.fields) {
            Control control;
            String value = connection.get(field.key, field.defaultValue);
            switch (field.kind) {
                case CHECK:
                    CheckBox check = new CheckBox(field.label);
                    check.setSelected(Boolean.parseBoolean(value));
                    control = check;
                    grid.add(check, 1, row++);
                    break;
                case CHOICE:
                    ComboBox<String> choice = new ComboBox<>();
                    choice.getItems().setAll(field.choices);
                    choice.setValue(value);
                    control = choice;
                    grid.addRow(row++, new Label(field.label), choice);
                    break;
                default:
                    TextField text = new TextField(value);
                    text.setPromptText(field.prompt);
                    control = text;
                    grid.addRow(row++, new Label(field.label + (field.required ? " *" : "")), text);
            }
            fields.put(field.key, control);
        }

        // Filters and look, the same for every service
        Separator separator = new Separator();
        grid.add(separator, 0, row++, 2, 1);
        TextField keywords = new TextField(connection.get(Connection.KEYWORDS));
        keywords.setPromptText("es. streik, grève, sciopero (vuoto = tutto)");
        grid.addRow(row++, new Label("Solo se contiene"), keywords);
        TextField required = new TextField(connection.get(Connection.REQUIRED));
        required.setPromptText("es. bern, berne, berna (facoltativo)");
        grid.addRow(row++, new Label("E anche una di"), required);
        TextField exclude = new TextField(connection.get(Connection.EXCLUDE));
        exclude.setPromptText("parole da escludere (facoltativo)");
        grid.addRow(row++, new Label("Escludi"), exclude);

        Spinner<Integer> maxAge = new Spinner<>(0, 365, connection.getInt(Connection.MAX_AGE_DAYS, 14));
        maxAge.setEditable(true);
        grid.addRow(row++, new Label("Ignora più vecchi di (giorni)"), maxAge);
        Spinner<Integer> interval = new Spinner<>(5, 1440, connection.intervalMinutes, 5);
        interval.setEditable(true);
        interval.setDisable(!connection.type.isPulled());
        grid.addRow(row++, new Label("Controlla ogni (minuti)"), interval);

        ComboBox<Colore> color = new ComboBox<>();
        color.getItems().setAll(Colore.values());
        try {
            color.setValue(Colore.valueOf(connection.get(Connection.COLOR, "GIALLO")));
        } catch (IllegalArgumentException e) {
            color.setValue(Colore.GIALLO);
        }
        grid.addRow(row++, new Label("Colore dei post-it"), color);
        Spinner<Integer> priority = new Spinner<>(1, 10, connection.getInt(Connection.PRIORITY, 5));
        priority.setEditable(true);
        grid.addRow(row++, new Label("Priorità"), priority);
        CheckBox aiJudge = new CheckBox("Fai verificare dall'IA se è davvero uno sciopero di oggi o dei prossimi giorni, e quanto è grande");
        aiJudge.setSelected(connection.isOn(Pipeline.AI_JUDGE, false));
        aiJudge.setWrapText(true);
        grid.add(aiJudge, 1, row++);
        CheckBox notify = new CheckBox("Notifica ogni nuovo post-it");
        notify.setSelected(connection.isOn(Connection.NOTIFY, true));
        grid.add(notify, 1, row++);

        grid.getChildren().stream().filter(node -> node instanceof TextField || node instanceof ComboBox)
                .forEach(node -> GridPane.setHgrow(node, Priority.ALWAYS));
        grid.getChildren().stream().filter(node -> node instanceof Control)
                .forEach(node -> ((Control) node).setMaxWidth(Double.MAX_VALUE));

        ScrollPane scroll = new ScrollPane(new VBox(10, description(connection.type), grid));
        scroll.setFitToWidth(true);
        scroll.setPrefViewportHeight(Math.min(560, 240 + row * 34));
        scroll.getStyleClass().add("plain-scroll");
        dialog.getDialogPane().setContent(scroll);
        dialog.getDialogPane().setPrefWidth(620);

        ButtonType previewButton = new ButtonType("Anteprima", ButtonBar.ButtonData.LEFT);
        ButtonType save = new ButtonType(connection.id < 0 ? "Collega" : "Salva", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().setAll(previewButton, ButtonType.CANCEL, save);
        Dialogs.style(dialog.getDialogPane());

        Runnable readForm = () -> {
            connection.name = name.getText().isBlank() ? connection.type.label : name.getText().strip();
            fields.forEach((key, control) -> {
                if (control instanceof CheckBox) connection.config.put(key, Boolean.toString(((CheckBox) control).isSelected()));
                else if (control instanceof ComboBox) connection.config.put(key, String.valueOf(((ComboBox<?>) control).getValue()));
                else connection.config.put(key, ((TextField) control).getText().strip());
            });
            connection.config.put(Connection.KEYWORDS, keywords.getText().strip());
            connection.config.put(Connection.REQUIRED, required.getText().strip());
            connection.config.put(Connection.EXCLUDE, exclude.getText().strip());
            connection.config.put(Connection.MAX_AGE_DAYS, String.valueOf(maxAge.getValue()));
            connection.config.put(Connection.COLOR, color.getValue().name());
            connection.config.put(Connection.PRIORITY, String.valueOf(priority.getValue()));
            connection.config.put(Connection.NOTIFY, Boolean.toString(notify.isSelected()));
            connection.config.put(Pipeline.AI_JUDGE, Boolean.toString(aiJudge.isSelected()));
            connection.intervalMinutes = interval.getValue();
        };

        // "Anteprima" must not close the dialog
        Button preview = (Button) dialog.getDialogPane().lookupButton(previewButton);
        preview.setDisable(!connection.type.isPulled());
        preview.addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            event.consume();
            readForm.run();
            if (missingRequired(connection) == null) showPreview(dialog.getDialogPane().getScene().getWindow(), connection);
        });
        Button saveButton = (Button) dialog.getDialogPane().lookupButton(save);
        saveButton.addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            readForm.run();
            String missing = missingRequired(connection);
            if (missing != null) {
                event.consume();
                Dialogs.error(dialog.getDialogPane().getScene().getWindow(), "Manca un campo", "Compila \"" + missing + "\".");
            }
        });

        Optional<ButtonType> result = dialog.showAndWait();
        if (result.isEmpty() || result.get() != save) return;
        boolean isNew = connection.id < 0;
        ConnectionStore.save(miner, connection);
        Main.current().map(Main::getIntegrationService).ifPresent(service -> {
            service.refreshWebhook();
            if (connection.type.isPulled() && connection.enabled) service.runNow(connection.id);
        });
        onSaved.run();
        if (isNew && connection.type == ConnectionType.WEBHOOK)
            Dialogs.info(owner, "Webhook pronto", "Trovi l'indirizzo segreto e un esempio con curl nella scheda \"Fonti\".");
    }

    private static Node description(ConnectionType type) {
        Label description = new Label(type.description);
        description.setWrapText(true);
        description.getStyleClass().add("muted");
        return description;
    }

    private static String missingRequired(Connection connection) {
        for (ConnectionType.Field field : connection.type.fields)
            if (field.required && connection.get(field.key).isBlank()) return field.label;
        return null;
    }

    /** Runs the service without importing and shows what it would create. */
    public static void showPreview(Window owner, Connection connection) {
        Optional<IntegrationService> service = Main.current().map(Main::getIntegrationService);
        if (service.isEmpty()) return;
        Alert alert = Dialogs.build(Alert.AlertType.INFORMATION, owner, "Anteprima", connection.name, "Sto interrogando il servizio...");
        ListView<String> items = new ListView<>();
        items.setPrefHeight(320);
        Label summary = new Label("Sto interrogando il servizio...");
        summary.setWrapText(true);
        alert.getDialogPane().setContent(new VBox(10, summary, items));
        alert.getDialogPane().setPrefWidth(680);

        Future<Pipeline.Result> future = service.get().preview(connection);
        Thread wait = new Thread(() -> {
            String text;
            java.util.List<String> lines = new java.util.ArrayList<>();
            try {
                Pipeline.Result result = future.get();
                text = result.fetched + " elementi trovati · " + result.filteredOut + " esclusi dai filtri · "
                        + result.duplicates + " già presenti"
                        + (result.verdicts.values().stream().anyMatch(java.util.Objects::nonNull)
                            ? " · " + result.rejectedByAi + " scartati da Claude" : "")
                        + (result.judgeError != null ? " · Claude non raggiungibile (" + result.judgeError + ")" : "")
                        + (result.past > 0 ? " · " + result.past + " già passati" : "")
                        + (result.merged > 0 ? " · " + result.merged + " già noti" : "")
                        + " · " + result.accepted.size() + " diventerebbero post-it:";
                // What Claude said about every candidate: ✓ kept, ✗ discarded
                result.verdicts.forEach((item, verdict) -> lines.add(
                        (verdict == null ? "•  " : result.accepted.contains(item) ? "✓  "
                                : result.mergedInto.containsKey(item) ? "=  " : "✗  ")
                                + item.title
                                + (verdict == null ? "" : "   — " + org.uygar.postit.integrations.ai.Verdict.describe(verdict))
                                + (result.mergedInto.containsKey(item) ? " (già noto: " + result.mergedInto.get(item) + ")" : "")
                                + (item.published == null ? "" : "   (" + item.published.toLocalDate() + ")")));
                if (lines.isEmpty()) lines.add("Nessun elemento nuovo: prova a cambiare i filtri.");
            } catch (Exception e) {
                Throwable cause = e.getCause() == null ? e : e.getCause();
                text = "Errore: " + cause.getMessage();
            }
            String message = text;
            Platform.runLater(() -> {
                summary.setText(message);
                items.getItems().setAll(lines);
            });
        }, "preview");
        wait.setDaemon(true);
        wait.start();
        alert.showAndWait();
    }

}
