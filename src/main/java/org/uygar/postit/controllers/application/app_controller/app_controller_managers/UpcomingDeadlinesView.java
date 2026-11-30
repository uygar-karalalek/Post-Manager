package org.uygar.postit.controllers.application.app_controller.app_controller_managers;

import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Circle;
import javafx.util.Duration;
import org.uygar.postit.data.database.DataMiner;
import org.uygar.postit.post.properties.Colore;
import org.uygar.postit.post.properties.Reminder;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * The "Prossime scadenze" card of the main window: the next deadlines of
 * the unfinished post-its of every post, plus the ones expired recently.
 */
public class UpcomingDeadlinesView {

    private static final int LIMIT = 15;
    private static final int SHOW_EXPIRED_FOR_DAYS = 3;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.ITALIAN);

    private final VBox container;
    private final DataMiner dataMiner;
    private final BiConsumer<Integer, Integer> openPostIt;

    public UpcomingDeadlinesView(VBox container, DataMiner dataMiner, BiConsumer<Integer, Integer> openPostIt) {
        this.container = container;
        this.dataMiner = dataMiner;
        this.openPostIt = openPostIt;
        refresh();

        // Relative times ("tra 5 min") must stay correct while the window is open
        Timeline timeline = new Timeline(new KeyFrame(Duration.seconds(30), e -> refresh()));
        timeline.setCycleCount(Timeline.INDEFINITE);
        timeline.play();
    }

    public void refresh() {
        LocalDateTime now = LocalDateTime.now();
        List<Map<String, String>> rows = dataMiner.queryRows(
                "SELECT pi.id, pi.title, pi.endDate, pi.colore, pi.reminder, p.id AS postId, p.name AS postName " +
                        "FROM postit pi JOIN post p ON pi.postId = p.id " +
                        "WHERE (pi.done IS NULL OR pi.done <> 'true') AND pi.endDate >= ? " +
                        "ORDER BY pi.endDate LIMIT " + LIMIT,
                now.minusDays(SHOW_EXPIRED_FOR_DAYS).toString());

        container.getChildren().clear();
        if (rows.isEmpty()) {
            Label empty = new Label("Nessuna scadenza in arrivo.");
            empty.getStyleClass().add("empty-state");
            empty.setWrapText(true);
            container.getChildren().add(empty);
            return;
        }
        rows.forEach(row -> container.getChildren().add(buildRow(row, now)));
    }

    private HBox buildRow(Map<String, String> row, LocalDateTime now) {
        LocalDateTime deadline = LocalDateTime.parse(row.get("endDate"));
        boolean expired = deadline.isBefore(now);
        boolean soon = !expired && deadline.isBefore(now.plusHours(24));

        Circle dot = new Circle(5, colorOf(row.get("colore")));
        dot.getStyleClass().add("deadline-dot");

        Label title = new Label(row.get("title") == null || row.get("title").isBlank() ? "(senza titolo)" : row.get("title"));
        title.getStyleClass().add("deadline-title");
        Label subtitle = new Label(row.get("postName") + " · " + formatDay(deadline, now));
        subtitle.getStyleClass().add("deadline-subtitle");
        VBox texts = new VBox(1, title, subtitle);
        HBox.setHgrow(texts, Priority.ALWAYS);
        texts.setMinWidth(0);

        Label when = new Label(expired ? "scaduto" : relative(now, deadline));
        when.getStyleClass().add("deadline-when");
        when.setMinWidth(Region.USE_PREF_SIZE);
        if (expired) when.getStyleClass().add("expired");
        else if (soon) when.getStyleClass().add("soon");

        HBox box = new HBox(8, dot, texts, when);
        box.setAlignment(Pos.CENTER_LEFT);
        box.getStyleClass().add("deadline-row");

        int reminder = parseInt(row.get("reminder"), 0);
        Tooltip.install(box, new Tooltip("Promemoria: " + Reminder.fromMinutes(reminder).toString().toLowerCase()
                + "\nClicca per vederlo nel suo post"));

        int postId = parseInt(row.get("postId"), -1);
        int postItId = parseInt(row.get("id"), -1);
        box.setOnMouseClicked(e -> openPostIt.accept(postId, postItId));
        return box;
    }

    private static javafx.scene.paint.Color colorOf(String colore) {
        try {
            return Colore.valueOf(colore).postItColor;
        } catch (Exception e) {
            return Colore.GIALLO.postItColor;
        }
    }

    private static int parseInt(String value, int orValue) {
        try {
            return Integer.parseInt(value);
        } catch (Exception e) {
            return orValue;
        }
    }

    private static String formatDay(LocalDateTime deadline, LocalDateTime now) {
        LocalDate day = deadline.toLocalDate();
        if (day.equals(now.toLocalDate())) return "oggi " + deadline.format(TIME);
        if (day.equals(now.toLocalDate().plusDays(1))) return "domani " + deadline.format(TIME);
        if (day.equals(now.toLocalDate().minusDays(1))) return "ieri " + deadline.format(TIME);
        return deadline.format(DAY) + " " + deadline.format(TIME);
    }

    private static String relative(LocalDateTime now, LocalDateTime deadline) {
        long minutes = java.time.Duration.between(now, deadline).toMinutes();
        if (minutes < 1) return "ora";
        if (minutes < 60) return "tra " + minutes + " min";
        long hours = minutes / 60;
        if (hours < 24) return "tra " + hours + " h";
        long days = hours / 24;
        return "tra " + days + " g";
    }

}
