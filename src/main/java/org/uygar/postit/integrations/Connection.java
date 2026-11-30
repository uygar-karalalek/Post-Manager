package org.uygar.postit.integrations;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A service connected to a post, with its configuration. Every connection runs
 * through the same pipeline: fetch → filter → skip duplicates → create post-its.
 */
public class Connection {

    // Common configuration keys, understood by every connection type
    public static final String KEYWORDS = "keywords";            // at least one must appear (comma separated)
    public static final String REQUIRED = "required";            // and at least one of these (e.g. places)
    public static final String EXCLUDE = "exclude";              // none of these
    public static final String MAX_AGE_DAYS = "maxAgeDays";      // ignore older items
    public static final String COLOR = "color";
    public static final String PRIORITY = "priority";
    public static final String NOTIFY = "notify";

    public int id = -1;
    public int postId;
    public ConnectionType type;
    public String name;
    public final Map<String, String> config = new LinkedHashMap<>();
    public boolean enabled = true;
    public int intervalMinutes = 30;
    public LocalDateTime lastRun;
    public String lastStatus;
    public int lastNew;

    public String get(String key) {
        String value = config.get(key);
        return value == null ? "" : value;
    }

    public String get(String key, String orValue) {
        String value = config.get(key);
        return value == null || value.isBlank() ? orValue : value;
    }

    public boolean isOn(String key, boolean orValue) {
        String value = config.get(key);
        return value == null || value.isBlank() ? orValue : Boolean.parseBoolean(value);
    }

    public int getInt(String key, int orValue) {
        try {
            return Integer.parseInt(get(key).strip());
        } catch (NumberFormatException e) {
            return orValue;
        }
    }

    public boolean isDue(LocalDateTime now) {
        return enabled && type.isPulled() && (lastRun == null || !lastRun.plusMinutes(intervalMinutes).isAfter(now));
    }

}
