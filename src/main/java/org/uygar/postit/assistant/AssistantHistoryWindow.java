package org.uygar.postit.assistant;

import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;
import org.uygar.postit.system.ThemeRegistry;

import java.util.List;
import java.util.function.Consumer;

/**
 * Cronologia dell'Assistente (Ctrl+H): every past request with its answers, searchable by any word of the request,
 * the text or the answers. Opening one shows it again in the assistant, as it was: the model is not asked again.
 */
final class AssistantHistoryWindow {

    private static AssistantHistoryWindow open;

    private final Stage stage = new Stage();
    private final TextField field = new TextField();
    private final ListView<AssistantHistory.Entry> results = new ListView<>();
    private final Label status = new Label();
    private final Consumer<AssistantHistory.Entry> opener;
    private final PauseTransition pause = new PauseTransition(Duration.millis(180));
    private volatile List<AssistantHistory.Entry> all = List.of();

    static void show(Window owner, Consumer<AssistantHistory.Entry> opener) {
        if (open == null) open = new AssistantHistoryWindow(owner, opener);
        open.reload();
        open.stage.show();
        open.stage.toFront();
        open.field.requestFocus();
        open.field.selectAll();
    }

    private AssistantHistoryWindow(Window owner, Consumer<AssistantHistory.Entry> opener) {
        this.opener = opener;

        Label title = new Label("Cronologia dell'Assistente");
        title.getStyleClass().add("toolbar-title");
        field.setPromptText("Cerca una parola nelle richieste, nei testi e nelle risposte");
        field.getStyleClass().add("search-field");
        status.getStyleClass().add("muted");
        status.setWrapText(true);

        results.setPlaceholder(new Label("Ancora nessuna richiesta: le domande all'Assistente compaiono qui."));
        results.setCellFactory(list -> new ListCell<>() {
            @Override
            protected void updateItem(AssistantHistory.Entry e, boolean empty) {
                super.updateItem(e, empty);
                if (empty || e == null) {
                    setGraphic(null);
                    setText(null);
                    return;
                }
                Label request = new Label(e.headline());
                request.setStyle("-fx-font-weight: bold;");
                request.setWrapText(true);
                Label where = new Label(e.when + "  ·  " + e.taskValue().label
                        + (e.engine == null || e.engine.isBlank() ? "" : "  ·  " + e.engine)
                        + ("telefono".equals(e.from) ? "  ·  dal telefono" : "")
                        + (e.note == null || e.note.isBlank() ? "" : "  ·  " + e.note));
                where.getStyleClass().add("muted");
                Label preview = new Label(e.preview());
                preview.setWrapText(true);
                for (Label l : List.of(request, where, preview)) {
                    l.setMinWidth(0);
                    l.prefWidthProperty().bind(list.widthProperty().subtract(48));
                    l.maxWidthProperty().bind(list.widthProperty().subtract(48));
                }
                VBox box = new VBox(2, request, where, preview);
                box.setPadding(new Insets(4, 2, 4, 2));
                setText(null);
                setGraphic(box);
            }
        });
        VBox.setVgrow(results, Priority.ALWAYS);

        field.textProperty().addListener((obs, old, text) -> {
            pause.setOnFinished(e -> filter());
            pause.playFromStart();
        });
        field.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.DOWN && !results.getItems().isEmpty()) {
                results.requestFocus();
                results.getSelectionModel().selectFirst();
                event.consume();
            } else if (event.getCode() == KeyCode.ENTER) {
                if (!results.getItems().isEmpty()) openEntry(results.getItems().get(0));
                event.consume();
            } else if (event.getCode() == KeyCode.ESCAPE) {
                stage.hide();
                event.consume();
            }
        });
        results.setOnKeyPressed(event -> {
            AssistantHistory.Entry e = results.getSelectionModel().getSelectedItem();
            if (event.getCode() == KeyCode.ENTER && e != null) {
                openEntry(e);
                event.consume();
            } else if (event.getCode() == KeyCode.DELETE && e != null) {
                delete(e);
                event.consume();
            } else if (event.getCode() == KeyCode.ESCAPE) {
                field.requestFocus();
                event.consume();
            }
        });
        results.setOnMouseClicked(event -> {
            AssistantHistory.Entry e = results.getSelectionModel().getSelectedItem();
            if (event.getButton() == MouseButton.PRIMARY && event.getClickCount() == 2 && e != null) openEntry(e);
        });

        Button openButton = new Button("Apri");
        openButton.setOnAction(e -> {
            AssistantHistory.Entry chosen = results.getSelectionModel().getSelectedItem();
            if (chosen == null && !results.getItems().isEmpty()) chosen = results.getItems().get(0);
            if (chosen != null) openEntry(chosen);
        });
        Button deleteButton = new Button("Elimina");
        deleteButton.setOnAction(e -> {
            AssistantHistory.Entry chosen = results.getSelectionModel().getSelectedItem();
            if (chosen == null) status.setText("Scegli prima la richiesta da eliminare.");
            else delete(chosen);
        });
        Label hint = new Label("Invio o doppio clic: la riapre nell'Assistente, senza richiederla al modello  ·  Canc elimina  ·  Esc chiude");
        hint.getStyleClass().add("muted");
        hint.setWrapText(true);
        HBox.setHgrow(hint, Priority.ALWAYS);
        openButton.setMinWidth(Region.USE_PREF_SIZE);
        deleteButton.setMinWidth(Region.USE_PREF_SIZE);
        HBox bottom = new HBox(10, openButton, deleteButton, hint);
        bottom.setAlignment(Pos.CENTER_LEFT);

        VBox root = new VBox(10, title, field, status, results, bottom);
        root.setPadding(new Insets(14));
        root.getStyleClass().add("window-root");
        ThemeRegistry.apply(root);
        stage.setScene(new Scene(root, 780, 640));
        stage.setTitle("Cronologia dell'Assistente - Post Manager");
        stage.getIcons().addAll(new Image("org/uygar/images/app_icon_64.png"), new Image("org/uygar/images/app_icon_32.png"));
        if (owner != null) stage.initOwner(owner);

        // a new answer (also from the phone) appears at once while the window is open
        AssistantHistory.onAdded(e -> Platform.runLater(() -> {
            if (stage.isShowing()) reload();
        }));
    }

    private void reload() {
        Thread load = new Thread(() -> {
            List<AssistantHistory.Entry> entries = AssistantHistory.all();
            Platform.runLater(() -> {
                all = entries;
                filter();
            });
        }, "assistente-cronologia");
        load.setDaemon(true);
        load.start();
    }

    private void filter() {
        String query = field.getText();
        List<AssistantHistory.Entry> found = AssistantHistory.search(all, query);
        results.getItems().setAll(found);
        boolean searching = query != null && !query.isBlank();
        status.setText(all.isEmpty() ? ""
                : searching ? (found.isEmpty() ? "Nessuna richiesta contiene queste parole." : found.size() + " di " + all.size() + " richieste.")
                : all.size() + (all.size() == 1 ? " richiesta, la più recente in alto." : " richieste, le più recenti in alto."));
    }

    private void openEntry(AssistantHistory.Entry e) {
        opener.accept(e);
    }

    private void delete(AssistantHistory.Entry e) {
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION,
                "Eliminare dalla cronologia questa richiesta e le sue risposte?\n\n" + e.headline(),
                ButtonType.CANCEL, ButtonType.OK);
        confirm.initOwner(stage);
        confirm.setHeaderText(null);
        confirm.setTitle("Elimina dalla cronologia");
        if (confirm.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) return;
        try {
            AssistantHistory.delete(e.id);
            status.setText("Eliminata.");
            reload();
        } catch (Exception ex) {
            status.setText("Non riesco a eliminarla: " + ex.getMessage());
        }
    }
}
