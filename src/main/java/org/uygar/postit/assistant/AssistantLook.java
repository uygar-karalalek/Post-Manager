package org.uygar.postit.assistant;

import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Circle;
import javafx.stage.FileChooser;
import javafx.stage.Window;
import org.uygar.postit.system.AppPaths;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Base64;
import java.util.Properties;

/**
 * How the assistant looks, chosen in Settings: its name, its symbol or an image of the user's, and its colors.
 * Used by the assistant's window, the sidebar row, the ★ AI button of the editor and (through /api/ai/info) the phone.
 * Kept in {@code assistente-aspetto.properties}; the image is copied next to it.
 */
public final class AssistantLook {

    /** Color sets: dark and light end of the gradient, then the badge's two colors and its symbol color. */
    public enum Palette {
        BLUE("Blu", "#1e3a8a", "#3b82f6", "#ffffff", "#dbeafe", "#1e3a8a"),
        TEAL("Verde acqua", "#115e59", "#14b8a6", "#ffffff", "#ccfbf1", "#115e59"),
        GREEN("Verde", "#14532d", "#22c55e", "#ffffff", "#dcfce7", "#14532d"),
        PURPLE("Viola", "#4c1d95", "#8b5cf6", "#ffffff", "#ede9fe", "#4c1d95"),
        ORANGE("Arancione", "#9a3412", "#f97316", "#ffffff", "#ffedd5", "#9a3412"),
        GRAY("Grigio", "#1f2937", "#6b7280", "#ffffff", "#e5e7eb", "#1f2937"),
        RED("Rosso e oro", "#8e0e0e", "#e53935", "#ffe082", "#ffb300", "#7f0000");

        public final String label, dark, light, badgeTop, badgeBottom, badgeText;

        Palette(String label, String dark, String light, String badgeTop, String badgeBottom, String badgeText) {
            this.label = label;
            this.dark = dark;
            this.light = light;
            this.badgeTop = badgeTop;
            this.badgeBottom = badgeBottom;
            this.badgeText = badgeText;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    public static final String[] SYMBOLS = {"✦", "◆", "●", "✎", "☀", "✿", "♣", "★", "?", "A"};

    public final String name, symbol;
    public final Palette palette;
    /** The user's own image instead of the symbol; null when none. */
    public final Path image;

    private AssistantLook(String name, String symbol, Palette palette, Path image) {
        this.name = name;
        this.symbol = symbol;
        this.palette = palette;
        this.image = image;
    }

    private static final ObjectProperty<AssistantLook> current = new SimpleObjectProperty<>(load());

    /** The look now; listen to it to follow the changes made in Settings. */
    public static ObjectProperty<AssistantLook> property() {
        return current;
    }

    public static AssistantLook get() {
        return current.get();
    }

    private static Path file() {
        return AppPaths.configDir().resolve("assistente-aspetto.properties");
    }

    private static Path imageFile() {
        return AppPaths.configDir().resolve("assistente-immagine.png");
    }

    private static AssistantLook load() {
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(file())) {
            p.load(in);
        } catch (Exception ignored) {
            // never chosen: the neutral look
        }
        String name = p.getProperty("nome", "Assistente").strip();
        Palette palette;
        try {
            palette = Palette.valueOf(p.getProperty("colori", "BLUE"));
        } catch (Exception e) {
            palette = Palette.BLUE;
        }
        Path image = "si".equals(p.getProperty("immagine")) && Files.isRegularFile(imageFile()) ? imageFile() : null;
        return new AssistantLook(name.isEmpty() ? "Assistente" : name, p.getProperty("simbolo", "✦"), palette, image);
    }

