package org.uygar.postit.controllers.post.controller_utilities.controller_manager.initializers.post;

import javafx.beans.value.ChangeListener;
import javafx.beans.value.ObservableValue;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.Region;
import javafx.util.StringConverter;
import org.uygar.postit.controllers.exception.WindowCoordinatesContainer;
import org.uygar.postit.controllers.exception.WrongFieldsException;
import org.uygar.postit.controllers.post.PostController;
import org.uygar.postit.controllers.post.controller_utilities.controller_manager.PostControllerWrapper;
import org.uygar.postit.controllers.post.controller_utilities.controller_manager.initializers.TabInitializer;
import org.uygar.postit.data.query_utils.QueryUtils;
import org.uygar.postit.post.PostIt;
import org.uygar.postit.post.properties.Sort;
import org.uygar.postit.post.quick.QuickAdd;
import org.uygar.postit.post.viewers.post.post_button.PostButton;
import org.uygar.postit.post.viewers.post_it.PostItGridViewer;
import org.uygar.postit.post.viewers.post_it.PostItGridViewer.StateFilter;

import java.time.LocalDateTime;

public class PostTabInitializer extends PostControllerWrapper implements TabInitializer {

    public PostTabInitializer(PostController postController) {
        super(postController);
    }

    @Override
    public void initializeTab() {
        initGridPane();
        initPostTitle();
        initToolbar();
        postController.srcBar.textProperty().addListener(this::onSearchTextChangeDoFilter);
        initSummary();
    }

    // "12 post-it · 3 da fare", and the counters of the chips, kept updated
    private void initSummary() {
        ObservableList<PostIt> postIts = postController.postItGrid.getPostItOrganizer().getObservableList();
        Runnable update = () -> {
            long todo = postIts.stream().filter(PostIt::isUndone).count();
            long expired = postIts.stream().filter(PostIt::isExpiredAndTodo).count();
            long done = postIts.size() - todo;
            String text = postIts.isEmpty() ? "Ancora nessun post-it" :
                    postIts.size() + " post-it · " + todo + " da fare" + (expired > 0 ? " · " + expired + " scaduti" : "");
            postController.postSummary.setText(text);
            chipCounts.forEach((filter, chip) -> {
                long count = filter == StateFilter.ALL ? postIts.size() : filter == StateFilter.TODO ? todo
                        : filter == StateFilter.EXPIRED ? expired : done;
                chip.setText(filter.label + "  " + count);
            });
        };
        ChangeListener<Object> onChange = (obs, oldVal, newVal) -> update.run();
        postIts.forEach(postIt -> {
            postIt.fattoProperty().addListener(onChange);
            postIt.dataScadenzaProperty().addListener(onChange);
        });
        postIts.addListener((ListChangeListener<PostIt>) change -> {
            while (change.next())
                change.getAddedSubList().forEach(postIt -> {
                    postIt.fattoProperty().addListener(onChange);
                    postIt.dataScadenzaProperty().addListener(onChange);
                });
            update.run();
        });
        update.run();
    }

    private final java.util.Map<StateFilter, ToggleButton> chipCounts = new java.util.EnumMap<>(StateFilter.class);

