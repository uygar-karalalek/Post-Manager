package org.uygar.postit.post.attachments;

import org.uygar.postit.data.database.DataMiner;
import org.uygar.postit.system.AppPaths;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Keeps the attachments of the post-its: a copy of each file lives in
 * &lt;data folder&gt;/attachments/&lt;post-it&gt;/, and the attachment table links it to
 * the post-it through its creation date (the identifier kept by export/import).
 */
public final class AttachmentStore {

    private AttachmentStore() {
    }

    private static Path folderOf(String postItCreationDate) {
        return AppPaths.dataDir().resolve("attachments").resolve(postItCreationDate.replaceAll("[^0-9A-Za-z]", "_"));
    }

    public static List<Attachment> list(DataMiner miner, String postItCreationDate) {
        return miner.queryRows("SELECT id, name, path FROM attachment WHERE postItCreationDate = ? ORDER BY id",
                postItCreationDate).stream()
                .map(row -> new Attachment(Integer.parseInt(row.get("id")), row.get("name"), Paths.get(row.get("path"))))
                .collect(Collectors.toList());
    }

    /** Number of attachments of each post-it, by creation date. */
    public static Map<String, Integer> counts(DataMiner miner) {
        Map<String, Integer> counts = new HashMap<>();
        miner.queryRows("SELECT postItCreationDate AS date, COUNT(*) AS n FROM attachment GROUP BY postItCreationDate")
                .forEach(row -> counts.put(row.get("date"), Integer.parseInt(row.get("n"))));
        return counts;
    }

    /** Number of PDF annotations of each post-it (all its PDFs together), by creation date. */
    public static Map<String, Integer> markupCounts(DataMiner miner) {
        Map<String, Integer> counts = new HashMap<>();
        miner.queryRows("SELECT a.postItCreationDate AS date, SUM(m.count) AS n FROM attachment a "
                        + "JOIN pdf_markup m ON m.path = a.path GROUP BY a.postItCreationDate")
                .forEach(row -> {
                    try {
                        counts.put(row.get("date"), Integer.parseInt(row.get("n")));
                    } catch (NumberFormatException ignored) {
                    }
                });
        return counts;
    }

    public static int markupCountOf(DataMiner miner, String postItCreationDate) {
        return markupCounts(miner).getOrDefault(postItCreationDate, 0);
    }

    public static void setMarkupCount(DataMiner miner, Path pdf, int count) {
        miner.tryExecuteUpdate("INSERT OR REPLACE INTO pdf_markup (path, count, updated) VALUES (?, ?, ?)",
                pdf.toString(), count, LocalDateTime.now().toString());
    }

    /** Copies the file in the data folder and links it to the post-it. */
    public static Optional<Attachment> add(DataMiner miner, String postItCreationDate, Path source) {
        try {
            Path folder = folderOf(postItCreationDate);
            Files.createDirectories(folder);
            Path target = uniqueTarget(folder, source.getFileName().toString());
            Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
            boolean saved = miner.tryExecuteUpdate(
                    "INSERT INTO attachment (postItCreationDate, name, path, addedDate) VALUES (?, ?, ?, ?)",
                    postItCreationDate, source.getFileName().toString(), target.toString(), LocalDateTime.now().toString());
            if (!saved) {
                Files.deleteIfExists(target);
                return Optional.empty();
            }
            return miner.queryInt("SELECT MAX(id) FROM attachment WHERE path = ?", target.toString())
                    .map(id -> new Attachment(id, source.getFileName().toString(), target));
        } catch (IOException e) {
            System.err.println("Impossibile allegare " + source + ": " + e.getMessage());
            return Optional.empty();
        }
    }

    private static Path uniqueTarget(Path folder, String fileName) {
        Path target = folder.resolve(fileName);
        int dot = fileName.lastIndexOf('.');
        String base = dot > 0 ? fileName.substring(0, dot) : fileName;
        String extension = dot > 0 ? fileName.substring(dot) : "";
        for (int i = 2; Files.exists(target); i++)
            target = folder.resolve(base + " (" + i + ")" + extension);
        return target;
    }

    public static void remove(DataMiner miner, Attachment attachment) {
        if (attachment.isPending()) return;
        miner.tryExecuteUpdate("DELETE FROM attachment WHERE id = ?", attachment.getId());
        miner.tryExecuteUpdate("DELETE FROM pdf_markup WHERE path = ?", attachment.getPath().toString());
        deleteQuietly(attachment.getPath());
    }

    /** Removes every attachment of the post-it, files included. */
    public static void removeAll(DataMiner miner, String postItCreationDate) {
        list(miner, postItCreationDate).forEach(attachment -> remove(miner, attachment));
        deleteQuietly(folderOf(postItCreationDate));
    }

    /** Removes the attachments of every post-it of a post (call it before deleting the post-its). */
    public static void removeAllOfPost(DataMiner miner, int postId) {
        miner.queryRows("SELECT creationDate FROM postit WHERE postId = ?", postId)
                .forEach(row -> {
                    removeAll(miner, row.get("creationDate"));
                    ContentStore.removeAll(miner, row.get("creationDate"));
                });
    }

    private static void deleteQuietly(Path path) {
        try {
            if (Files.isDirectory(path)) {
                try (Stream<Path> files = Files.list(path)) {
                    if (files.findAny().isPresent()) return; // not empty: leave it alone
                }
            }
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
        }
    }

}