    private static void save(AssistantLook look) {
        Properties p = new Properties();
        p.setProperty("nome", look.name);
        p.setProperty("simbolo", look.symbol);
        p.setProperty("colori", look.palette.name());
        p.setProperty("immagine", look.image != null ? "si" : "no");
        try {
            Path tmp = file().resolveSibling(file().getFileName() + ".tmp");
            try (OutputStream out = Files.newOutputStream(tmp)) {
                p.store(new java.io.OutputStreamWriter(out, java.nio.charset.StandardCharsets.UTF_8), "Aspetto dell'assistente");
            }
            Files.move(tmp, file(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception ignored) {
        }
        current.set(look);
    }

    // ------------------------------------------------------------------ for the views

    /** The colors as looked-up CSS colors (-ai-dark, -ai-light, …), set on a parent so assistant.css uses them. */
    public String cssColors() {
        return "-ai-dark: " + palette.dark + "; -ai-light: " + palette.light + "; -ai-badge-top: " + palette.badgeTop
                + "; -ai-badge-bottom: " + palette.badgeBottom + "; -ai-badge-text: " + palette.badgeText + ";";
    }

    /** The gradient of buttons and bands, for an inline style. */
    public String gradient() {
        return "linear-gradient(to right, " + palette.dark + ", " + palette.light + ")";
    }

    /** The badge: the user's image in a circle, or the symbol. */
    public Node badge(double size) {
        if (image != null) {
            try {
                ImageView view = new ImageView(new Image(image.toUri().toString(), size, size, false, true));
                view.setClip(new Circle(size / 2, size / 2, size / 2));
                return view;
            } catch (Exception ignored) {
            }
        }
        Label label = new Label(symbol);
        label.setAlignment(Pos.CENTER);
        double r = size / 2;
        label.setStyle("-fx-min-width: " + size + "; -fx-min-height: " + size + "; -fx-max-width: " + size + "; -fx-max-height: " + size
                + "; -fx-background-radius: " + r + "; -fx-background-color: linear-gradient(to bottom, " + palette.badgeTop + ", "
                + palette.badgeBottom + "); -fx-text-fill: " + palette.badgeText + "; -fx-font-weight: bold; -fx-font-size: "
                + Math.round(size * 0.5) + "px;");
        return label;
    }

    /** For the phone: name, symbol, colors and the image (small PNG, base64) if there is one. */
    public com.google.gson.JsonObject json() {
        com.google.gson.JsonObject o = new com.google.gson.JsonObject();
        o.addProperty("name", name);
        o.addProperty("symbol", symbol);
        o.addProperty("dark", palette.dark);
        o.addProperty("light", palette.light);
        o.addProperty("badgeTop", palette.badgeTop);
        o.addProperty("badgeBottom", palette.badgeBottom);
        o.addProperty("badgeText", palette.badgeText);
        if (image != null) {
            try {
                byte[] bytes = Files.readAllBytes(image);
                if (bytes.length < 400_000) o.addProperty("image", Base64.getEncoder().encodeToString(bytes));
            } catch (Exception ignored) {
            }
        }
        return o;
    }

    // ------------------------------------------------------------------ the Settings section

    /** The "Assistente" section of Settings: name, symbol or own image, colors, with a preview. Saved at once. */
    public static VBox settingsPane(Window owner) {
        AssistantLook look = get();
        TextField name = new TextField(look.name);
        name.setPromptText("Assistente");
        ComboBox<String> symbol = new ComboBox<>();
        symbol.getItems().setAll(SYMBOLS);
        symbol.setValue(look.symbol);
        symbol.setEditable(true);
        symbol.setPrefWidth(90);
        ComboBox<Palette> colors = new ComboBox<>();
        colors.getItems().setAll(Palette.values());
        colors.setValue(look.palette);
        Button chooseImage = new Button("Usa una mia immagine...");
        Button removeImage = new Button("Togli immagine");
        removeImage.setDisable(look.image == null);

        HBox preview = new HBox(10);
        preview.setAlignment(Pos.CENTER_LEFT);
        Runnable showPreview = () -> {
            AssistantLook now = get();
            Label title = new Label(now.name);
            title.setStyle("-fx-text-fill: white; -fx-font-weight: bold; -fx-font-size: 15px;");
            Button button = new Button(now.symbol + "  Chiedi");
            button.setStyle("-fx-background-color: white; -fx-background-radius: 14; -fx-text-fill: " + now.palette.dark
                    + "; -fx-font-weight: bold; -fx-padding: 3 14 3 12;");
            button.setFocusTraversable(false);
            javafx.scene.layout.Region space = new javafx.scene.layout.Region();
            HBox.setHgrow(space, Priority.ALWAYS);
            preview.getChildren().setAll(now.badge(34), title, space, button);
            preview.setStyle("-fx-background-color: " + now.gradient() + "; -fx-background-radius: 12; -fx-padding: 10 14 10 10;");
            removeImage.setDisable(now.image == null);
        };
        showPreview.run();

        Runnable store = () -> {
            AssistantLook now = get();
            String typed = name.getText() == null ? "" : name.getText().strip();
            String sym = symbol.getValue() == null || symbol.getValue().isBlank() ? "✦" : symbol.getValue().strip();
            if (sym.codePointCount(0, sym.length()) > 2) sym = sym.substring(0, sym.offsetByCodePoints(0, 2));
            save(new AssistantLook(typed.isEmpty() ? "Assistente" : typed, sym,
                    colors.getValue() == null ? Palette.BLUE : colors.getValue(), now.image));
            showPreview.run();
        };
        name.textProperty().addListener((obs, old, value) -> store.run());
        symbol.valueProperty().addListener((obs, old, value) -> store.run());
        colors.valueProperty().addListener((obs, old, value) -> store.run());
        chooseImage.setOnAction(e -> {
            FileChooser chooser = new FileChooser();
            chooser.setTitle("Immagine per l'assistente");
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Immagini", "*.png", "*.jpg", "*.jpeg", "*.gif", "*.bmp"));
            Window window = chooseImage.getScene() == null ? owner : chooseImage.getScene().getWindow();
            java.io.File chosen = chooser.showOpenDialog(window);
            if (chosen == null) return;
            try {
                // kept as a small square PNG, so the window and the phone load it fast
                Image source = new Image(chosen.toURI().toString(), 256, 256, true, true);
                if (source.isError()) throw new Exception("immagine non leggibile");
                int side = (int) Math.min(source.getWidth(), source.getHeight());
                int x0 = (int) (source.getWidth() - side) / 2, y0 = (int) (source.getHeight() - side) / 2;
                java.awt.image.BufferedImage square = new java.awt.image.BufferedImage(side, side, java.awt.image.BufferedImage.TYPE_INT_ARGB);
                var reader = source.getPixelReader();
                for (int y = 0; y < side; y++)
                    for (int x = 0; x < side; x++) square.setRGB(x, y, reader.getArgb(x0 + x, y0 + y));
                Path tmp = imageFile().resolveSibling("assistente-immagine.tmp.png");
                javax.imageio.ImageIO.write(square, "png", tmp.toFile());
                Files.move(tmp, imageFile(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                AssistantLook now = get();
                save(new AssistantLook(now.name, now.symbol, now.palette, imageFile()));
                showPreview.run();
            } catch (Exception ex) {
                org.uygar.postit.controllers.application.utils.Dialogs.error(window, "Immagine non usabile", String.valueOf(ex.getMessage()));
            }
        });
        removeImage.setOnAction(e -> {
            AssistantLook now = get();
            save(new AssistantLook(now.name, now.symbol, now.palette, null));
            showPreview.run();
        });

        Label title = new Label("Assistente (aspetto)");
        title.getStyleClass().add("card-title");
        VBox pane = new VBox(10, title,
                row("Nome", name),
                row("Simbolo", new HBox(8, symbol, chooseImage, removeImage)),
                row("Colori", colors),
                preview,
                hint("Vale per la finestra dell'assistente, il pulsante nella barra laterale, il pulsante AI nei documenti "
                        + "e il telefono (al prossimo collegamento). Nel simbolo puoi anche scrivere un tuo carattere o emoji."));
        pane.getStyleClass().add("card");
        return pane;
    }

    private static HBox row(String label, Node control) {
        Label name = new Label(label);
        name.setMinWidth(160);
        HBox row = new HBox(12, name, control);
        row.setAlignment(Pos.CENTER_LEFT);
        if (control instanceof javafx.scene.layout.Region) {
            ((javafx.scene.layout.Region) control).setMaxWidth(Double.MAX_VALUE);
            HBox.setHgrow(control, Priority.ALWAYS);
        }
        return row;
    }

    private static Label hint(String text) {
        Label label = new Label(text);
        label.setWrapText(true);
        label.getStyleClass().add("muted");
        return label;
    }
}
