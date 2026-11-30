package org.uygar.postit.post.viewers.post_it.post_it_viewer;

import javafx.animation.PauseTransition;
import javafx.beans.InvalidationListener;
import javafx.beans.Observable;
import javafx.collections.ListChangeListener;
import javafx.css.PseudoClass;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.OverrunStyle;
import javafx.scene.control.Tooltip;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.util.Duration;
import org.uygar.postit.data.database.DataMiner;
import org.uygar.postit.data.query_utils.QueryUtils;
import org.uygar.postit.post.PostIt;
import org.uygar.postit.post.attachments.WebLink;
import org.uygar.postit.post.properties.Reminder;
import org.uygar.postit.post.viewers.links.LinkIcons;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * A post-it on the board, shown either as a small sheet of paper in the color of the
 * note (cards) or as one compact line (list). The same labels are moved between the
 * two layouts, so switching is instant and everything stays bound to the post-it.
 */
public class PostItViewer extends StackPane {

    public static final double CARD_WIDTH = 214;
    public static final double CARD_HEIGHT = 150;
    public static final double ROW_HEIGHT = 40;
    private static final int MAX_LINK_ICONS = 4;

    private static final PseudoClass DONE = PseudoClass.getPseudoClass("done");
    private static final PseudoClass EXPIRED = PseudoClass.getPseudoClass("expired");
    private static final PseudoClass SOON = PseudoClass.getPseudoClass("soon");
    private static final PseudoClass DARK = PseudoClass.getPseudoClass("dark");
    private static final PseudoClass FLASH = PseudoClass.getPseudoClass("flash");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ITALIAN);
    private static final DateTimeFormatter FULL = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy 'alle' HH:mm", Locale.ITALIAN);

    private final PostIt postIt;
    private boolean rowMode;

    private final HBox linkBar = new HBox(3);
    private final Label state = new Label();
    private final Button documentButton = new Button("Apri");
    private final Button doneButton = new Button();
    private final Label title = new Label();
    private final Label text = new Label();
    private final Label deadline = new Label();
    private final Label priority = new Label();
    private final Label documentBadge = new Label("Doc");
    private final Label attachmentsBadge = new Label();
    private final Label markupBadge = new Label();
    /** On cards there is little room: document, files and annotations in one pill. */
    private final Label cardMeta = new Label();
    private final Region colorMark = new Region();

    private Region container;

    public PostItViewer(PostIt postIt) {
        this(postIt, false);
    }

    public PostItViewer(PostIt postIt, boolean rowMode) {
        this.postIt = postIt;
        this.rowMode = rowMode;
        this.setId("post_it");
        initControls();
        layoutForMode();
        bindToPostIt();
        refresh();
    }

    // ------------------------------------------------------------------ layout

    private void initControls() {
        linkBar.setAlignment(Pos.CENTER_LEFT);
        linkBar.getStyleClass().add("note-links");
        linkBar.setMinWidth(Region.USE_PREF_SIZE);
        state.getStyleClass().add("note-state");
        state.setMinWidth(Region.USE_PREF_SIZE);

        documentButton.getStyleClass().add("note-open");
        documentButton.setFocusTraversable(false);
        documentButton.setTooltip(new Tooltip("Apri come documento: testo, documento, allegati e link"));
        documentButton.setMinWidth(Region.USE_PREF_SIZE);
        doneButton.getStyleClass().add("note-check");
        doneButton.setFocusTraversable(false);
        doneButton.setMinSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        // A click on the buttons must not also open the editor of the note
        documentButton.addEventHandler(MouseEvent.MOUSE_CLICKED, MouseEvent::consume);
        doneButton.addEventHandler(MouseEvent.MOUSE_CLICKED, MouseEvent::consume);

        title.getStyleClass().add("note-title");
        title.setTextOverrun(OverrunStyle.ELLIPSIS);
        title.setMinWidth(0);

        text.getStyleClass().add("note-text");
        text.setTextOverrun(OverrunStyle.ELLIPSIS);
        text.setAlignment(Pos.TOP_LEFT);
        text.setMinSize(0, 0);

        deadline.getStyleClass().addAll("note-pill", "note-deadline");
        deadline.setMinWidth(Region.USE_PREF_SIZE);
        priority.getStyleClass().addAll("note-pill", "note-priority");
        priority.setMinWidth(Region.USE_PREF_SIZE);
        documentBadge.getStyleClass().addAll("note-pill", "note-meta");
        documentBadge.setTooltip(new Tooltip("Questo post-it ha un documento"));
        documentBadge.setMinWidth(Region.USE_PREF_SIZE);
        attachmentsBadge.getStyleClass().addAll("note-pill", "note-meta");
        attachmentsBadge.setMinWidth(Region.USE_PREF_SIZE);
        markupBadge.getStyleClass().addAll("note-pill", "note-meta", "note-markup");
        markupBadge.setMinWidth(Region.USE_PREF_SIZE);
        cardMeta.getStyleClass().addAll("note-pill", "note-meta");
        cardMeta.setMinWidth(0);
        cardMeta.setTextOverrun(OverrunStyle.ELLIPSIS);
        colorMark.getStyleClass().add("note-color-mark");
        colorMark.setMinSize(5, 22);
        colorMark.setMaxSize(5, 22);
        for (Node node : new Node[]{state, documentBadge, attachmentsBadge, markupBadge, cardMeta, text, linkBar})
            node.managedProperty().bind(node.visibleProperty());
    }

    public boolean isRowMode() {
        return rowMode;
    }

    /** Cards (false) or one compact line per post-it (true). */
    public void setRowMode(boolean rowMode) {
        if (this.rowMode == rowMode) return;
        this.rowMode = rowMode;
        layoutForMode();
        refresh();
    }

    private void layoutForMode() {
        getChildren().clear();
        documentButton.visibleProperty().unbind();
        if (rowMode) buildRow();
        else buildCard();
    }

    private void buildCard() {
        title.setMinWidth(0);
        text.setPrefWidth(Region.USE_COMPUTED_SIZE);
        title.setWrapText(true);
        title.setMaxHeight(40);             // two lines
        title.setMinHeight(Region.USE_PREF_SIZE);
        title.setMaxWidth(Double.MAX_VALUE);
        text.setWrapText(true);
        text.setMaxHeight(Double.MAX_VALUE);
        text.setMaxWidth(Double.MAX_VALUE);
        VBox.setVgrow(text, Priority.ALWAYS);

        Region headerSpacer = new Region();
        HBox.setHgrow(headerSpacer, Priority.ALWAYS);
        HBox header = new HBox(4, linkBar, headerSpacer, state);
        header.setAlignment(Pos.CENTER_LEFT);
        header.setMinHeight(18);
        header.managedProperty().bind(header.visibleProperty());
        header.visibleProperty().bind(linkBar.visibleProperty().or(state.visibleProperty()));

        Region footerSpacer = new Region();
        HBox.setHgrow(footerSpacer, Priority.ALWAYS);
        HBox footer = new HBox(4, deadline, footerSpacer, cardMeta, priority);
        footer.setAlignment(Pos.CENTER_LEFT);
        footer.getStyleClass().add("note-footer");

        VBox card = new VBox(header, title, text, footer);
        card.getStyleClass().add("note-card");
        card.setMinSize(CARD_WIDTH, CARD_HEIGHT);
        card.setPrefSize(CARD_WIDTH, CARD_HEIGHT);
        card.setMaxSize(CARD_WIDTH, CARD_HEIGHT);
        container = card;

        // Quick actions float in the top right corner on hover, without moving the content
        doneButton.getStyleClass().remove("row-check");
        HBox actions = new HBox(4, doneButton, documentButton);
        actions.getStyleClass().add("note-actions");
        actions.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        actions.visibleProperty().bind(hoverProperty());
        StackPane.setAlignment(actions, Pos.TOP_RIGHT);
        StackPane.setMargin(actions, new Insets(7, 8, 0, 0));
        getChildren().addAll(card, actions);
    }

    private void buildRow() {
        title.setWrapText(false);
        title.setMaxHeight(Region.USE_PREF_SIZE);
        title.setMinHeight(Region.USE_PREF_SIZE);
        title.setMaxWidth(340);
        title.setMinWidth(70);
        text.setWrapText(false);
        text.setMaxHeight(Region.USE_PREF_SIZE);
        text.setMaxWidth(Double.MAX_VALUE);
        // The preview only takes the room left: the title and the pills come first
        text.setPrefWidth(30);
        HBox.setHgrow(text, Priority.ALWAYS);
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.SOMETIMES);

        if (!doneButton.getStyleClass().contains("row-check")) doneButton.getStyleClass().add("row-check");
        documentButton.visibleProperty().bind(hoverProperty());
        HBox row = new HBox(8, colorMark, doneButton, title, text, spacer, linkBar, state, documentBadge,
                attachmentsBadge, markupBadge, deadline, priority, documentButton);
        row.setAlignment(Pos.CENTER_LEFT);
        row.getStyleClass().add("note-row");
        row.setMinHeight(ROW_HEIGHT);
        row.setPrefHeight(ROW_HEIGHT);
        row.setMaxHeight(ROW_HEIGHT);
        container = row;
        getChildren().add(row);
    }

    private void bindToPostIt() {
        InvalidationListener update = (Observable o) -> refresh();
        postIt.titoloProperty().addListener(update);
        postIt.testoProperty().addListener(update);
        postIt.coloreProperty().addListener(update);
        postIt.fattoProperty().addListener(update);
        postIt.dataScadenzaProperty().addListener(update);
        postIt.priorityProperty().addListener(update);
        postIt.reminderProperty().addListener(update);
        postIt.attachmentCountProperty().addListener(update);
        postIt.hasDocumentProperty().addListener(update);
        postIt.markupCountProperty().addListener(update);
        postIt.getLinks().addListener((ListChangeListener<WebLink>) change -> refreshLinks());
        refreshLinks();
    }

    // ------------------------------------------------------------------ content

    private void refresh() {
        LocalDateTime now = LocalDateTime.now();
        boolean done = postIt.isFatto();
        boolean expired = !done && postIt.getDataScadenza() != null && postIt.getDataScadenza().isBefore(now);
        boolean soon = !done && !expired && postIt.getDataScadenza() != null && postIt.getDataScadenza().isBefore(now.plusHours(24));

        // Paper in the color of the note; notes with light ink (blue, purple...) are "dark"
        Color paper = postIt.getColore().postItColor;
        if (rowMode) {
            container.setStyle("");
            colorMark.setStyle("-fx-background-color: " + postIt.getColore().getPostItColorWebFormat() + ";");
        } else {
            container.setStyle("-fx-background-color: " + postIt.getColore().getPostItColorWebFormat() + ";"
                    + "-note-ink: " + postIt.getColore().getPostItTextColorWebFormat() + ";");
        }
        container.pseudoClassStateChanged(DARK, !rowMode
                && (paper.getBrightness() < 0.75 || postIt.getColore().postItTextColor.getBrightness() > 0.8));
        container.pseudoClassStateChanged(DONE, done);
        container.pseudoClassStateChanged(EXPIRED, expired);

        String titleText = postIt.getTitolo() == null || postIt.getTitolo().isBlank() ? "Senza titolo" : postIt.getTitolo();
        title.setText(titleText);
        String body = postIt.getTesto() == null ? "" : postIt.getTesto().strip();
        text.setText(rowMode ? body.replaceAll("\\s+", " ") : body);
        text.setVisible(!body.isEmpty() || rowMode);

        doneButton.setText(done ? "✓" : rowMode ? "" : "✓");
        doneButton.pseudoClassStateChanged(DONE, done);
        doneButton.setTooltip(new Tooltip(done ? "Segna come da fare" : "Segna come fatto"));

        state.setText(done ? "✓ Fatto" : expired ? "Scaduto" : "");
        state.setVisible(!rowMode && (done || expired));
        state.pseudoClassStateChanged(DONE, done);
        state.pseudoClassStateChanged(EXPIRED, expired);

        deadline.setText(describeDeadline(postIt.getDataScadenza(), now, done));
        // Documents have no deadline (see PostItGridViewer.NO_DEADLINE)
        deadline.setVisible(postIt.getDataScadenza() == null || postIt.getDataScadenza().getYear() < 2999);
        deadline.pseudoClassStateChanged(EXPIRED, expired);
        deadline.pseudoClassStateChanged(SOON, soon);
        deadline.setTooltip(new Tooltip(postIt.getDataScadenza() == null ? "Nessuna scadenza"
                : "Scadenza: " + postIt.getDataScadenza().format(FULL)
                + "\nPromemoria: " + Reminder.fromMinutes(postIt.getReminder()).toString().toLowerCase()));

        int level = postIt.getPriority();
        priority.setText(level > 0 ? "P" + level : "–");
        priority.getStyleClass().removeAll("priority-high", "priority-mid", "priority-low");
        priority.getStyleClass().add(level >= 8 ? "priority-high" : level >= 5 ? "priority-mid" : "priority-low");
        priority.setTooltip(new Tooltip("Priorità " + level + " su 10"));

        documentBadge.setVisible(postIt.hasDocument());
        int files = postIt.getAttachmentCount();
        attachmentsBadge.setText(files == 1 ? "1 file" : files + " file");
        attachmentsBadge.setVisible(files > 0);
        attachmentsBadge.setTooltip(new Tooltip(files == 1 ? "1 allegato" : files + " allegati"));
        int marks = postIt.getMarkupCount();
        markupBadge.setText("✎ " + marks);
        markupBadge.setVisible(marks > 0);
        markupBadge.setTooltip(new Tooltip(marks == 1 ? "1 annotazione nei PDF" : marks + " annotazioni nei PDF (evidenziazioni, note, disegni)"));
        java.util.List<String> meta = new java.util.ArrayList<>();
        if (postIt.hasDocument()) meta.add("Doc");
        if (files > 0) meta.add(files + " file");
        if (marks > 0) meta.add("✎ " + marks);
        cardMeta.setText(String.join(" · ", meta));
        cardMeta.setVisible(!meta.isEmpty());
        cardMeta.setTooltip(new Tooltip((postIt.hasDocument() ? "Ha un documento\n" : "")
                + (files > 0 ? (files == 1 ? "1 allegato" : files + " allegati") + "\n" : "")
                + (marks > 0 ? marks + " annotazioni nei PDF" : "")));

        Tooltip.install(this, new Tooltip(titleText + (body.isEmpty() ? "" : "\n\n" + abbreviate(body, 400))
                + "\n\nClic: apri il documento  ·  Clic destro: " + (done ? "segna da fare" : "segna come fatto")));
    }

    private void refreshLinks() {
        linkBar.getChildren().clear();
        postIt.getLinks().stream().limit(MAX_LINK_ICONS)
                .forEach(link -> linkBar.getChildren().add(LinkIcons.icon(link, 17)));
        int hidden = postIt.getLinks().size() - MAX_LINK_ICONS;
        if (hidden > 0) {
            Label more = new Label("+" + hidden);
            more.getStyleClass().add("link-more");
            linkBar.getChildren().add(more);
        }
        linkBar.setVisible(!postIt.getLinks().isEmpty());
        refresh();
    }

    /** "Oggi 14:30", "Domani 09:00", "Ieri 18:00", "30 set 12:41". */
    static String describeDeadline(LocalDateTime deadline, LocalDateTime now, boolean done) {
        if (deadline == null) return "Nessuna scadenza";
        LocalDate day = deadline.toLocalDate();
        String when;
        if (day.equals(now.toLocalDate())) when = "Oggi " + deadline.format(TIME);
        else if (day.equals(now.toLocalDate().plusDays(1))) when = "Domani " + deadline.format(TIME);
        else if (day.equals(now.toLocalDate().minusDays(1))) when = "Ieri " + deadline.format(TIME);
        else if (day.getYear() == now.getYear()) when = deadline.format(DAY) + " " + deadline.format(TIME);
        else when = deadline.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ITALIAN));
        return when;
    }

    private static String abbreviate(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max - 3) + "...";
    }

    /** Briefly highlights the post-it (e.g. when opened from the list of deadlines). */
    public void flash() {
        container.pseudoClassStateChanged(FLASH, true);
        PauseTransition pause = new PauseTransition(Duration.seconds(1.8));
        pause.setOnFinished(e -> container.pseudoClassStateChanged(FLASH, false));
        pause.play();
    }

    // ------------------------------------------------------------------ API used by the board

    public void changePostItAspectBasedOnStateAndSaveToDatabase(DataMiner miner) {
        postIt.setFatto(!postIt.isFatto());
        QueryUtils.setDoneStateOfPostItInDatabase(miner, postIt);
    }

    public Button getDocumentButton() {
        return documentButton;
    }

    public Button getDoneButton() {
        return doneButton;
    }

    /** The node that reacts to clicks (opens the editor). */
    public Node getMainGraphic() {
        return this;
    }

    public PostIt getPostIt() {
        return postIt;
    }

}
