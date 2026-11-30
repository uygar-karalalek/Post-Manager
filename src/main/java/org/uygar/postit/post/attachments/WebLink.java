package org.uygar.postit.post.attachments;

import java.net.URI;
import java.util.Locale;

/**
 * A web link saved in a post-it, shown as a small clickable icon.
 */
public class WebLink {

    // Well known sites keep their own color
    private static final String[][] BRANDS = {
            {"youtube.com", "#e62117"}, {"youtu.be", "#e62117"}, {"github.com", "#24292f"}, {"google.com", "#4285f4"},
            {"wikipedia.org", "#636466"}, {"drive.google.com", "#1fa463"}, {"docs.google.com", "#4285f4"},
            {"stackoverflow.com", "#f48024"}, {"reddit.com", "#ff4500"}, {"linkedin.com", "#0a66c2"},
            {"facebook.com", "#1877f2"}, {"instagram.com", "#c13584"}, {"x.com", "#14171a"}, {"twitter.com", "#1d9bf0"},
            {"netflix.com", "#e50914"}, {"spotify.com", "#1db954"}, {"amazon.it", "#ff9900"}, {"amazon.com", "#ff9900"},
            {"notion.so", "#191919"}, {"figma.com", "#a259ff"}, {"medium.com", "#12100e"}, {"gitlab.com", "#fc6d26"}};

    private final int id;
    private final String url;
    private final String title;

    public WebLink(int id, String url, String title) {
        this.id = id;
        this.url = url;
        this.title = title;
    }

    /** Adds https:// when the user typed only "example.com/page". */
    public static String normalize(String url) {
        String trimmed = url == null ? "" : url.strip();
        if (trimmed.isEmpty()) return trimmed;
        if (!trimmed.matches("(?i)^[a-z][a-z0-9+.-]*:.*")) trimmed = "https://" + trimmed;
        return trimmed;
    }

    public static boolean isValid(String url) {
        try {
            URI uri = URI.create(normalize(url));
            return uri.getScheme() != null && (uri.getHost() != null || "mailto".equalsIgnoreCase(uri.getScheme())
                    || "file".equalsIgnoreCase(uri.getScheme()));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public boolean isPending() {
        return id < 0;
    }

    public int getId() {
        return id;
    }

    public String getUrl() {
        return url;
    }

    /** The title given by the user, or the site name. */
    public String getLabel() {
        return title != null && !title.isBlank() ? title : getHost();
    }

    public String getTitle() {
        return title;
    }

    public String getHost() {
        try {
            URI uri = URI.create(url);
            if ("mailto".equalsIgnoreCase(uri.getScheme())) return uri.getSchemeSpecificPart();
            String host = uri.getHost();
            if (host == null) return url;
            return host.toLowerCase(Locale.ROOT).replaceFirst("^www\\.", "");
        } catch (IllegalArgumentException e) {
            return url;
        }
    }

    /** The letters drawn in the icon: "yt" for youtube.com, "G" for github.com... */
    public String getMonogram() {
        String host = getHost();
        if (host.isEmpty()) return "?";
        // The site name, not the subdomain: it.wikipedia.org -> W, docs.google.com -> G
        String[] parts = host.split("\\.");
        String site = parts.length >= 2 ? parts[parts.length - 2] : parts[0];
        return site.isEmpty() ? "?" : site.substring(0, 1).toUpperCase(Locale.ROOT);
    }

    /** A stable color for the site, so the same site always has the same icon. */
    public String getColor() {
        String host = getHost();
        for (String[] brand : BRANDS)
            if (host.equals(brand[0]) || host.endsWith("." + brand[0])) return brand[1];
        String[] palette = {"#e0605e", "#3a6ee0", "#2c9460", "#9b72e0", "#d9822b", "#3fb7c4", "#c2447c", "#5b6b85"};
        return palette[Math.floorMod(getHost().hashCode(), palette.length)];
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof WebLink && ((WebLink) obj).url.equals(url);
    }

    @Override
    public int hashCode() {
        return url.hashCode();
    }

}
