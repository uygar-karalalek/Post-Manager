package org.uygar.postit.data.recoveries.post.recovery_folder.reader;

import org.jetbrains.annotations.NotNull;
import org.uygar.postit.data.recoveries.post.recovery_folder.RecoveryFolder;
import org.uygar.postit.post.Post;
import org.uygar.postit.post.PostIt;
import org.uygar.postit.post.properties.Colore;
import org.uygar.postit.post.properties.Sort;

import org.uygar.postit.data.recoveries.post.recovery_folder.writer.RecoveryWriter;
import org.uygar.postit.post.attachments.WebLink;

import java.io.*;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.stream.Collectors;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

public class RecoveryPostReader extends RecoveryFolder {

    private File postFile;
    private final List<File> postItFiles = new ArrayList<>();

    private Post newPost;
    private final List<PostIt> newPostIts = new ArrayList<>();
    private final List<List<Path>> attachments = new ArrayList<>();
    private final List<String> documents = new ArrayList<>();
    private final List<List<WebLink>> links = new ArrayList<>();

    // The path name must follow this signature: recovery_<post-name>_<current-time-stamp>
    public RecoveryPostReader(@NotNull String pathname) throws IllegalArgumentException, IOException {
        super(pathname);
        readPostFile();
        readPostItFiles();
    }

    private void readPostFile() throws IOException {
        postFile = new File(this.getAbsolutePath() + "/post.txt");
        FileInputStream fio = new FileInputStream(postFile);
        this.readPostFileAndInit(fio);
    }

    private void readPostFileAndInit(FileInputStream fileInputStream) throws IOException {
        BufferedReader bufferedReader = new BufferedReader(new InputStreamReader(fileInputStream, java.nio.charset.StandardCharsets.UTF_8));
        String postName = bufferedReader.readLine();
        Sort postSort = Sort.valueOf(bufferedReader.readLine());
        LocalDateTime postCreationDate = LocalDateTime.parse(bufferedReader.readLine());
        LocalDateTime lastModifiedDate = LocalDateTime.parse(bufferedReader.readLine());

        // Right order: id, creationDate, name, sort, lastModifiedDate
        this.newPost = new Post(-1, postName, postCreationDate, lastModifiedDate, postSort);

        bufferedReader.close();
    }

    private void readPostItFiles() {
        try {
            // Only postit_N.txt are post-its: the folder may also contain their attachments
            String[] names = this.list();
            long postItCount = names == null ? 0 : Arrays.stream(names).filter(name -> name.matches("postit_\\d+\\.txt")).count();
            for (int i = 0; i < postItCount; i++) {
                File currPostItFile = new File(this.getAbsolutePath() + "/postit_" + i + ".txt");
                this.readPostItFileAndInit(currPostItFile);
                this.postItFiles.add(currPostItFile);
                this.attachments.add(attachmentsOf(i));
                this.documents.add(documentOf(i));
                this.links.add(linksOf(i));
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    private List<Path> attachmentsOf(int postItIndex) {
        File folder = new File(this.getAbsolutePath() + "/postit_" + postItIndex + RecoveryWriter.ATTACHMENTS_SUFFIX);
        File[] files = folder.listFiles(File::isFile);
        if (files == null) return List.of();
        return Arrays.stream(files).sorted().map(File::toPath).collect(Collectors.toList());
    }

    private String documentOf(int postItIndex) {
        File file = new File(this.getAbsolutePath() + "/postit_" + postItIndex + RecoveryWriter.DOCUMENT_SUFFIX);
        try {
            return file.isFile() ? java.nio.file.Files.readString(file.toPath(), java.nio.charset.StandardCharsets.UTF_8) : "";
        } catch (IOException e) {
            return "";
        }
    }

    private List<WebLink> linksOf(int postItIndex) {
        File file = new File(this.getAbsolutePath() + "/postit_" + postItIndex + RecoveryWriter.LINKS_SUFFIX);
        List<WebLink> result = new ArrayList<>();
        if (!file.isFile()) return result;
        try {
            for (String line : java.nio.file.Files.readAllLines(file.toPath(), java.nio.charset.StandardCharsets.UTF_8)) {
                if (line.isBlank()) continue;
                String[] parts = line.split("\t", 2);
                result.add(new WebLink(-1, parts[0], parts.length > 1 && !parts[1].isBlank() ? parts[1] : null));
            }
        } catch (IOException ignored) {
        }
        return result;
    }

    public String getDocumentOf(PostIt postIt) {
        int index = newPostIts.indexOf(postIt);
        return index < 0 || index >= documents.size() ? "" : documents.get(index);
    }

    public List<WebLink> getLinksOf(PostIt postIt) {
        int index = newPostIts.indexOf(postIt);
        return index < 0 || index >= links.size() ? List.of() : links.get(index);
    }

    /** The files attached to one of the post-its returned by {@link #getNewPostIts()}. */
    public List<Path> getAttachmentsOf(PostIt postIt) {
        int index = newPostIts.indexOf(postIt);
        return index < 0 || index >= attachments.size() ? List.of() : attachments.get(index);
    }

    private void readPostItFileAndInit(File postItFile) throws IOException {
        FileInputStream fis = new FileInputStream(postItFile);
        InputStreamReader isr = new InputStreamReader(fis, java.nio.charset.StandardCharsets.UTF_8);
        BufferedReader bufferedReader = new BufferedReader(isr);

        String postItTitle = bufferedReader.readLine();
        LocalDateTime postItCreationDate = LocalDateTime.parse(bufferedReader.readLine());
        String postItText = RecoveryWriter.unescape(bufferedReader.readLine());
        LocalDateTime postItEndDate = LocalDateTime.parse(bufferedReader.readLine());
        int postItPriority = Integer.parseInt(bufferedReader.readLine());
        boolean postItDone = Boolean.parseBoolean(bufferedReader.readLine());
        Colore postItColore = Colore.valueOf(bufferedReader.readLine());

        newPostIts.add(new PostIt(-1, -1
                , postItDone
                , postItTitle
                , postItText
                , postItCreationDate, postItEndDate
                , postItColore
                , postItPriority));

        bufferedReader.close();
    }

    public static boolean existsPostRecoveryFile(String path) {
        return new File(path + "/post.txt").exists();
    }

    public static boolean doesNotExist(String path) {
        return !existsPostRecoveryFile(path);
    }

    public Post getNewPost() {
        return newPost;
    }

    public List<PostIt> getNewPostIts() {
        return newPostIts;
    }

}