    // Chips (all / to do / expired / done), order of the post-its and cards or list
    private void initToolbar() {
        ToggleGroup chips = new ToggleGroup();
        for (StateFilter filter : StateFilter.values()) {
            ToggleButton chip = new ToggleButton(filter.label);
            chip.getStyleClass().add("chip");
            if (filter == StateFilter.EXPIRED) chip.getStyleClass().add("chip-danger");
            chip.setToggleGroup(chips);
            chip.setFocusTraversable(false);
            chip.setUserData(filter);
            chipCounts.put(filter, chip);
            postController.stateChips.getChildren().add(chip);
        }
        chipCounts.get(StateFilter.ALL).setSelected(true);
        chips.selectedToggleProperty().addListener((obs, oldToggle, toggle) -> {
            // A chip can't be unselected by clicking it again: back to "all"
            if (toggle == null) {
                chipCounts.get(StateFilter.ALL).setSelected(true);
                return;
            }
            postController.postItGrid.setStateFilter((StateFilter) toggle.getUserData());
        });

        postController.filterBadge.setVisible(false);
        postController.filterBadge.managedProperty().bind(postController.filterBadge.visibleProperty());
        postController.filterBadge.setOnMouseClicked(e -> postController.onFilterReset());
        Tooltip.install(postController.filterBadge, new Tooltip("Un filtro delle impostazioni del post nasconde "
                + "alcuni post-it. Clicca per rimuoverlo."));

        ComboBox<Sort> sortBox = postController.quickSortBox;
        sortBox.getItems().setAll(Sort.values());
        sortBox.setConverter(new StringConverter<>() {
            @Override
            public String toString(Sort sort) {
                return sort == null ? "" : "↕ " + sort.getName();
            }

            @Override
            public Sort fromString(String name) {
                return Sort.getSortBasedOnName(name);
            }
        });
        sortBox.setValue(postController.loadedPost.getSortType());
        sortBox.setFocusTraversable(false);
        sortBox.setTooltip(new Tooltip("Ordine dei post-it"));
        sortBox.valueProperty().addListener((obs, oldSort, sort) -> {
            if (sort == null || sort == postController.loadedPost.getSortType()) return;
            postController.loadedPost.setSortType(sort);
            QueryUtils.updatePostSortType(postController.dataMiner, sort, postController.loadedPost.getId());
            postController.tipoOrdinamentoField.setValue(sort);
            postController.postItGrid.refreshView();
        });
        postController.loadedPost.sortTypeProperty().addListener((obs, oldSort, sort) -> sortBox.setValue(sort));

        ToggleGroup view = new ToggleGroup();
        postController.cardsViewButton.setToggleGroup(view);
        postController.listViewButton.setToggleGroup(view);
        postController.cardsViewButton.setFocusTraversable(false);
        postController.listViewButton.setFocusTraversable(false);
        postController.cardsViewButton.setTooltip(new Tooltip("Post-it come schede colorate (Ctrl+L per cambiare)"));
        postController.listViewButton.setTooltip(new Tooltip("Una riga per post-it, per gestirne tanti (Ctrl+L per cambiare)"));
        postController.cardsViewButton.setOnAction(e -> postController.setRowMode(false));
        postController.listViewButton.setOnAction(e -> postController.setRowMode(true));
        boolean rowMode = PostController.savedRowMode();
        postController.postItGrid.setRowMode(rowMode);
        postController.listViewButton.setSelected(rowMode);
        postController.cardsViewButton.setSelected(!rowMode);

        // Esc empties the search, ↓ goes to the post-its
        postController.srcBar.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.ESCAPE && !postController.srcBar.getText().isEmpty()) {
                postController.srcBar.clear();
                event.consume();
            } else if (event.getCode() == KeyCode.DOWN || event.getCode() == KeyCode.ENTER) {
                postController.postItGrid.focusFirst();
                event.consume();
            }
        });
        initQuickAdd();
    }

    // One line -> one post-it: "domani 14:30 !8 #rosso Chiamare Luca // dettagli"
    private void initQuickAdd() {
        TextField field = postController.quickAddField;
        Label preview = postController.quickAddPreview;
        preview.managedProperty().bind(preview.visibleProperty());
        preview.setMinWidth(Region.USE_PREF_SIZE);
        preview.setVisible(false);
        field.textProperty().addListener((obs, oldText, text) -> {
            if (text == null || text.isBlank()) {
                preview.setVisible(false);
                return;
            }
            QuickAdd.Result result = QuickAdd.parse(text, LocalDateTime.now());
            preview.setText(result.title.isEmpty() ? "manca il titolo" : result.describe(LocalDateTime.now()));
            preview.setVisible(true);
        });
        field.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.ESCAPE) {
                field.clear();
                postController.postItGrid.requestFocus();
                event.consume();
            } else if (event.getCode() == KeyCode.DOWN) {
                postController.postItGrid.focusFirst();
                event.consume();
            }
        });
        field.setOnAction(event -> {
            QuickAdd.Result result = QuickAdd.parse(field.getText(), LocalDateTime.now());
            if (result.title.isEmpty()) return;
            // The field stays ready for the next one
            if (postController.postItGrid.create(result.title, result.text, result.due, result.priority, result.colore) != null)
                field.clear();
        });
        Tooltip.install(field, new Tooltip("Scrivi il titolo e, dove vuoi, quando e come:\n"
                + "  oggi, domani, dopodomani, stasera, lunedì…, 12/10, 12 ott, tra 3 giorni, +2h\n"
                + "  14:30, alle 9\n"
                + "  !1 … !10 priorità  (! = 7, !! = 8, !!! = 10)\n"
                + "  #rosso #arancione #giallo #verde #cyan #azzurro #blu #viola\n"
                + "  // dopo le due barre: il testo del post-it\n"
                + "Invio crea il post-it (Ctrl+N per tornare qui)."));
    }

    public void onSearchTextChangeDoFilter(ObservableValue<? extends String> obs, String oldVal, String newVal) {
        postController.postItGrid.setSearch(newVal);
    }

    private void initGridPane() {
        postController.postItGrid = new PostItGridViewer(postController.loadedPost, postController.dataMiner);

        postController.gridFatherScroll.setContent(postController.postItGrid);
        postController.postItGrid.minHeightProperty().bind(postController.gridFatherScroll.heightProperty().subtract(2));
        postController.gridFatherScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        // Rows of the list view are as wide as the visible board (not as the board, which grows with them)
        postController.gridFatherScroll.viewportBoundsProperty().addListener((obs, oldBounds, bounds) ->
                postController.postItGrid.setAvailableWidth(bounds.getWidth()));
    }

    private void initPostTitle() {
        postController.postTitle.textProperty().bind(postController.loadedPost.nameProperty());
        updateAvatar();
        postController.loadedPost.nameProperty().addListener((obs, oldName, newName) -> updateAvatar());
    }

    private void updateAvatar() {
        String name = postController.loadedPost.getName() == null ? "" : postController.loadedPost.getName().strip();
        postController.postAvatar.setText(name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase(java.util.Locale.ROOT));
        postController.postAvatar.setStyle("-fx-background-color: " + PostButton.colorOf(postController.loadedPost) + ";");
    }

    public void changePostBasedOnSettings() throws WrongFieldsException {
        if (postController.nomePostField.getText().isBlank()) {
            throw new WrongFieldsException("Il nome del post non può essere vuoto.",
                    new WindowCoordinatesContainer(postController.getStage()));
        }
        else if (nameMoreThan18Chars()) {
            throw new WrongFieldsException("Il nome deve avere al massimo 18 caratteri!",
                    new WindowCoordinatesContainer(postController.getStage()));
        }
        else if (nameAlreadyExists()) {
            throw new WrongFieldsException("Il post esiste già",
                    new WindowCoordinatesContainer(postController.getStage()));
        }
        else {
            updateViewPostName();
            updateViewPostSortType();
        }
    }

    private boolean nameAlreadyExists() {
        return !updatePostNameFromDB();
    }

    private boolean nameMoreThan18Chars() {
        return postController.nomePostField.getText().length() > 18;
    }

    private boolean updatePostNameFromDB() {
        return QueryUtils.updatePostName(postController.dataMiner, postController.nomePostField.getText(),
                postController.loadedPost.getId());
    }

    private void updateViewPostName() {
        postController.loadedPost.setName(postController.nomePostField.getText());
    }

    private void updateViewPostSortType() {
        Sort sortType = postController.tipoOrdinamentoField.getValue();
        if (sortType == null) return;
        postController.loadedPost.setSortType(sortType);
        QueryUtils.updatePostSortType(postController.dataMiner, sortType, postController.loadedPost.getId());
    }

}