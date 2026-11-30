package org.uygar.postit.controllers.post.controller_utilities.controller_manager.initializers.settings;

import javafx.util.StringConverter;
import org.uygar.postit.controllers.post.PostController;
import org.uygar.postit.controllers.post.controller_utilities.controller_manager.PostControllerWrapper;
import org.uygar.postit.controllers.post.controller_utilities.controller_manager.initializers.TabInitializer;
import org.uygar.postit.post.properties.Sort;

public class PostSettingsInitializer extends PostControllerWrapper implements TabInitializer {

    public PostSettingsInitializer(PostController postController) {
        super(postController);
    }

    @Override
    public void initializeTab() {
        initSortMenuChoice();
        setInitialFields();
        postController.initExportFolder();
    }

    private void initSortMenuChoice() {
        postController.tipoOrdinamentoField.getItems().setAll(Sort.values());
        postController.tipoOrdinamentoField.setConverter(new StringConverter<>() {
            @Override
            public String toString(Sort sort) {
                return sort == null ? "" : sort.getName();
            }

            @Override
            public Sort fromString(String name) {
                return Sort.getSortBasedOnName(name);
            }
        });
    }

    public void setInitialFields() {
        postController.nomePostField.setText(postController.loadedPost.getName());
        postController.tipoOrdinamentoField.setValue(postController.loadedPost.getSortType());
    }

}
