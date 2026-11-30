package org.uygar.postit.system;

import javafx.beans.WeakInvalidationListener;
import javafx.beans.InvalidationListener;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.scene.Parent;

import java.util.ArrayList;
import java.util.List;

/**
 * Every window of the application is styled with the same three layers:
 *  1. the palette of the current theme (stylesheets/theme/*.css), which only defines colors
 *  2. the shared component styles (stylesheets/base.css)
 *  3. the styles specific to that window (stylesheets/&lt;window&gt;.css)
 * Changing the theme restyles every open window at once.
 */
public final class ThemeRegistry {

    public enum Theme {
        LIGHT("light", "Chiaro"),
        DARK("dark", "Scuro"),
        BLUE("blue", "Blu");

        public final String id;
        public final String label;

        Theme(String id, String label) {
            this.id = id;
            this.label = label;
        }

        public static Theme fromProperty(String value) {
            if (value == null) return LIGHT;
            for (Theme theme : values())
                if (theme.id.equals(value)) return theme;
            // Values stored by the older versions were the path of the stylesheet
            if (value.contains("black")) return DARK;
            if (value.contains("blue")) return BLUE;
            return LIGHT;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    private static final String ROOT = "org/uygar/stylesheets/";
    private static final ObjectProperty<Theme> current = new SimpleObjectProperty<>(Theme.LIGHT);

    private ThemeRegistry() {
    }

    public static ObjectProperty<Theme> themeProperty() {
        return current;
    }

    public static Theme getTheme() {
        return current.get();
    }

    public static void setTheme(Theme theme) {
        current.set(theme);
    }

    public static void apply(Parent root, String... windowStyles) {
        InvalidationListener restyle = observable -> root.getStylesheets().setAll(stylesheets(windowStyles));
        restyle.invalidated(current);
        // The root keeps the listener alive exactly as long as the window exists
        root.getProperties().put("themeListener", restyle);
        current.addListener(new WeakInvalidationListener(restyle));
    }

    public static List<String> stylesheets(String... windowStyles) {
        List<String> sheets = new ArrayList<>();
        sheets.add(ROOT + "theme/" + current.get().id + ".css");
        sheets.add(ROOT + "base.css");
        for (String style : windowStyles)
            sheets.add(ROOT + style + ".css");
        return sheets;
    }

}
