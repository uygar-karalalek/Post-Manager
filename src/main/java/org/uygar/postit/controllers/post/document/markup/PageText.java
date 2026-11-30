package org.uygar.postit.controllers.post.document.markup;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

import java.io.IOException;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;

/**
 * The characters of a page with their position (page points), in reading order:
 * what text selection, highlighting and copying work on.
 */
public final class PageText {

    /** One character: its box {x, y, w, h} and its text. */
    public static final class Glyph {
        public final String text;
        public final double x, y, w, h;
        public final double baseline;

        Glyph(String text, double x, double y, double w, double h, double baseline) {
            this.text = text;
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
            this.baseline = baseline;
        }
    }

    public static final PageText EMPTY = new PageText(List.of());

    public final List<Glyph> glyphs;

    private PageText(List<Glyph> glyphs) {
        this.glyphs = glyphs;
    }

    public boolean isEmpty() {
        return glyphs.isEmpty();
    }

    /** Reads the text of one page (0-based). Not thread safe with other uses of the document. */
    public static PageText extract(PDDocument document, int pageIndex) {
        List<Glyph> glyphs = new ArrayList<>();
        try {
            PDFTextStripper stripper = new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    for (TextPosition position : positions) {
                        String unicode = position.getUnicode();
                        if (unicode == null || unicode.isEmpty()) continue;
                        double size = Math.max(position.getFontSizeInPt(), position.getHeightDir());
                        if (size <= 0) size = 10;
                        double height = Math.max(position.getHeightDir(), size * 0.78);
                        double baseline = position.getY();
                        double top = baseline - height;
                        double bottom = baseline + size * 0.22;
                        glyphs.add(new Glyph(unicode, position.getX(), top, Math.max(position.getWidth(), 0.5),
                                bottom - top, baseline));
                    }
                }
            };
            stripper.setSortByPosition(true);
            stripper.setStartPage(pageIndex + 1);
            stripper.setEndPage(pageIndex + 1);
            stripper.writeText(document, new StringWriter());
        } catch (IOException | RuntimeException e) {
            return EMPTY;
        }
        return new PageText(glyphs);
    }

    /** The character at the point, or the closest one on that line; -1 when far from any text. */
    public int indexAt(double x, double y, boolean nearest) {
        int best = -1;
        double bestDistance = Double.MAX_VALUE;
        for (int i = 0; i < glyphs.size(); i++) {
            Glyph g = glyphs.get(i);
            if (x >= g.x && x <= g.x + g.w && y >= g.y && y <= g.y + g.h) return i;
            double dx = x < g.x ? g.x - x : x > g.x + g.w ? x - g.x - g.w : 0;
            double dy = y < g.y ? g.y - y : y > g.y + g.h ? y - g.y - g.h : 0;
            // Moving along a line matters less than jumping to another line
            double distance = dx + dy * 4;
            if (distance < bestDistance) {
                bestDistance = distance;
                best = i;
            }
        }
        return nearest || bestDistance < 14 ? best : -1;
    }

    /** One rectangle per line of the characters from..to (inclusive, any order). */
    public List<double[]> lineRects(int from, int to) {
        List<double[]> rects = new ArrayList<>();
        if (from < 0 || to < 0 || glyphs.isEmpty()) return rects;
        int start = Math.min(from, to), end = Math.max(from, to);
        double[] current = null;
        Glyph previous = null;
        for (int i = start; i <= end && i < glyphs.size(); i++) {
            Glyph g = glyphs.get(i);
            if (g.text.isBlank() && current == null) continue;
            boolean newLine = previous == null || Math.abs(g.baseline - previous.baseline) > Math.max(g.h, previous.h) * 0.5
                    || g.x < previous.x - 1;
            if (newLine) {
                current = new double[]{g.x, g.y, g.w, g.h};
                rects.add(current);
            } else {
                double minY = Math.min(current[1], g.y);
                double maxY = Math.max(current[1] + current[3], g.y + g.h);
                double maxX = Math.max(current[0] + current[2], g.x + g.w);
                current[1] = minY;
                current[3] = maxY - minY;
                current[2] = maxX - current[0];
            }
            previous = g;
        }
        return rects;
    }

    /** The text of the characters from..to, with spaces and line breaks where the layout has them. */
    public String text(int from, int to) {
        if (from < 0 || to < 0 || glyphs.isEmpty()) return "";
        int start = Math.min(from, to), end = Math.min(Math.max(from, to), glyphs.size() - 1);
        StringBuilder text = new StringBuilder();
        Glyph previous = null;
        for (int i = start; i <= end; i++) {
            Glyph g = glyphs.get(i);
            if (previous != null) {
                boolean newLine = Math.abs(g.baseline - previous.baseline) > Math.max(g.h, previous.h) * 0.5 || g.x < previous.x - 1;
                double gap = g.x - (previous.x + previous.w);
                if (newLine) {
                    // A word broken with a hyphen at the end of the line is joined again
                    if (text.length() > 0 && text.charAt(text.length() - 1) == '-') text.setLength(text.length() - 1);
                    else text.append(' ');
                } else if (gap > g.h * 0.18 && g.w > 1 && previous.w > 1 && !g.text.isBlank() && !previous.text.isBlank()) {
                    text.append(' ');
                }
            }
            text.append(g.text);
            previous = g;
        }
        return text.toString().replaceAll("\\s+", " ").strip();
    }

}
