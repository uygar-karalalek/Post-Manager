package org.uygar.postit.controllers.post.document.markup;

import javafx.scene.paint.Color;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNumber;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.pdmodel.interactive.annotation.*;
import org.uygar.postit.system.AppPaths;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.List;

/**
 * Reads and writes the annotations made in Post Manager as standard PDF annotations, so
 * every PDF viewer shows them. Annotations made with other programs are left untouched.
 */
public final class PdfMarkupIO {

    /** Our annotations are recognized by their name (/NM). */
    public static final String PREFIX = "postmanager-";
    private static final COSName TEXT_KEY = COSName.getPDFName("PostManagerText");
    private static final float STROKE = 2f;

    private PdfMarkupIO() {
    }

    public static boolean isOurs(PDAnnotation annotation) {
        String name = annotation.getAnnotationName();
        return name != null && name.startsWith(PREFIX);
    }

    // ------------------------------------------------------------------ read

    public static List<Markup> load(PDDocument document) {
        List<Markup> markups = new ArrayList<>();
        for (int pageIndex = 0; pageIndex < document.getNumberOfPages(); pageIndex++) {
            PDPage page = document.getPage(pageIndex);
            PdfGeometry geometry = new PdfGeometry(page);
            List<PDAnnotation> annotations;
            try {
                annotations = page.getAnnotations();
            } catch (IOException e) {
                continue;
            }
            for (PDAnnotation annotation : annotations) {
                if (!isOurs(annotation)) continue;
                try {
                    Markup markup = read(annotation, pageIndex, geometry);
                    if (markup != null) markups.add(markup);
                } catch (RuntimeException ignored) {
                    // A damaged annotation is skipped, the others are still shown
                }
            }
        }
        return markups;
    }

    private static Markup read(PDAnnotation annotation, int page, PdfGeometry geometry) {
        String id = annotation.getAnnotationName().substring(PREFIX.length());
        Color color = toFx(annotation.getColor());
        String comment = annotation.getContents();
        LocalDateTime created = null;
        String subtype = annotation.getSubtype();
        List<double[]> rects = new ArrayList<>();
        List<List<double[]>> strokes = new ArrayList<>();
        Markup.Type type;

        if (annotation instanceof PDAnnotationTextMarkup) {
            PDAnnotationTextMarkup markup = (PDAnnotationTextMarkup) annotation;
            type = PDAnnotationTextMarkup.SUB_TYPE_UNDERLINE.equals(subtype) ? Markup.Type.UNDERLINE
                    : PDAnnotationTextMarkup.SUB_TYPE_STRIKEOUT.equals(subtype) ? Markup.Type.STRIKEOUT : Markup.Type.HIGHLIGHT;
            float[] quads = markup.getQuadPoints();
            if (quads != null)
                for (int i = 0; i + 7 < quads.length; i += 8) {
                    double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
                    for (int j = 0; j < 8; j += 2) {
                        double[] p = geometry.toDisplay(quads[i + j], quads[i + j + 1]);
                        minX = Math.min(minX, p[0]);
                        minY = Math.min(minY, p[1]);
                        maxX = Math.max(maxX, p[0]);
                        maxY = Math.max(maxY, p[1]);
                    }
                    rects.add(new double[]{minX, minY, maxX - minX, maxY - minY});
                }
            String text = annotation.getCOSObject().getString(TEXT_KEY);
            created = createdOf(annotation);
            return new Markup(id, type, page, color, rects, strokes, text, comment, created);
        }
        if (PDAnnotationMarkup.SUB_TYPE_INK.equals(subtype) && annotation instanceof PDAnnotationMarkup) {
            float[][] ink = ((PDAnnotationMarkup) annotation).getInkList();
            for (float[] path : ink) {
                List<double[]> stroke = new ArrayList<>();
                for (int i = 0; i + 1 < path.length; i += 2) stroke.add(geometry.toDisplay(path[i], path[i + 1]));
                strokes.add(stroke);
            }
            return new Markup(id, Markup.Type.INK, page, color, rects, strokes, "", comment,
                    createdOf(annotation));
        }
        if (annotation instanceof PDAnnotationSquareCircle) {
            double[] r = geometry.toDisplayRect(annotation.getRectangle());
            double inset = STROKE / 2;
            rects.add(new double[]{r[0] + inset, r[1] + inset, Math.max(1, r[2] - STROKE), Math.max(1, r[3] - STROKE)});
            return new Markup(id, Markup.Type.BOX, page, color, rects, strokes, "", comment,
                    createdOf(annotation));
        }
        if (annotation instanceof PDAnnotationLine) {
            COSBase line = annotation.getCOSObject().getDictionaryObject(COSName.L);
            if (!(line instanceof COSArray) || ((COSArray) line).size() < 4) return null;
            COSArray points = (COSArray) line;
            List<double[]> stroke = new ArrayList<>();
            stroke.add(geometry.toDisplay(number(points, 0), number(points, 1)));
            stroke.add(geometry.toDisplay(number(points, 2), number(points, 3)));
            strokes.add(stroke);
            return new Markup(id, Markup.Type.ARROW, page, color, rects, strokes, "", comment,
                    createdOf(annotation));
        }
        if (annotation instanceof PDAnnotationText) {
            double[] r = geometry.toDisplayRect(annotation.getRectangle());
            rects.add(new double[]{r[0], r[1], Markup.NOTE_SIZE, Markup.NOTE_SIZE});
            return new Markup(id, Markup.Type.NOTE, page, color, rects, strokes, "", comment,
                    createdOf(annotation));
        }
        return null;
    }

