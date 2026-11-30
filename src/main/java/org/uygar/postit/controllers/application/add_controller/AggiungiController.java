package org.uygar.postit.controllers.application.add_controller;

import javafx.beans.binding.Bindings;
import javafx.css.PseudoClass;
import javafx.fxml.FXML;
import javafx.fxml.Initializable;
import javafx.scene.control.*;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import javafx.util.StringConverter;
import org.uygar.postit.controllers.BaseController;
import org.uygar.postit.controllers.exception.WindowCoordinatesContainer;
import org.uygar.postit.controllers.exception.WrongFieldsException;
import org.uygar.postit.data.database.DataMiner;
import org.uygar.postit.post.Post;
import org.uygar.postit.post.properties.Sort;
import org.uygar.postit.post.viewers.post.PostGridViewer;

import java.net.URL;
import java.time.LocalDateTime;
import java.util.ResourceBundle;

import static org.uygar.postit.controllers.exception.WrongFieldsException.*;
import static org.uygar.postit.data.query_utils.QueryUtils.*;

public class AggiungiController extends BaseController implements Initializable {

    @FXML
    public VBox add;

    @FXML
    TextField nomePostField;

    @FXML
    Button btnOk, btnAnnulla;

    @FXML
    ComboBox<Sort> sortType;

    @FXML
    Label nameCounter;

    public static final int MAX_NAME_LENGTH = 18;

    DataMiner dataMiner = new DataMiner();

    PostGridViewer postGridViewer;

    @Override
    public void initialize(URL url, ResourceBundle resourceBundle) {
        initSortChoice();
    }

    private void initSortChoice() {
        sortType.getItems().setAll(Sort.values());
        sortType.setConverter(new StringConverter<>() {
            @Override
            public String toString(Sort sort) {
                return sort == null ? "" : sort.getName();
            }

            @Override
            public Sort fromString(String name) {
                return Sort.getSortBasedOnName(name);
            }
        });
        sortType.setValue(Sort.DATE_AND_UNDONE);

        nameCounter.textProperty().bind(Bindings.createStringBinding(() ->
                nomePostField.getLength() + " / " + MAX_NAME_LENGTH + " caratteri", nomePostField.textProperty()));
        nomePostField.textProperty().addListener((obs, oldText, text) ->
                nameCounter.pseudoClassStateChanged(PseudoClass.getPseudoClass("error"), text.trim().length() > MAX_NAME_LENGTH));
    }

    @FXML
    public void onOk() throws WrongFieldsException {
        String name = nomePostField.getText();
        Sort sortingType = this.sortType.getValue();

        Post post = new Post(null, name, LocalDateTime.now(), sortingType);

        Window currentWindow = this.add.getScene().getWindow();
        WindowCoordinatesContainer coordinates = new WindowCoordinatesContainer(currentWindow);

        throwWrongFieldExceptionIf(name.isBlank(), "Dai un nome al post.", coordinates);
        throwWrongFieldExceptionIf(name.trim().length() > MAX_NAME_LENGTH,
                "Il nome può avere al massimo " + MAX_NAME_LENGTH + " caratteri.", coordinates);
        throwWrongFieldExceptionIf(sortingType == null, "Scegli come ordinare i post-it.", coordinates);

        boolean notCreatedCorrectly = !(tryCreateNewPostOnDB(dataMiner, post));
        throwWrongFieldExceptionIf(notCreatedCorrectly, "Esiste già un post chiamato \"" + name.trim() + "\".", coordinates);

        addPostToViewAndUpdate(new Post(getLastCreatedPostId(dataMiner), name.trim(), post.getCreationDate(), sortingType));
    }

    private void addPostToViewAndUpdate(Post post) {
        this.postGridViewer.postOrganizer.add(post);
        this.add.getScene().getWindow().hide();
    }

    @FXML
    public void onAnnulla() {
        add.getScene().getWindow().hide();
    }

    public void setPostGridViewer(PostGridViewer postGridViewer) {
        this.postGridViewer = postGridViewer;
    }

}