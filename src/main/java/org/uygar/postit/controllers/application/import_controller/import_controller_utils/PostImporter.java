package org.uygar.postit.controllers.application.import_controller.import_controller_utils;

import javafx.stage.Window;
import org.uygar.postit.Main;
import org.uygar.postit.controllers.ControllerType;
import org.uygar.postit.controllers.application.utils.Dialogs;
import org.uygar.postit.controllers.loader.WindowLoader;
import org.uygar.postit.data.database.DataMiner;
import org.uygar.postit.data.query_utils.QueryUtils;
import org.uygar.postit.data.recoveries.post.recovery_folder.reader.RecoveryPostReader;
import org.uygar.postit.post.Post;
import org.uygar.postit.post.PostIt;
import org.uygar.postit.post.attachments.AttachmentStore;
import org.uygar.postit.post.attachments.ContentStore;
import org.uygar.postit.post.viewers.post.PostGridViewer;

import java.util.List;

/**
 * Imports an exported post (and its post-its) into the database and the main window.
 */
public final class PostImporter {

    private PostImporter() {
    }

    /** @return true if the post has been imported */
    public static boolean importPost(RecoveryPostReader reader, PostGridViewer postGridViewer, DataMiner dataMiner, Window owner) {
        Post newPost = reader.getNewPost();
        List<PostIt> newPostIts = reader.getNewPostIts();

        // HIDE ALL POST-IT PAGES BEFORE THE IMPORT
        WindowLoader.hideAllControllersWindowsOfType(ControllerType.POSTIT);

        if (!QueryUtils.tryCreateNewPostOnDB(dataMiner, newPost)) {
            Dialogs.error(owner, "Impossibile importare \"" + newPost.getName() + "\"",
                    "Esiste già un post con questo nome. Rinomina o elimina quello esistente e riprova.");
            return false;
        }
        int newPostID = QueryUtils.getLastCreatedPostId(dataMiner);

        // SET THE ID OF POST BECAUSE THE POST-ITS ORGANIZER RETRIEVES
        // POST-ITS FROM DB BASED ON THAT DATA OF FATHER POST!
        newPost.setId(newPostID);

        int failed = 0;
        for (PostIt postIt : newPostIts) {
            postIt.setPostFatherId(newPostID);
            if (!QueryUtils.tryCreateNewPostItOnDB(dataMiner, postIt)) failed++;
            else {
                String creationDate = postIt.getDataCreazione().toString();
                reader.getAttachmentsOf(postIt).forEach(file -> AttachmentStore.add(dataMiner, creationDate, file));
                if (!reader.getDocumentOf(postIt).isBlank())
                    ContentStore.saveDocument(dataMiner, creationDate, reader.getDocumentOf(postIt));
                if (!reader.getLinksOf(postIt).isEmpty())
                    ContentStore.saveLinks(dataMiner, creationDate, reader.getLinksOf(postIt));
            }
        }
        postGridViewer.postOrganizer.add(newPost);
        Main.notifyDataChanged();

        if (failed > 0)
            Dialogs.error(owner, "Importazione parziale", failed + " post-it non sono stati importati "
                    + "perché esistono già (probabilmente il post era già stato importato).");
        return true;
    }

}
