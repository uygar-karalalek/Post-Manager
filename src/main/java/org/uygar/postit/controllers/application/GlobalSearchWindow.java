package org.uygar.postit.controllers.application;

import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.image.Image;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;
import org.uygar.postit.data.database.DataMiner;
import org.uygar.postit.post.search.DocumentSearch;
import org.uygar.postit.system.ThemeRegistry;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * "Cerca in tutti i post" (Ctrl+Shift+F): any word or phrase in the titles, texts and whole documents of every post.
 * A result opens its document with the word already searched in it. Only reads the database.
 */
public final class GlobalSearchWindow {

    /** Opens the post-it of a result and searches the query in its document. */
    public interface Opener {
        void open(int postId, int postItId, String query);
    }

    private static GlobalSearchWindow open;

    private final Stage stage = new Stage();
    private final TextField field = new TextField();
    private final ListView<DocumentSearch.Hit> results = new ListView<>();
    private final Label status = new Label();
    private final DataMiner miner;
    private final Opener opener;
    private final AtomicLong generation = new AtomicLong();
    private final PauseTransition pause = new PauseTransition(Duration.millis(220));

    public static void show(Window owner, DataMiner miner, Opener opener, String query) {
        if (open == null) open = new GlobalSearchWindow(owner, miner, opener);
        open.stage.show();
        open.stage.toFront();
        if (query != null && !query.isBlank()) open.field.setText(query.strip());
        open.field.requestFocus();
        open.field.selectAll();
    }

    private GlobalSearchWindow(Window owner, DataMiner miner, Opener opener) {
        this.miner = miner;
        this.opener = opener;

        Label title = new Label("Cerca in tutti i post");
        title.getStyleClass().add("toolbar-title");
        field.setPromptText("Una parola o una frase: titoli, testi e documenti interi di tutti i post");
        field.getStyleClass().add("search-field");
        HBox.setHgrow(field, Priority.ALWAYS);
        status.getStyleClass().add("muted");
        status.setWrapText(true);

        results.setPlaceholder(new Label("Scrivi sopra: i risultati appaiono mentre scrivi."));
        results.setCellFactory(list -> new ListCell<>() {
            @Override
            protected void updateItem(DocumentSearch.Hit hit, boolean empty) {
                super.updateItem(hit, empty);
                if (empty || hit == null) {
                    setGraphic(null);
                    setText(null);
                    return;
                }
                Label name = new Label(hit.title().isBlank() ? "(senza titolo)" : hit.title());
                name.setStyle("-fx-font-weight: bold;");
                Label where = new Label(hit.post() + (hit.count() > 1 ? "  ·  " + hit.count() + " volte" : ""));
                where.getStyleClass().add("muted");
                HBox head = new HBox(10, name, where);
                head.setAlignment(Pos.BASELINE_LEFT);
                Label snippet = new Label(hit.snippet());
                snippet.setWrapText(true);
                snippet.setMinWidth(0);
                snippet.prefWidthProperty().bind(list.widthProperty().subtract(48));
                snippet.maxWidthProperty().bind(list.widthProperty().subtract(48));
                VBox box = new VBox(2, head, snippet);
                box.setPadding(new Insets(4, 2, 4, 2));
                setText(null);
                setGraphic(box);
            }
        });
        VBox.setVgrow(results, Priority.ALWAYS);

        field.textProperty().addListener((obs, old, text) -> {
            pause.setOnFinished(e -> search(text));
            pause.playFromStart();
        });
        field.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.DOWN && !results.getItems().isEmpty()) {
                results.requestFocus();
                results.getSelectionModel().selectFirst();
                event.consume();
            } else if (event.getCode() == KeyCode.ENTER) {
                if (!results.getItems().isEmpty()) openHit(results.getItems().get(0));
                event.consume();
            } else if (event.getCode() == KeyCode.ESCAPE) {
                stage.hide();
                event.consume();
            }
        });
        results.setOnKeyPressed(event -> {
            DocumentSearch.Hit hit = results.getSelectionModel().getSelectedItem();
            if (event.getCode() == KeyCode.ENTER && hit != null) {
                openHit(hit);
                event.consume();
            } else if (event.getCode() == KeyCode.ESCAPE) {
                field.requestFocus();
                event.consume();
            }
        });
        results.setOnMouseClicked(event -> {
            DocumentSearch.Hit hit = results.getSelectionModel().getSelectedItem();
            if (event.getButton() == MouseButton.PRIMARY && event.getClickCount() == 2 && hit != null) openHit(hit);
        });

        Label hint = new Label("Invio o doppio clic: apre il documento e ci cerca la parola  ·  ↓ per scorrere i risultati  ·  Esc chiude");
        hint.getStyleClass().add("muted");
        VBox root = new VBox(10, title, field, status, results, hint);
        root.setPadding(new Insets(14));
        root.getStyleClass().add("window-root");
        ThemeRegistry.apply(root);
        stage.setScene(new Scene(root, 760, 620));
        stage.setTitle("Cerca in tutti i post - Post Manager");
        stage.getIcons().addAll(new Image("org/uygar/images/app_icon_64.png"), new Image("org/uygar/images/app_icon_32.png"));
        if (owner != null) stage.initOwner(owner);
    }

    /** In the background: the first search reads every document once (then only the changed ones). */
    private void search(String query) {
        long mine = generation.incrementAndGet();
        if (DocumentSearch.words(query).isEmpty()) {
            results.getItems().clear();
            status.setText("");
            return;
        }
        status.setText("Cerco…");
        Thread worker = new Thread(() -> {
            List<DocumentSearch.Hit> hits;
            String error = null;
            try {
                hits = DocumentSearch.searchAll(miner, query, 300);
            } catch (RuntimeException e) {
                hits = List.of();
                error = e.getMessage();
            }
            List<DocumentSearch.Hit> found = hits;
            String failed = error;
            Platform.runLater(() -> {
                if (generation.get() != mine) return;   // a newer search is on its way
                results.getItems().setAll(found);
                status.setText(failed != null ? "Errore nella ricerca: " + failed
                        : found.isEmpty() ? "Nessun documento contiene " + (DocumentSearch.words(query).size() > 1 ? "tutte queste parole." : "questa parola.")
                        : found.size() + (found.size() == 1 ? " documento trovato" : " documenti trovati")
                        + (found.size() >= 300 ? " (i primi 300)" : "") + ".");
            });
        }, "cerca-ovunque");
        worker.setDaemon(true);
        worker.start();
    }

    private void openHit(DocumentSearch.Hit hit) {
        opener.open(hit.postId(), hit.postItId(), field.getText().strip());
    }
}
