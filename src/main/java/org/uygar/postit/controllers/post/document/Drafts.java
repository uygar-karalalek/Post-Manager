package org.uygar.postit.controllers.post.document;

import org.uygar.postit.system.AppPaths;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Optional;

/**
 * Copies on disk of documents with unsaved changes, written while the user types: if the app
 * is force-quit or crashes, the text is offered back the next time the document is opened.
 * A copy is deleted when the document is saved; when the user turns it down it is moved to
 * "scartate" instead, never deleted.
 */
final class Drafts {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");

    private Drafts() {
    }

    static Path folder() {
        return AppPaths.dataDir().resolve("bozze-non-salvate");
    }

    static Path fileFor(String key) {
        return folder().resolve(key.replaceAll("[^A-Za-z0-9._-]", "_") + ".html");
    }

    static boolean write(Path file, String html) {
        try {
            Files.createDirectories(file.getParent());
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(temp, html, StandardCharsets.UTF_8);
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            return true;
        } catch (IOException e) {
            System.err.println("Documento: impossibile scrivere la copia di sicurezza: " + e);
            return false;
        }
    }

    static Optional<String> read(Path file) {
        try {
            return Files.isRegularFile(file) ? Optional.of(Files.readString(file, StandardCharsets.UTF_8)) : Optional.empty();
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    static String modified(Path file) {
        try {
            return LocalDateTime.ofInstant(Files.getLastModifiedTime(file).toInstant(), ZoneId.systemDefault()).format(WHEN);
        } catch (IOException e) {
            return "";
        }
    }

    static void delete(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException ignored) {
        }
    }

    /** Kept in "scartate" with the time, in case it was turned down by mistake. */
    static void set_aside(Path file) {
        if (!Files.isRegularFile(file)) return;
        try {
            Path discarded = folder().resolve("scartate");
            Files.createDirectories(discarded);
            String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
            Files.move(file, discarded.resolve(stamp + "-" + file.getFileName()), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            System.err.println("Documento: impossibile spostare la copia di sicurezza: " + e);
        }
    }
}
