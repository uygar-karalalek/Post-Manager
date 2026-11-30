package org.uygar.postit.data.recoveries.post.recovery_folder.writer;

import org.jetbrains.annotations.NotNull;
import org.uygar.postit.data.recoveries.post.recovery_folder.RecoveryFolder;
import org.uygar.postit.data.structures.PostItContainerOrganizer;
import org.uygar.postit.post.Post;
import org.uygar.postit.post.PostIt;

import org.uygar.postit.post.attachments.Attachment;
import org.uygar.postit.post.attachments.AttachmentStore;
import org.uygar.postit.post.attachments.ContentStore;
import org.uygar.postit.post.attachments.WebLink;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.io.FileOutputStream;
import java.io.IOException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.stream.Stream;

public class RecoveryWriter extends RecoveryFolder {

    public static final String ATTACHMENTS_SUFFIX = "_allegati";
    public static final String DOCUMENT_SUFFIX = "_documento.html";
    public static final String LINKS_SUFFIX = "_link.txt";

    private final Post post;
    private final PostItContainerOrganizer postIts;
    private String recoveryDir;

    public RecoveryWriter(@NotNull String absPath, PostItContainerOrganizer postIts) throws IllegalArgumentException {
        super(absPath);
        this.postIts = postIts;
        this.post = postIts.getFatherPost();
        createMainFolder();
    }

    private void createMainFolder() {
        // folder name : recovery_<post-name>_<current-time-stamp>
        String recoverySubDir = "recovery_" + post.getName() + "_" + Timestamp.from(Instant.now()).getTime();
        recoveryDir = fromParentPath(recoverySubDir);

        File file = new File(recoveryDir);

        try {
            file.mkdir();
        } catch (SecurityException e) {
            e.printStackTrace();
        }
    }

    public void writePostFile() {
        try {
            File postFile = createPostFile();
            writePostToFile(postFile);
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    private File createPostFile() throws IOException {
        File postFile = new File(fromParentPath(recoveryDir, "post.txt"));
        postFile.createNewFile();
        return postFile;
    }

    private void writePostToFile(File file) throws IOException {
        FileOutputStream outputStream = new FileOutputStream(file);

        writeNewLine(outputStream, post.getName());
        writeNewLine(outputStream, post.getSortType().toString());
        writeNewLine(outputStream, post.getCreationDate().toString());
        writeNewLine(outputStream, post.getLastModifiedDate().toString());

        outputStream.flush();
        outputStream.close();
    }

    public void writePostItFiles() {
        Stream.iterate(0, cycle -> cycle + 1).limit(postIts.getList().size()).forEachOrdered(currCycle ->
                writePostItToFile(postIts.getList().get(currCycle), currCycle));
    }

    private void writePostItToFile(PostIt postIt, int currCycle) {
        try {
            File postFile = createPostItFile(currCycle);
            writePostItToFile(postIt, postFile);
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    private void writePostItToFile(PostIt postIt, File postItFile) throws IOException {
        FileOutputStream fio = new FileOutputStream(postItFile);
        writeNewLine(fio, postIt.getTitolo());
        writeNewLine(fio, postIt.getDataCreazione().toString());
        // One field per line: the line breaks of the text are escaped
        writeNewLine(fio, escape(postIt.getTesto()));
        writeNewLine(fio, postIt.getDataScadenza().toString());
        writeNewLine(fio, Integer.toString(postIt.getPriority()));
        writeNewLine(fio, Boolean.toString(postIt.isFatto()));
        writeNewLine(fio, postIt.getColore().toString());
        fio.flush();
        fio.close();
        writeAttachments(postIt, postItFile);
        writeDocumentAndLinks(postIt, postItFile);
    }

    // postit_N_documento.html and postit_N_link.txt (one "url<TAB>name" per line)
    private void writeDocumentAndLinks(PostIt postIt, File postItFile) throws IOException {
        String base = postItFile.getName().replace(".txt", "");
        String creationDate = postIt.getDataCreazione().toString();
        String document = ContentStore.loadDocument(postIts.getDataMiner(), creationDate);
        if (!document.isBlank())
            Files.writeString(Paths.get(recoveryDir, base + DOCUMENT_SUFFIX), document, StandardCharsets.UTF_8);
        List<WebLink> links = ContentStore.listLinks(postIts.getDataMiner(), creationDate);
        if (!links.isEmpty()) {
            StringBuilder lines = new StringBuilder();
            for (WebLink link : links)
                lines.append(link.getUrl()).append('\t').append(link.getTitle() == null ? "" : link.getTitle()).append('\n');
            Files.writeString(Paths.get(recoveryDir, base + LINKS_SUFFIX), lines.toString(), StandardCharsets.UTF_8);
        }
    }

    // The attached files of postit_N.txt are copied in the folder postit_N_allegati
    private void writeAttachments(PostIt postIt, File postItFile) throws IOException {
        List<Attachment> attachments = AttachmentStore.list(postIts.getDataMiner(), postIt.getDataCreazione().toString());
        if (attachments.isEmpty()) return;
        String folderName = postItFile.getName().replace(".txt", ATTACHMENTS_SUFFIX);
        Path folder = Paths.get(recoveryDir, folderName);
        Files.createDirectories(folder);
        for (Attachment attachment : attachments)
            if (Files.exists(attachment.getPath()))
                Files.copy(attachment.getPath(), folder.resolve(attachment.getName()), StandardCopyOption.REPLACE_EXISTING);
    }

    private File createPostItFile(int fileNumber) throws IOException {
        File file = new File(fromParentPath(recoveryDir, "postit_" + fileNumber + ".txt"));
        file.createNewFile();
        return file;
    }

    public static String escape(String text) {
        return text == null ? "" : text.replace("\\", "\\\\").replace("\r", "").replace("\n", "\\n");
    }

    public static String unescape(String line) {
        if (line == null) return "";
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '\\' && i + 1 < line.length()) {
                char next = line.charAt(++i);
                text.append(next == 'n' ? '\n' : next);
            } else {
                text.append(c);
            }
        }
        return text.toString();
    }

    private void writeNewLine(FileOutputStream fileOutputStream, String data) throws IOException {
        fileOutputStream.write(data.getBytes(StandardCharsets.UTF_8));
        fileOutputStream.write(System.getProperty("line.separator").getBytes());
    }

    public Post getOldPost() {
        return post;
    }

    public PostItContainerOrganizer getOldPostIts() {
        return postIts;
    }

}