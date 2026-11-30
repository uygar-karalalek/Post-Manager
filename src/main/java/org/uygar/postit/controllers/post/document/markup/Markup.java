package org.uygar.postit.controllers.post.document.markup;

import javafx.scene.paint.Color;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * One annotation made on a PDF: a highlight, a drawing, a note... Immutable: every change
 * creates a new one, which keeps undo simple.
 * <p>
 * Coordinates are "page points": PDF units, with the origin in the top left corner of the
 * page as it is shown (rotation applied). {@link PdfGeometry} converts them to PDF space.
 */
public final class Markup {

    public enum Type {
        HIGHLIGHT("Evidenziato"), UNDERLINE("Sottolineato"), STRIKEOUT("Barrato"),
        INK("Disegno"), NOTE("Nota"), BOX("Riquadro"), ARROW("Freccia");

        public final String label;

        Type(String label) {
            this.label = label;
        }

        public boolean isTextMarkup() {
            return this == HIGHLIGHT || this == UNDERLINE || this == STRIKEOUT;
        }
    }

    /** Size of the icon of a note, in page points. */
    public static final double NOTE_SIZE = 20;

    public final String id;
    public final Type type;
    public final int page;
    public final Color color;
    /** Text markups: one rectangle per line {x, y, w, h}. Box and note: one rectangle. */
    public final List<double[]> rects;
    /** Ink: the strokes, each a list of points {x, y}. Arrow: one stroke of two points (from, to). */
    public final List<List<double[]>> strokes;
    /** The text under a highlight, underline or strike-out. */
    public final String text;
    /** The comment written by the user (the text of a note). */
    public final String comment;
    public final LocalDateTime created;

    public Markup(String id, Type type, int page, Color color, List<double[]> rects, List<List<double[]>> strokes,
                  String text, String comment, LocalDateTime created) {
        this.id = id == null ? UUID.randomUUID().toString() : id;
        this.type = type;
        this.page = page;
        this.color = color;
        this.rects = rects == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(rects));
        this.strokes = strokes == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(strokes));
        this.text = text == null ? "" : text;
        this.comment = comment == null ? "" : comment;
        this.created = created == null ? LocalDateTime.now() : created;
    }

    public static Markup create(Type type, int page, Color color, List<double[]> rects, List<List<double[]>> strokes,
                                String text, String comment) {
        return new Markup(null, type, page, color, rects, strokes, text, comment, null);
    }

    public Markup withColor(Color newColor) {
        return new Markup(id, type, page, newColor, rects, strokes, text, comment, created);
    }

    public Markup withComment(String newComment) {
        return new Markup(id, type, page, color, rects, strokes, text, newComment, created);
    }

    /** The bounding box {x, y, w, h}, in page points. */
    public double[] bounds() {
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (double[] r : rects) {
            minX = Math.min(minX, r[0]);
            minY = Math.min(minY, r[1]);
            maxX = Math.max(maxX, r[0] + r[2]);
            maxY = Math.max(maxY, r[1] + r[3]);
        }
        for (List<double[]> stroke : strokes)
            for (double[] p : stroke) {
                minX = Math.min(minX, p[0]);
                minY = Math.min(minY, p[1]);
                maxX = Math.max(maxX, p[0]);
                maxY = Math.max(maxY, p[1]);
            }
        if (minX == Double.MAX_VALUE) return new double[]{0, 0, 0, 0};
        return new double[]{minX, minY, maxX - minX, maxY - minY};
    }

    /** What the list of annotations shows: the text, the comment or the kind of mark. */
    public String excerpt() {
        String main = !text.isBlank() ? "«" + text.strip() + "»" : comment.isBlank() ? type.label : comment.strip();
        if (!text.isBlank() && !comment.isBlank()) main += " — " + comment.strip();
        return main.replaceAll("\\s+", " ");
    }

}