    private static float number(COSArray array, int index) {
        COSBase value = array.getObject(index);
        return value instanceof COSNumber ? ((COSNumber) value).floatValue() : 0;
    }

    // ------------------------------------------------------------------ write

    /**
     * Writes the markups in the PDF. The file is replaced only when the new one is complete
     * (written next to it, then renamed), and the very first time the untouched original is kept.
     */
    public static void save(File file, List<Markup> markups) throws IOException {
        keepOriginal(file.toPath());
        Path temp = Files.createTempFile(file.toPath().getParent(), ".markup-", ".pdf");
        try {
            try (PDDocument document = PDDocument.load(file)) {
                if (document.isEncrypted()) throw new IOException("Il PDF è protetto: non si possono salvare annotazioni.");
                for (int pageIndex = 0; pageIndex < document.getNumberOfPages(); pageIndex++) {
                    PDPage page = document.getPage(pageIndex);
                    List<PDAnnotation> annotations = new ArrayList<>(page.getAnnotations());
                    annotations.removeIf(PdfMarkupIO::isOurs);
                    PdfGeometry geometry = new PdfGeometry(page);
                    for (Markup markup : markups)
                        if (markup.page == pageIndex) {
                            PDAnnotation annotation = write(markup, geometry, document);
                            if (annotation != null) annotations.add(annotation);
                        }
                    page.setAnnotations(annotations);
                }
                document.save(temp.toFile());
            }
            Files.move(temp, file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /** Where the PDF as it was before the first annotation is kept. */
    public static Path originalOf(Path pdf) {
        String key = Integer.toHexString(pdf.toAbsolutePath().toString().hashCode());
        return AppPaths.dataDir().resolve("pdf-originali").resolve(key + "-" + pdf.getFileName());
    }

    private static void keepOriginal(Path pdf) throws IOException {
        Path original = originalOf(pdf);
        if (Files.exists(original)) return;
        Files.createDirectories(original.getParent());
        Files.copy(pdf, original);
    }

    /** Puts back the PDF as it was before any annotation. */
    public static boolean restoreOriginal(Path pdf) throws IOException {
        Path original = originalOf(pdf);
        if (!Files.exists(original)) return false;
        Path temp = Files.createTempFile(pdf.getParent(), ".restore-", ".pdf");
        Files.copy(original, temp, StandardCopyOption.REPLACE_EXISTING);
        Files.move(temp, pdf, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        return true;
    }

    private static PDAnnotation write(Markup markup, PdfGeometry geometry, PDDocument document) {
        PDColor color = toPdf(markup.color);
        PDAnnotationMarkup annotation;
        switch (markup.type) {
            case HIGHLIGHT:
            case UNDERLINE:
            case STRIKEOUT: {
                if (markup.rects.isEmpty()) return null;
                PDAnnotationTextMarkup text = new PDAnnotationTextMarkup(markup.type == Markup.Type.HIGHLIGHT
                        ? PDAnnotationTextMarkup.SUB_TYPE_HIGHLIGHT : markup.type == Markup.Type.UNDERLINE
                        ? PDAnnotationTextMarkup.SUB_TYPE_UNDERLINE : PDAnnotationTextMarkup.SUB_TYPE_STRIKEOUT);
                float[] quads = new float[markup.rects.size() * 8];
                for (int i = 0; i < markup.rects.size(); i++)
                    System.arraycopy(geometry.quad(markup.rects.get(i)), 0, quads, i * 8, 8);
                text.setQuadPoints(quads);
                text.setRectangle(geometry.toPdfRect(markup.bounds(), 1));
                if (!markup.text.isBlank()) text.getCOSObject().setString(TEXT_KEY, markup.text);
                annotation = text;
                break;
            }
            case INK: {
                annotation = new PDAnnotationMarkup();
                annotation.getCOSObject().setName(COSName.SUBTYPE, PDAnnotationMarkup.SUB_TYPE_INK);
                float[][] ink = new float[markup.strokes.size()][];
                for (int s = 0; s < markup.strokes.size(); s++) {
                    List<double[]> stroke = markup.strokes.get(s);
                    ink[s] = new float[stroke.size() * 2];
                    for (int i = 0; i < stroke.size(); i++) {
                        float[] p = geometry.toPdf(stroke.get(i)[0], stroke.get(i)[1]);
                        ink[s][i * 2] = p[0];
                        ink[s][i * 2 + 1] = p[1];
                    }
                }
                annotation.setInkList(ink);
                annotation.setBorderStyle(border());
                annotation.setRectangle(geometry.toPdfRect(markup.bounds(), STROKE * 2));
                break;
            }
            case BOX: {
                PDAnnotationSquareCircle square = new PDAnnotationSquareCircle(PDAnnotationSquareCircle.SUB_TYPE_SQUARE);
                square.setBorderStyle(border());
                square.setRectangle(geometry.toPdfRect(markup.rects.get(0), STROKE / 2));
                annotation = square;
                break;
            }
            case ARROW: {
                if (markup.strokes.isEmpty() || markup.strokes.get(0).size() < 2) return null;
                PDAnnotationLine line = new PDAnnotationLine();
                float[] from = geometry.toPdf(markup.strokes.get(0).get(0)[0], markup.strokes.get(0).get(0)[1]);
                float[] to = geometry.toPdf(markup.strokes.get(0).get(1)[0], markup.strokes.get(0).get(1)[1]);
                line.setLine(new float[]{from[0], from[1], to[0], to[1]});
                line.setEndPointEndingStyle(PDAnnotationLine.LE_OPEN_ARROW);
                line.setBorderStyle(border());
                line.setRectangle(geometry.toPdfRect(markup.bounds(), 10));
                annotation = line;
                break;
            }
            case NOTE: {
                PDAnnotationText note = new PDAnnotationText();
                note.setName(PDAnnotationText.NAME_COMMENT);
                double[] r = markup.rects.get(0);
                note.setRectangle(geometry.toPdfRect(new double[]{r[0], r[1], Markup.NOTE_SIZE, Markup.NOTE_SIZE}, 0));
                annotation = note;
                break;
            }
            default:
                return null;
        }
        annotation.setAnnotationName(PREFIX + markup.id);
        annotation.setColor(color);
        annotation.setTitlePopup("Post Manager");
        annotation.setCreationDate(GregorianCalendar.from(markup.created.atZone(ZoneId.systemDefault())));
        annotation.setModifiedDate(Calendar.getInstance());
        annotation.setPrinted(true);
        if (!markup.comment.isBlank()) annotation.setContents(markup.comment);
        if (markup.type == Markup.Type.HIGHLIGHT) annotation.setConstantOpacity(0.45f);
        try {
            annotation.constructAppearances(document);
        } catch (RuntimeException ignored) {
            // Viewers can draw the annotation without the ready-made appearance
        }
        return annotation;
    }

    private static PDBorderStyleDictionary border() {
        PDBorderStyleDictionary border = new PDBorderStyleDictionary();
        border.setWidth(STROKE);
        return border;
    }

    private static PDColor toPdf(Color color) {
        return new PDColor(new float[]{(float) color.getRed(), (float) color.getGreen(), (float) color.getBlue()},
                PDDeviceRGB.INSTANCE);
    }

    private static Color toFx(PDColor color) {
        try {
            if (color != null) {
                float[] c = color.getComponents();
                if (c.length >= 3) return Color.color(clamp(c[0]), clamp(c[1]), clamp(c[2]));
                if (c.length == 1) return Color.gray(clamp(c[0]));
            }
        } catch (RuntimeException ignored) {
        }
        return Color.web("#ffd84d");
    }

    private static double clamp(float value) {
        return Math.max(0, Math.min(1, value));
    }

    private static LocalDateTime createdOf(PDAnnotation annotation) {
        try {
            return annotation instanceof PDAnnotationMarkup ? toLocal(((PDAnnotationMarkup) annotation).getCreationDate()) : null;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static LocalDateTime toLocal(Calendar calendar) {
        return calendar == null ? null : LocalDateTime.ofInstant(calendar.toInstant(), ZoneId.systemDefault());
    }

}
