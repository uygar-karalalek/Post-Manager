package org.uygar.postit.post.viewers.post_it;

import javafx.scene.control.ContextMenu;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.shape.Rectangle;
import org.uygar.postit.controllers.application.app_controller.AppController;
import org.uygar.postit.controllers.post.PostController;
import org.uygar.postit.post.Post;
import org.uygar.postit.post.PostIt;
import org.uygar.postit.post.properties.Colore;
import org.uygar.postit.post.viewers.post.post_button.PostButton;
import org.uygar.postit.post.viewers.post_it.post_it_viewer.PostItViewer;

import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.Locale;

/**
 * The right-click menu of a post-it: everything that can be changed without opening it.
 */
public final class PostItActions {

    private PostItActions() {
    }

    public static LocalDateTime tomorrowMorning() {
        return LocalDateTime.now().toLocalDate().plusDays(1).atTime(9, 0);
    }

    public static LocalDateTime inOneHour() {
        return LocalDateTime.now().plusHours(1).truncatedTo(ChronoUnit.MINUTES);
    }

    public static LocalDateTime thisEvening() {
        LocalDateTime evening = LocalDateTime.now().toLocalDate().atTime(18, 0);
        return evening.isAfter(LocalDateTime.now()) ? evening : evening.plusDays(1);
    }

    public static LocalDateTime nextMonday() {
        return LocalDateTime.now().toLocalDate().with(TemporalAdjusters.next(DayOfWeek.MONDAY)).atTime(9, 0);
    }

    /** The same deadline a week later (or a week from now, if it is already past). */
    public static LocalDateTime nextWeek(LocalDateTime due) {
        LocalDateTime base = due == null || due.isBefore(LocalDateTime.now())
                ? LocalDateTime.now().toLocalDate().atTime(due == null ? LocalTime.of(9, 0) : due.toLocalTime()) : due;
        return base.plusWeeks(1);
    }

    public static ContextMenu menu(PostItGridViewer grid, PostItViewer viewer) {
        PostIt postIt = viewer.getPostIt();

        MenuItem done = new MenuItem((postIt.isFatto() ? "Segna come da fare" : "✓  Segna come fatto") + "   (Spazio)");
        done.setOnAction(e -> grid.toggleDone(viewer));

        // Documents first: the old post-it card (color, deadline, reminder) only on request
        MenuItem edit = new MenuItem("Apri il documento   (Invio)");
        edit.setOnAction(e -> grid.openDocumentEditor(postIt));

        MenuItem document = new MenuItem("Anteprima e allegati   (D)");
        document.setOnAction(e -> grid.openAsDocument(postIt));

        MenuItem properties = new MenuItem("Proprietà (colore, scadenza, promemoria)...   (F2)");
        properties.setOnAction(e -> PostController.openPostItController(viewer, grid));

        // The PDFs of the post-it, to read and annotate
        Menu annotate = new Menu("Annota PDF");
        if (postIt.getAttachmentCount() > 0)
            for (org.uygar.postit.post.attachments.Attachment attachment : org.uygar.postit.post.attachments.AttachmentStore
                    .list(grid.getPostItOrganizer().getDataMiner(), postIt.getDataCreazione().toString())) {
                if (!attachment.isPdf()) continue;
                MenuItem item = new MenuItem(attachment.getName());
                item.setOnAction(e -> grid.openAsDocument(postIt, attachment));
                annotate.getItems().add(item);
            }

        Menu postpone = new Menu("Posticipa");
        postpone.getItems().addAll(
                postponeItem(grid, postIt, "Tra un'ora", inOneHour()),
                postponeItem(grid, postIt, "Stasera alle 18", thisEvening()),
                postponeItem(grid, postIt, "Domani alle 9  (T)", tomorrowMorning()),
                postponeItem(grid, postIt, "Lunedì alle 9", nextMonday()),
                postponeItem(grid, postIt, "Tra una settimana", nextWeek(postIt.getDataScadenza())));

        Menu priority = new Menu("Priorità");
        int[] levels = {10, 8, 5, 2};
        String[] names = {"Urgente (10)", "Alta (8)", "Media (5)", "Bassa (2)"};
        for (int i = 0; i < levels.length; i++) {
            int level = levels[i];
            MenuItem item = new MenuItem((postIt.getPriority() == level ? "● " : "") + names[i]);
            item.setOnAction(e -> {
                postIt.setPriority(level);
                grid.save(postIt);
            });
            priority.getItems().add(item);
        }

        Menu color = new Menu("Colore");
        for (Colore colore : Colore.values()) {
            Rectangle swatch = new Rectangle(14, 14, colore.postItColor);
            swatch.setArcWidth(5);
            swatch.setArcHeight(5);
            swatch.setStroke(javafx.scene.paint.Color.rgb(0, 0, 0, 0.25));
            String name = colore.name().toLowerCase(Locale.ROOT).replace('_', ' ');
            MenuItem item = new MenuItem((postIt.getColore() == colore ? "● " : "") + Character.toUpperCase(name.charAt(0))
                    + name.substring(1), swatch);
            item.setOnAction(e -> {
                postIt.setColore(colore);
                grid.save(postIt);
            });
            color.getItems().add(item);
        }

        Menu move = new Menu("Sposta in");
        AppController.current().ifPresent(app -> {
            for (Post post : app.postOrganizer.getPostList()) {
                if (post.getId() == postIt.getPostFatherId()) continue;
                javafx.scene.control.Label avatar = new javafx.scene.control.Label(
                        post.getName().isBlank() ? "?" : post.getName().substring(0, 1).toUpperCase(Locale.ROOT));
                avatar.setStyle("-fx-background-color: " + PostButton.colorOf(post) + "; -fx-text-fill: white; "
                        + "-fx-background-radius: 4; -fx-padding: 0 4 0 4; -fx-font-size: 10px; -fx-font-weight: bold;");
                MenuItem item = new MenuItem(post.getName(), avatar);
                item.setOnAction(e -> grid.moveTo(postIt, post));
                move.getItems().add(item);
            }
        });
        move.setDisable(move.getItems().isEmpty());

        MenuItem duplicate = new MenuItem("Duplica");
        duplicate.setOnAction(e -> grid.duplicate(postIt));

        MenuItem delete = new MenuItem("Elimina...   (Canc)");
        delete.setOnAction(e -> grid.delete(postIt));
        delete.getStyleClass().add("danger-item");

        MenuItem attachPdf = new MenuItem("Allega e annota un PDF...");
        attachPdf.setOnAction(e -> grid.attachAndAnnotatePdf(postIt));

        ContextMenu menu = new ContextMenu(edit, document, properties, done);
        if (!annotate.getItems().isEmpty()) {
            // One PDF: a direct item; more: a submenu
            if (annotate.getItems().size() == 1) {
                MenuItem only = annotate.getItems().get(0);
                only.setText("Annota il PDF \"" + only.getText() + "\"");
                annotate.getItems().clear();
                menu.getItems().add(only);
            } else menu.getItems().add(annotate);
        }
        menu.getItems().add(attachPdf);
        menu.getItems().addAll(new SeparatorMenuItem(), postpone, priority, color, move, duplicate,
                new SeparatorMenuItem(), delete);
        return menu;
    }

    private static MenuItem postponeItem(PostItGridViewer grid, PostIt postIt, String label, LocalDateTime due) {
        MenuItem item = new MenuItem(label + "   ·  " + org.uygar.postit.post.quick.QuickAdd.describeDay(due, LocalDateTime.now()));
        item.setOnAction(e -> grid.postpone(postIt, due));
        return item;
    }

}
