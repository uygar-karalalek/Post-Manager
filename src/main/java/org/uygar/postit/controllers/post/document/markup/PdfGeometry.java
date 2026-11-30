package org.uygar.postit.controllers.post.document.markup;

import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;

/**
 * Converts between "page points" (origin top left of the page as displayed, rotation applied)
 * and PDF user space (origin bottom left of the unrotated page).
 */
public final class PdfGeometry {

    private final double llx, lly, width, height;
    private final int rotation;

    public PdfGeometry(PDPage page) {
        PDRectangle box = page.getCropBox();
        this.llx = box.getLowerLeftX();
        this.lly = box.getLowerLeftY();
        this.width = box.getWidth();
        this.height = box.getHeight();
        this.rotation = Math.floorMod(page.getRotation(), 360) / 90 * 90;
    }

    public double displayWidth() {
        return rotation % 180 == 0 ? width : height;
    }

    public double displayHeight() {
        return rotation % 180 == 0 ? height : width;
    }

    /** Page point -> PDF user space {x, y}. */
    public float[] toPdf(double dx, double dy) {
        double ux, uy;   // unrotated, origin top left
        switch (rotation) {
            case 90: ux = dy; uy = height - dx; break;
            case 180: ux = width - dx; uy = height - dy; break;
            case 270: ux = width - dy; uy = dx; break;
            default: ux = dx; uy = dy;
        }
        return new float[]{(float) (llx + ux), (float) (lly + height - uy)};
    }

    /** PDF user space -> page point {x, y}. */
    public double[] toDisplay(double px, double py) {
        double ux = px - llx, uy = height - (py - lly);
        switch (rotation) {
            case 90: return new double[]{height - uy, ux};
            case 180: return new double[]{width - ux, height - uy};
            case 270: return new double[]{uy, width - ux};
            default: return new double[]{ux, uy};
        }
    }

    /** A rectangle {x, y, w, h} in page points -> PDF rectangle. */
    public PDRectangle toPdfRect(double[] r, double margin) {
        float[] a = toPdf(r[0] - margin, r[1] - margin);
        float[] b = toPdf(r[0] + r[2] + margin, r[1] + r[3] + margin);
        float x = Math.min(a[0], b[0]), y = Math.min(a[1], b[1]);
        return new PDRectangle(x, y, Math.abs(a[0] - b[0]), Math.abs(a[1] - b[1]));
    }

    /** A PDF rectangle -> {x, y, w, h} in page points. */
    public double[] toDisplayRect(PDRectangle rect) {
        double[] a = toDisplay(rect.getLowerLeftX(), rect.getLowerLeftY());
        double[] b = toDisplay(rect.getUpperRightX(), rect.getUpperRightY());
        return new double[]{Math.min(a[0], b[0]), Math.min(a[1], b[1]), Math.abs(a[0] - b[0]), Math.abs(a[1] - b[1])};
    }

    /**
     * Quad points of a line of text {x, y, w, h}: top left, top right, bottom left, bottom right
     * (the order every PDF viewer expects).
     */
    public float[] quad(double[] r) {
        float[] tl = toPdf(r[0], r[1]), tr = toPdf(r[0] + r[2], r[1]);
        float[] bl = toPdf(r[0], r[1] + r[3]), br = toPdf(r[0] + r[2], r[1] + r[3]);
        return new float[]{tl[0], tl[1], tr[0], tr[1], bl[0], bl[1], br[0], br[1]};
    }

}
