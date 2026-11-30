package org.uygar.postit.controllers.post.document;

import javafx.application.Platform;
import javafx.beans.property.DoubleProperty;
import javafx.geometry.Bounds;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.image.ImageView;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.uygar.postit.controllers.post.document.markup.Markup;
import org.uygar.postit.controllers.post.document.markup.PageText;
import org.uygar.postit.controllers.post.document.markup.PdfGeometry;
import org.uygar.postit.controllers.post.document.markup.PdfMarkupIO;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The pages of a PDF, one under the other. Pages are rendered with PDFBox on a
 * background thread and only when they scroll into view, so big documents open
 * immediately and do not fill the memory.
 */
public class PdfView extends VBox {

    /** Page width in pixels at 100% zoom. */
    public static final double BASE_WIDTH = 760;
    private static final float RENDER_SCALE = 1.6f;

    private final ExecutorService renderer = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "pdf-renderer");
        thread.setDaemon(true);
        return thread;
    });
    private final List<Page> pages = new ArrayList<>();
    private final List<PdfGeometry> geometries = new ArrayList<>();
    private final java.util.Map<Integer, CompletableFuture<PageText>> texts = new java.util.concurrent.ConcurrentHashMap<>();
    private final DoubleProperty zoom;
    private PDDocument document;
    private PDFRenderer pdfRenderer;
    private ScrollPane scrollPane;
    private List<Markup> initialMarkups = List.of();
    private boolean encrypted;

    private class Page extends StackPane {
        final int index;
        final ImageView image = new ImageView();
        final Label placeholder;
        boolean requested;

        Page(int index, double ratio, DoubleProperty zoom) {
            this.index = index;
            this.placeholder = new Label("Pagina " + (index + 1) + "...");
            placeholder.getStyleClass().add("muted");
            getStyleClass().add("pdf-page");
            image.setPreserveRatio(true);
            image.setSmooth(true);
            image.fitWidthProperty().bind(zoom.multiply(BASE_WIDTH));
            prefWidthProperty().bind(zoom.multiply(BASE_WIDTH));
            prefHeightProperty().bind(zoom.multiply(BASE_WIDTH * ratio));
            setMaxSize(USE_PREF_SIZE, USE_PREF_SIZE);
            getChildren().addAll(placeholder, image);
        }
    }

    public PdfView(File file, DoubleProperty zoom) {
        this.zoom = zoom;
        setSpacing(18);
        setAlignment(Pos.TOP_CENTER);
        getStyleClass().add("pdf-view");
        try {
            document = PDDocument.load(file);
            encrypted = document.isEncrypted();
            pdfRenderer = new PDFRenderer(document);
            // The annotations made in Post Manager are drawn by the markup layer, editable
            pdfRenderer.setAnnotationsFilter(annotation -> !PdfMarkupIO.isOurs(annotation));
            initialMarkups = PdfMarkupIO.load(document);
            for (int i = 0; i < document.getNumberOfPages(); i++) {
                geometries.add(new PdfGeometry(document.getPage(i)));
                PDRectangle box = document.getPage(i).getCropBox();
                boolean rotated = document.getPage(i).getRotation() % 180 != 0;
                double ratio = rotated ? box.getWidth() / box.getHeight() : box.getHeight() / box.getWidth();
                Page page = new Page(i, ratio, zoom);
                pages.add(page);
                getChildren().add(page);
            }
        } catch (IOException e) {
            Label error = new Label("Impossibile aprire il PDF:\n" + e.getMessage());
            error.getStyleClass().add("document-error");
            getChildren().add(error);
        }
    }

    public int getPageCount() {
        return pages.size();
    }

    public boolean isLoaded() {
        return document != null && !pages.isEmpty();
    }

    public boolean isEncrypted() {
        return encrypted;
    }

    /** The annotations made in Post Manager that the file already contains. */
    public List<Markup> getInitialMarkups() {
        return initialMarkups;
    }

    public PdfGeometry geometry(int page) {
        return geometries.get(page);
    }

    /** Size of one page point on screen, at the current zoom. */
    public javafx.beans.binding.DoubleBinding scaleOf(int page) {
        return zoom.multiply(BASE_WIDTH).divide(geometries.get(page).displayWidth());
    }

    /** Adds a layer on top of every page (the annotations): it gets the page index. */
    public void addPageLayers(java.util.function.IntFunction<javafx.scene.Node> layer) {
        for (Page page : pages) page.getChildren().add(layer.apply(page.index));
    }

    public javafx.scene.Node pageNode(int page) {
        return pages.get(page);
    }

    /** The characters of a page, read in the background (with the same thread that draws the pages). */
    public CompletableFuture<PageText> textOf(int page) {
        return texts.computeIfAbsent(page, index -> {
            CompletableFuture<PageText> future = new CompletableFuture<>();
            try {
                renderer.submit(() -> future.complete(PageText.extract(document, index)));
            } catch (RuntimeException e) {
                future.complete(PageText.EMPTY);
            }
            return future;
        });
    }

    /** Scrolls so that the point (page points) of the page is near the top of the view. */
    public void scrollTo(int page, double y) {
        if (scrollPane == null || page < 0 || page >= pages.size()) return;
        layout();
        javafx.scene.Node content = scrollPane.getContent();
        if (content == null) return;
        double contentHeight = content.getBoundsInLocal().getHeight();
        double viewport = scrollPane.getViewportBounds().getHeight();
        if (contentHeight <= viewport) return;
        javafx.geometry.Bounds pageBounds = content.sceneToLocal(pages.get(page).localToScene(pages.get(page).getBoundsInLocal()));
        double target = pageBounds.getMinY() + y * scaleOf(page).get() - (y == 0 ? 16 : 60);
        scrollPane.setVvalue(Math.max(0, Math.min(1, target / (contentHeight - viewport))));
    }

    /** The page at the top of the view. */
    public int currentPage() {
        if (scrollPane == null || pages.isEmpty()) return 0;
        javafx.geometry.Bounds viewport = scrollPane.localToScene(scrollPane.getLayoutBounds());
        double middle = viewport.getMinY() + Math.min(120, viewport.getHeight() / 3);
        for (Page page : pages) {
            javafx.geometry.Bounds bounds = page.localToScene(page.getLayoutBounds());
            if (bounds.getMaxY() > middle) return page.index;
        }
        return pages.size() - 1;
    }

    /** Shows the top of a page (← → and Page Up/Down in the viewer). */
    public void showPage(int page) {
        if (pages.isEmpty()) return;
        scrollTo(Math.max(0, Math.min(pages.size() - 1, page)), 0);
    }

    /** Renders the pages that are visible inside the scroll pane (and keeps doing it while scrolling). */
    public void attachTo(ScrollPane scrollPane) {
        this.scrollPane = scrollPane;
        scrollPane.vvalueProperty().addListener(o -> renderVisiblePages());
        scrollPane.viewportBoundsProperty().addListener(o -> renderVisiblePages());
        Platform.runLater(this::renderVisiblePages);
    }

    private void renderVisiblePages() {
        if (scrollPane == null || pdfRenderer == null) return;
        Bounds viewport = scrollPane.localToScene(scrollPane.getLayoutBounds());
        for (Page page : pages) {
            if (page.requested) continue;
            Bounds bounds = page.localToScene(page.getLayoutBounds());
            // Also the page right below the visible area, so scrolling feels immediate
            boolean near = bounds.getMaxY() >= viewport.getMinY() - 200 && bounds.getMinY() <= viewport.getMaxY() + 600;
            if (near) {
                page.requested = true;
                renderer.submit(() -> render(page));
            }
        }
    }

    private void render(Page page) {
        try {
            BufferedImage rendered = pdfRenderer.renderImage(page.index, RENDER_SCALE, ImageType.RGB);
            WritableImage image = toFxImage(rendered);
            Platform.runLater(() -> {
                page.image.setImage(image);
                page.placeholder.setVisible(false);
            });
            // Ready for selecting text as soon as the page is visible
            textOf(page.index);
        } catch (IOException | RuntimeException e) {
            Platform.runLater(() -> page.placeholder.setText("Errore nella pagina " + (page.index + 1)));
        }
    }

    // Avoids depending on javafx.swing just for SwingFXUtils
    static WritableImage toFxImage(BufferedImage image) {
        int width = image.getWidth(), height = image.getHeight();
        int[] pixels = image.getRGB(0, 0, width, height, null, 0, width);
        WritableImage fxImage = new WritableImage(width, height);
        fxImage.getPixelWriter().setPixels(0, 0, width, height, PixelFormat.getIntArgbInstance(), pixels, 0, width);
        return fxImage;
    }

    public void close() {
        renderer.shutdownNow();
        try {
            if (document != null) document.close();
        } catch (IOException ignored) {
        }
    }

}
