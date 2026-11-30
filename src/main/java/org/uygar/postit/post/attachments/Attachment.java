package org.uygar.postit.post.attachments;

import java.nio.file.Path;
import java.util.Locale;

/**
 * A file attached to a post-it. While the editor is open an attachment may be
 * only "pending" (a file chosen by the user, not yet copied in the data folder).
 */
public class Attachment {

    private final int id;
    private final String name;
    private final Path path;

    public Attachment(int id, String name, Path path) {
        this.id = id;
        this.name = name;
        this.path = path;
    }

    /** A file chosen in the editor, stored only when the post-it is saved. */
    public static Attachment pending(Path source) {
        return new Attachment(-1, source.getFileName().toString(), source);
    }

    public boolean isPending() {
        return id < 0;
    }

    public int getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public Path getPath() {
        return path;
    }

    public boolean isPdf() {
        return name.toLowerCase(Locale.ROOT).endsWith(".pdf");
    }

    public boolean isImage() {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".gif");
    }

    @Override
    public String toString() {
        return name;
    }

}
