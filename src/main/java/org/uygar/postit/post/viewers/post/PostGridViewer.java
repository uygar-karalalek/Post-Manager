package org.uygar.postit.post.viewers.post;

import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.collections.ListChangeListener;
import javafx.scene.Node;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.VBox;
import org.uygar.postit.data.database.DataMiner;
import org.uygar.postit.data.structures.PostContainerOrganizer;
import org.uygar.postit.post.Post;
import org.uygar.postit.post.viewers.post.post_button.ButtonOrganizer;
import org.uygar.postit.post.viewers.post.post_button.PostButton;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * The list of posts in the sidebar of the main window. One click shows the post-its
 * of a post next to it; the arrow keys and Ctrl+1..9 move between posts.
 */
public class PostGridViewer extends VBox {

    public PostContainerOrganizer postOrganizer;
    public ButtonOrganizer buttonOrganizer;
    public ObjectProperty<Post> selected = new SimpleObjectProperty<>();

    private Predicate<Post> condition = post -> true;

    public PostGridViewer(PostContainerOrganizer postOrganizer) {
        this.setId("postGridViewer");
        this.setSpacing(2);
        this.postOrganizer = postOrganizer;
        this.buttonOrganizer = new ButtonOrganizer(postOrganizer);
        this.postOrganizer.getPostList().addListener(this::onPostListChanged);
        this.selected.addListener((obs, oldPost, newPost) -> rows().forEach(row -> row.setSelected(row.getPost().equals(newPost))));
        showPostsByCondition(condition);
    }

    private void showPostsByCondition(Predicate<Post> predicate) {
        this.condition = predicate;
        this.getChildren().clear();
        int number = 0;
        for (PostButton row : buttonOrganizer) {
            if (predicate.test(row.getPost())) {
                initRow(row);
                row.setShortcut(++number);
                this.getChildren().add(row);
            }
        }
    }

    public void onPostListChanged(ListChangeListener.Change<? extends Post> change) {
        showPostsByCondition(condition);
    }

    public void filterPostsNameContaining(String letters) {
        showPostsByCondition(post -> post.getName().toLowerCase().contains(letters.toLowerCase()));
    }

    public void filterPostsByUnionPredicates(Predicate<Post> predicate) {
        showPostsByCondition(predicate);
    }

    private void initRow(PostButton row) {
        row.setSelected(row.getPost().equals(selected.get()));
        row.setMaxWidth(Double.MAX_VALUE);
        if (row.getProperties().containsKey("initialized")) return;
        row.getProperties().put("initialized", true);
        row.addEventHandler(MouseEvent.MOUSE_CLICKED, event -> {
            if (event.getButton() == MouseButton.PRIMARY) selected.set(row.getPost());
        });
    }

    /** Selects the post as if its row had been clicked. */
    public void openPost(Post post) {
        selected.set(post == null ? null : canonical(post));
    }

    // The instance shown in the list: renaming or deleting it updates the list
    private Post canonical(Post post) {
        for (PostButton row : buttonOrganizer)
            if (row.getPost().equals(post)) return row.getPost();
        return post;
    }

    public void noPostSelected() {
        this.selected.set(null);
    }

    /** The visible posts, in the order of the list. */
    public List<Post> visiblePosts() {
        return rows().stream().map(PostButton::getPost).collect(Collectors.toList());
    }

    /** Moves the selection up (-1) or down (+1) in the visible list. */
    public void selectRelative(int step) {
        List<Post> posts = visiblePosts();
        if (posts.isEmpty()) return;
        int index = posts.indexOf(selected.get());
        int next = index < 0 ? (step > 0 ? 0 : posts.size() - 1) : Math.floorMod(index + step, posts.size());
        selected.set(posts.get(next));
    }

    /** Selects the n-th visible post (1-based), as with Ctrl+1..9. */
    public void selectNumber(int number) {
        List<Post> posts = visiblePosts();
        if (number >= 1 && number <= posts.size()) selected.set(posts.get(number - 1));
    }

    public Optional<Post> firstVisible() {
        return visiblePosts().stream().findFirst();
    }

    /** Updates the "to do" and "expired" counters of every post with one query. */
    public void refreshCounts(DataMiner dataMiner) {
        String now = LocalDateTime.now().toString();
        Map<Integer, int[]> counts = new java.util.HashMap<>();
        for (Map<String, String> row : dataMiner.queryRows(
                "SELECT postId, SUM(CASE WHEN done IS NULL OR done <> 'true' THEN 1 ELSE 0 END) AS todo, " +
                        "SUM(CASE WHEN (done IS NULL OR done <> 'true') AND endDate IS NOT NULL AND endDate <> '' " +
                        "AND endDate < ? THEN 1 ELSE 0 END) AS expired FROM postit GROUP BY postId", now)) {
            try {
                counts.put(Integer.parseInt(row.get("postId")),
                        new int[]{Integer.parseInt(row.get("todo")), Integer.parseInt(row.get("expired"))});
            } catch (NumberFormatException ignored) {
            }
        }
        for (PostButton row : buttonOrganizer) {
            int[] count = counts.getOrDefault(row.getPost().getId(), new int[]{0, 0});
            row.setCounts(count[0], count[1]);
        }
    }

    public int findPostIndexInViewList(Post post) {
        return visiblePosts().indexOf(post);
    }

    public void enablePostApplicationButton(Post post) {
    }

    private List<PostButton> rows() {
        return getChildren().stream().filter(node -> node instanceof PostButton)
                .map(node -> (PostButton) node).collect(Collectors.toList());
    }

    public Optional<Node> rowOf(Post post) {
        return rows().stream().filter(row -> row.getPost().equals(post)).map(row -> (Node) row).findFirst();
    }

}
