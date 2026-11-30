package org.uygar.postit.post.properties;

import javafx.scene.paint.Color;
import org.jetbrains.annotations.NotNull;

/**
 * Paper colors of the post-its: soft pastel tones with a matching dark ink,
 * plus two deeper colors (blue, purple) written in white.
 */
public enum Colore {

    ROSSO(1, Color.web("#f4a09a"), "red", Color.web("#3b2322")),

    ARANCIONE(2, Color.web("#f9c784"), "orange", Color.web("#3b2c17")),

    GIALLO(3, Color.web("#f8e49a"),"yellow", Color.web("#3a3420")),

    VERDE(4, Color.web("#bfe5b0"),"green", Color.web("#1f3321")),

    CYAN(5, Color.web("#a9e3da"), "cyan", Color.web("#173330")),

    AZZURRO(6, Color.web("#bfe3f5"),"lightBlue", Color.web("#1b2f3b")),

    AZZURRO_SCURO(6, Color.web("#8ec8ee"),"darkCyan", Color.web("#16293a")),

    BLU(7, Color.web("#5b78d6"),"blue", Color.WHITE),

    VIOLA(8, Color.web("#8a6bd1"), "purple", Color.WHITE);

    public int colorId;
    public Color postItColor;
    public String colorName;
    public Color postItTextColor;

    Colore(int colorId, Color color, String colorName, Color postItTextColor) {
        this.colorId = colorId;
        this.postItColor = color;

        this.colorName = colorName;
        this.postItTextColor = postItTextColor;
    }

    public String getPostItTextColorWebFormat() {
        return getWebFormatColor(postItTextColor);
    }

    public String getPostItColorWebFormat() {
        return getWebFormatColor(postItColor);
    }

    @NotNull
    private String getWebFormatColor(Color color) {
        int redInt = (int) (color.getRed() * 255);
        String red = getHexFromCode(redInt);

        int greenInt = (int) (color.getGreen() * 255);
        String green = getHexFromCode(greenInt);

        int blueInt = (int) (color.getBlue() * 255);
        String blue = getHexFromCode(blueInt);

        return "#" + red + green + blue;
    }

    private String getHexFromCode(int code) {
        String hex = Integer.toHexString(code);
        return hex.length() == 1 ? "0"+hex : hex;
    }

    public String getPostItColorRGBWebFormat() {
        return getRGBWebFormat(postItColor);
    }

    private String getRGBWebFormat(Color color) {
        return "rgb(" + (color.getRed() * 255)
                + ", " +
                (color.getGreen() * 255)
                + ", " +
                (color.getBlue() * 255) + ");";
    }

}