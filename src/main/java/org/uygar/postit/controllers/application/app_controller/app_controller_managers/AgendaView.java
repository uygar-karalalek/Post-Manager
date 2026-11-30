package org.uygar.postit.controllers.application.app_controller.app_controller_managers;

import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.OverrunStyle;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tooltip;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import org.uygar.postit.data.database.DataMiner;
import org.uygar.postit.data.query_utils.QueryUtils;
import org.uygar.postit.post.properties.Colore;
import org.uygar.postit.post.viewers.post_it.PostItActions;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Everything that is still to do, of every post, by day: expired, today, tomorrow, this week, later.
 * One place to go through the day without opening each post.
 */
public class AgendaView extends VBox {

    /** What the agenda asks the main window to do. */
    public interface Actions {
        void open(int postId, int postItId);

        /** A post-it was changed from here: the post showing it must read it again. */
        void changed(int postId);
    }

    private static final int DAYS_AHEAD = 30;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ITALIAN);

    private final DataMiner dataMiner;
    private final Actions actions;
    private final VBox sections = new VBox(18);
    private final Label summary = new Label();

    public AgendaView(DataMiner dataMiner, Actions actions) {
        this.dataMiner = dataMiner;
        this.actions = actions;
        getStyleClass().add("agenda");

        Label avatar = new Label("✓");
        avatar.getStyleClass().addAll("post-header-avatar", "agenda-avatar");
        Label title = new Label("Agenda");
        title.getStyleClass().add("post-header-title");
        summary.getStyleClass().add("muted");
        VBox titles = new VBox(1, title, summary);
        HBox header = new HBox(12, avatar, titles);
        header.setAlignment(Pos.CENTER_LEFT);
        header.getStyleClass().add("post-header");
        header.setStyle("-fx-padding: 14 20 14 20;");

        sections.getStyleClass().add("agenda-sections");
        ScrollPane scroll = new ScrollPane(sections);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.getStyleClass().add("board-scroll");
        VBox.setVgrow(scroll, Priority.ALWAYS);
        getChildren().addAll(header, scroll);
        refresh();
    }

    /** How many post-its are expired or due today (the badge of the agenda in the sidebar). */
    public static int[] dueCounts(DataMiner dataMiner) {
        LocalDateTime now = LocalDateTime.now();
        List<Map<String, String>> rows = dataMiner.queryRows(
                "SELECT SUM(CASE WHEN endDate < ? THEN 1 ELSE 0 END) AS expired, " +
                        "SUM(CASE WHEN endDate >= ? AND endDate < ? THEN 1 ELSE 0 END) AS today " +
                        "FROM postit WHERE (done IS NULL OR done <> 'true')",
                now.toString(), now.toString(), now.toLocalDate().plusDays(1).atStartOfDay().toString());
        if (rows.isEmpty()) return new int[]{0, 0};
        return new int[]{parse(rows.get(0).get("expired")), parse(rows.get(0).get("today"))};
    }

    public void refresh() {
        LocalDateTime now = LocalDateTime.now();
        LocalDate today = now.toLocalDate();
        List<Map<String, String>> rows = dataMiner.queryRows(
                "SELECT pi.id, pi.title, pi.text, pi.endDate, pi.colore, pi.priority, pi.creationDate, " +
                        "p.id AS postId, p.name AS postName FROM postit pi JOIN post p ON pi.postId = p.id " +
                        "WHERE (pi.done IS NULL OR pi.done <> 'true') AND pi.endDate < ? ORDER BY pi.endDate",
                today.plusDays(DAYS_AHEAD + 1).atStartOfDay().toString());

        Map<String, List<Map<String, String>>> groups = new LinkedHashMap<>();
        for (String name : new String[]{"Scaduti", "Oggi", "Domani", "Prossimi 7 giorni", "Più avanti"})
            groups.put(name, new ArrayList<>());
        for (Map<String, String> row : rows) {
            LocalDateTime due;
            try {
                due = LocalDateTime.parse(row.get("endDate"));
            } catch (Exception e) {
                continue;
            }
            LocalDate day = due.toLocalDate();
            String group = due.isBefore(now) ? "Scaduti" : day.equals(today) ? "Oggi"
                    : day.equals(today.plusDays(1)) ? "Domani" : day.isBefore(today.plusDays(8)) ? "Prossimi 7 giorni" : "Più avanti";
            groups.get(group).add(row);
        }

        int expired = groups.get("Scaduti").size();
        int dueToday = groups.get("Oggi").size();
        summary.setText(rows.isEmpty() ? "Niente da fare nei prossimi " + DAYS_AHEAD + " giorni"
                : (expired > 0 ? expired + " scaduti · " : "") + dueToday + " per oggi · " + rows.size()
                + " nei prossimi " + DAYS_AHEAD + " giorni");

        sections.getChildren().clear();
        groups.forEach((name, list) -> {
            if (list.isEmpty()) return;
            Label heading = new Label(name.toUpperCase(Locale.ROOT) + "   " + list.size());
            heading.getStyleClass().addAll("section-label", "agenda-heading");
            if (name.equals("Scaduti")) heading.getStyleClass().add("agenda-heading-danger");
            VBox group = new VBox(6, heading);
            list.forEach(row -> group.getChildren().add(buildRow(row, now)));
            sections.getChildren().add(group);
        });
        if (sections.getChildren().isEmpty()) {
            Label empty = new Label("Niente in scadenza.\nI post-it con una data nei prossimi " + DAYS_AHEAD
                    + " giorni compaiono qui, da tutti i post.");
            empty.getStyleClass().add("board-placeholder");
            empty.setWrapText(true);
            sections.getChildren().add(empty);
        }
    }

    private HBox buildRow(Map<String, String> row, LocalDateTime now) {
        int id = parse(row.get("id"));
        int postId = parse(row.get("postId"));
        LocalDateTime due = LocalDateTime.parse(row.get("endDate"));
        boolean expired = due.isBefore(now);

        Region mark = new Region();
        mark.getStyleClass().add("note-color-mark");
        mark.setMinSize(5, 22);
        mark.setMaxSize(5, 22);
        mark.setStyle("-fx-background-color: " + colorOf(row.get("colore")) + ";");

        Button check = new Button();
        check.getStyleClass().addAll("note-check", "row-check");
        check.setFocusTraversable(false);
        check.setTooltip(new Tooltip("Segna come fatto"));
        check.setOnAction(e -> {
            QueryUtils.setDoneStateOfPostItById(dataMiner, id, true);
            actions.changed(postId);
        });

        String titleText = row.get("title") == null || row.get("title").isBlank() ? "Senza titolo" : row.get("title");
        Label title = new Label(titleText);
        title.getStyleClass().add("note-title");
        title.setMinWidth(70);
        title.setMaxWidth(360);
        title.setTextOverrun(OverrunStyle.ELLIPSIS);

        String body = row.get("text") == null ? "" : row.get("text").replaceAll("\\s+", " ").strip();
        Label text = new Label(body);
        text.getStyleClass().add("note-text");
        text.setMinWidth(0);
        text.setPrefWidth(30);
        text.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(text, Priority.ALWAYS);

        Label post = new Label(row.get("postName"));
        post.getStyleClass().add("agenda-post");
        post.setMinWidth(Region.USE_PREF_SIZE);
        post.setStyle("-fx-border-color: " + org.uygar.postit.post.viewers.post.post_button.PostButton.colorOf(
                new org.uygar.postit.post.Post(postId, row.get("postName"))) + ";");

        Label when = new Label(describe(due, now));
        when.getStyleClass().addAll("note-pill", "note-deadline");
        when.setMinWidth(Region.USE_PREF_SIZE);
        if (expired) when.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("expired"), true);
        else if (due.isBefore(now.plusHours(24)))
            when.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("soon"), true);

        int level = parse(row.get("priority"));
        Label priority = new Label(level > 0 ? "P" + level : "–");
        priority.getStyleClass().addAll("note-pill", "note-priority", level >= 8 ? "priority-high" : level >= 5 ? "priority-mid" : "priority-low");
        priority.setMinWidth(Region.USE_PREF_SIZE);

        Button tomorrow = new Button("→ domani");
        tomorrow.getStyleClass().add("note-open");
        tomorrow.setFocusTraversable(false);
        tomorrow.setTooltip(new Tooltip("Posticipa a domani alle 9"));
        tomorrow.setOnAction(e -> postpone(id, postId, PostItActions.tomorrowMorning()));

        HBox box = new HBox(8, mark, check, title, text, post, when, priority, tomorrow);
        tomorrow.visibleProperty().bind(box.hoverProperty());
        box.setAlignment(Pos.CENTER_LEFT);
        box.getStyleClass().add("note-row");
        box.setMinHeight(40);
        box.setPrefHeight(40);
        box.setMaxHeight(40);
        if (expired) box.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("expired"), true);
        Tooltip.install(box, new Tooltip(titleText + (body.isEmpty() ? "" : "\n\n" + (body.length() > 300 ? body.substring(0, 297) + "..." : body))
                + "\n\nClic: apri nel suo post  ·  Clic destro: posticipa"));

        box.setOnMouseClicked(e -> {
            if (e.getButton() == MouseButton.PRIMARY) actions.open(postId, id);
        });
        ContextMenu menu = new ContextMenu(
                item("Apri nel suo post", () -> actions.open(postId, id)),
                item("✓  Segna come fatto", () -> {
                    QueryUtils.setDoneStateOfPostItById(dataMiner, id, true);
                    actions.changed(postId);
                }),
                new javafx.scene.control.SeparatorMenuItem(),
                item("Tra un'ora", () -> postpone(id, postId, PostItActions.inOneHour())),
                item("Stasera alle 18", () -> postpone(id, postId, PostItActions.thisEvening())),
                item("Domani alle 9", () -> postpone(id, postId, PostItActions.tomorrowMorning())),
                item("Lunedì alle 9", () -> postpone(id, postId, PostItActions.nextMonday())),
                item("Tra una settimana", () -> postpone(id, postId, PostItActions.nextWeek(due))));
        box.setOnContextMenuRequested(e -> {
            menu.show(box, e.getScreenX(), e.getScreenY());
            e.consume();
        });
        return box;
    }

    // A new deadline re-arms the reminder
    private void postpone(int id, int postId, LocalDateTime due) {
        dataMiner.tryExecuteUpdate("UPDATE postit SET endDate = ?, reminderSent = NULL WHERE id = ?", due.toString(), id);
        actions.changed(postId);
    }

    private static MenuItem item(String label, Runnable action) {
        MenuItem item = new MenuItem(label);
        item.setOnAction(e -> action.run());
        return item;
    }

    private static String describe(LocalDateTime due, LocalDateTime now) {
        LocalDate day = due.toLocalDate();
        if (day.equals(now.toLocalDate())) return "oggi " + due.format(TIME);
        if (day.equals(now.toLocalDate().plusDays(1))) return "domani " + due.format(TIME);
        if (day.equals(now.toLocalDate().minusDays(1))) return "ieri " + due.format(TIME);
        return due.format(DAY) + " " + due.format(TIME);
    }

    private static String colorOf(String colore) {
        try {
            return Colore.valueOf(colore).getPostItColorWebFormat();
        } catch (Exception e) {
            return Colore.GIALLO.getPostItColorWebFormat();
        }
    }

    private static int parse(String value) {
        try {
            return Integer.parseInt(value);
        } catch (Exception e) {
            return 0;
        }
    }

}
