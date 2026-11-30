package org.uygar.postit.data.structures;

import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import org.uygar.postit.data.database.DataMiner;
import org.uygar.postit.post.Post;
import org.uygar.postit.post.PostIt;
import org.uygar.postit.post.attachments.AttachmentStore;
import org.uygar.postit.post.attachments.ContentStore;
import org.uygar.postit.post.attachments.WebLink;
import org.uygar.postit.post.properties.Sort;
import org.uygar.postit.post.properties.converters.ConverterUtil;

import java.util.*;

public class PostItContainerOrganizer extends BaseDataContainer<PostIt> implements PostItContainer {

    private final Post fatherPost;
    public static final String POST_IT_TABLE_NAME = "postit";

    public PostItContainerOrganizer(Post fatherPost, DataMiner dataMiner) {
        super(dataMiner);
        this.fatherPost = fatherPost;
        load();
    }

    /** Reads the post-its of the post again from the database. */
    public void reload() {
        list.clear();
        load();
    }

    private void load() {
        loadDataFromTable(POST_IT_TABLE_NAME, Optional.of("postId=" + fatherPost.getId()));
        Map<String, Integer> attachments = AttachmentStore.counts(dataMiner);
        Set<String> documents = ContentStore.postItsWithDocument(dataMiner);
        Map<String, Integer> markups = AttachmentStore.markupCounts(dataMiner);
        Map<String, List<WebLink>> links = ContentStore.allLinks(dataMiner);
        list.forEach(postIt -> {
            String key = postIt.getDataCreazione().toString();
            postIt.setAttachmentCount(attachments.getOrDefault(key, 0));
            postIt.setHasDocument(documents.contains(key));
            postIt.setMarkupCount(markups.getOrDefault(key, 0));
            postIt.getLinks().setAll(links.getOrDefault(key, List.of()));
        });
    }

    @Override
    protected List<PostIt> parseFromAbstractSQLObject(Map<String, List<String>> stringMappedObj, int numOfElements) {
        return ConverterUtil.convertSQLResponseToPostIt(stringMappedObj, numOfElements);
    }

    @Override
    public void sortPostIts() {
        Sort sort = getSortType();
        sort.sort(list);
    }

    @Override
    public List<PostIt> getSorted() {
        sortPostIts();
        return list;
    }

    public Sort getSortType() {
        return fatherPost.getSortType();
    }

    public Post getFatherPost() {
        return fatherPost;
    }

}