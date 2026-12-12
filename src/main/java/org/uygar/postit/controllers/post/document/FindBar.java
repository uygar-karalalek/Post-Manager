package org.uygar.postit.controllers.post.document;

import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.web.WebView;

import java.util.Optional;
import java.util.function.Supplier;

/**
 * "Cerca nel documento" (Ctrl+F): finds text in the page and selects each match in turn.
 * It never changes the document: it only moves the selection, so nothing extra is ever saved.
 */
final class FindBar extends HBox {

    // Text of the page with a line break between paragraphs (so a match never joins two of them),
    // matches found in it, then the chosen one selected and scrolled into view. Returns "n/total".
    private static final String SCRIPT = String.join("\n",
            "window.__pmFind = function (q, cs, dir) {",
            "  var body = document.body; if (!body) return '0/0';",
            "  var blocks = /^(P|DIV|LI|H[1-6]|TD|TH|BLOCKQUOTE|PRE|TR|TABLE|UL|OL|BODY|SECTION|ARTICLE|HEADER|FOOTER|DL|DT|DD|FIGURE|FIGCAPTION|CAPTION)$/;",
            "  function blockOf(n) { var e = n.parentNode; while (e && e !== body && !(e.nodeType === 1 && blocks.test(e.nodeName))) e = e.parentNode; return e; }",
            "  var walker = document.createTreeWalker(body, NodeFilter.SHOW_TEXT, null, false);",
            "  var text = '', nodes = [], starts = [], lastBlock = null, n;",
            "  while ((n = walker.nextNode())) {",
            "    var p = n.parentNode.nodeName; if (p === 'SCRIPT' || p === 'STYLE') continue;",
            "    var b = blockOf(n); if (lastBlock !== null && b !== lastBlock) text += '\\n'; lastBlock = b;",
            "    nodes.push(n); starts.push(text.length); text += n.nodeValue;",
            "  }",
            "  function low(s) { if (cs) return s; var r = ''; for (var i = 0; i < s.length; i++) { var c = s.charAt(i).toLowerCase(); r += c.length === 1 ? c : s.charAt(i); } return r; }",
            "  var hay = low(text), needle = low(q), matches = [];",
            "  if (needle.length) { var i = hay.indexOf(needle); while (i >= 0) { matches.push(i); i = hay.indexOf(needle, i + needle.length); } }",
            "  if (!matches.length) return '0/0';",
            "  var sel = window.getSelection(), pos = -1;",
            "  if (sel.rangeCount) {",
            "    var r0 = sel.getRangeAt(0), k = nodes.indexOf(r0.startContainer);",
            "    if (k >= 0) pos = starts[k] + r0.startOffset;",
            "    else for (var j = 0; j < nodes.length; j++) { try { if (r0.comparePoint(nodes[j], 0) >= 0) { pos = starts[j]; break; } } catch (e) {} }",
            "  }",
            "  var idx = -1, m;",
            "  if (dir === 0) { for (m = 0; m < matches.length; m++) if (matches[m] >= pos) { idx = m; break; } if (idx < 0) idx = 0; }",
            "  else if (dir > 0) { for (m = 0; m < matches.length; m++) if (matches[m] > pos) { idx = m; break; } if (idx < 0) idx = 0; }",
            "  else { for (m = matches.length - 1; m >= 0; m--) if (matches[m] < pos) { idx = m; break; } if (idx < 0) idx = matches.length - 1; }",
            "  function at(off, end) { for (var k = 0; k < nodes.length; k++) { var len = nodes[k].nodeValue.length;",
            "      if (off >= starts[k] && (end ? off <= starts[k] + len : off < starts[k] + len)) return [nodes[k], off - starts[k]]; } return null; }",
            "  var s = at(matches[idx], false), e = at(matches[idx] + needle.length, true);",
            "  if (s && e) {",
            "    var range = document.createRange(); range.setStart(s[0], s[1]); range.setEnd(e[0], e[1]);",
            "    sel.removeAllRanges(); sel.addRange(range);",
            "    var rect = range.getBoundingClientRect();",
            "    if (rect.top < 40 || rect.bottom > window.innerHeight - 40) window.scrollBy(0, rect.top - window.innerHeight / 3);",
            "  }",
            "  return (idx + 1) + '/' + matches.length;",
            "};");

    /** Finds the query: returns "n/total" ("0/0" when nothing). dir: 1 next, -1 previous, 0 the current one. */
    interface Finder {
        String find(String query, boolean matchCase, int dir);
    }

    private final Finder finder;
    private final Runnable onHide;
    private final Runnable focusPage;
    private final TextField field = new TextField();
    private final CheckBox matchCase = new CheckBox("Maiuscole/minuscole");
    private final Label result = new Label();

    FindBar(Supplier<Optional<WebView>> page, Runnable focusPage) {
        this(pageFinder(page), () -> {
        }, focusPage);
    }

    /** A bar with its own way of finding (the board marks the matches itself); {@code onHide} clears the marks. */
    FindBar(Finder finder, Runnable onHide, Runnable focusPage) {
        super(8);
        this.finder = finder;
        this.onHide = onHide;
        this.focusPage = focusPage;
        getStyleClass().add("find-bar");
        setAlignment(Pos.CENTER_LEFT);
        setStyle("-fx-padding: 6 12 6 12;");

        Label label = new Label("Cerca:");
        field.setPromptText("Testo da cercare");
        field.setPrefColumnCount(26);
        field.textProperty().addListener((obs, old, text) -> find(0));
        field.addEventHandler(KeyEvent.KEY_PRESSED, event -> {
            if (event.getCode() == KeyCode.ENTER) {
                find(event.isShiftDown() ? -1 : 1);
                event.consume();
            } else if (event.getCode() == KeyCode.ESCAPE) {
                hide();
                event.consume();
            }
        });
        matchCase.setFocusTraversable(false);
        matchCase.setOnAction(e -> find(0));

        Button previous = button("▲", "Precedente (Maiusc+Invio, Maiusc+F3)", () -> find(-1));
        Button next = button("▼", "Successivo (Invio, F3)", () -> find(1));
        HBox arrows = new HBox(previous, next);
        arrows.getStyleClass().add("segmented");
        Button close = button("✕", "Chiudi la ricerca (Esc)", this::hide);
        result.getStyleClass().add("muted");
        result.setMinWidth(110);

        getChildren().addAll(label, field, arrows, result, matchCase, close);
        setVisible(false);
        setManaged(false);
    }

    private static Button button(String text, String tooltip, Runnable action) {
        Button button = new Button(text);
        button.setTooltip(new Tooltip(tooltip));
        button.setFocusTraversable(false);
        button.setOnAction(e -> action.run());
        return button;
    }

    /** Opens the bar (with the selected text, if any) and puts the cursor in it. */
    void show(String selected) {
        setManaged(true);
        setVisible(true);
        if (selected != null && !selected.isBlank() && !selected.contains("\n") && selected.length() <= 200)
            field.setText(selected.strip());
        field.requestFocus();
        field.selectAll();
        if (!field.getText().isEmpty()) find(0);
    }

    void hide() {
        setVisible(false);
        setManaged(false);
        result.setText("");
        onHide.run();
        focusPage.run(); // back in the text, with the match found still selected
    }

    boolean isOpen() {
        return isVisible();
    }

    boolean hasFocus() {
        return isOpen() && field.getScene() != null && field.getScene().getFocusOwner() == field;
    }

    /** dir: 1 next, -1 previous, 0 the match where the cursor is (while typing) */
    void find(int dir) {
        String query = field.getText();
        if (query.isEmpty()) {
            result.setText("");
            field.setStyle("");
            onHide.run();
            return;
        }
        String answer;
        try {
            answer = finder.find(query, matchCase.isSelected(), dir);
        } catch (RuntimeException e) {
            answer = "0/0";
        }
        String[] parts = String.valueOf(answer).split("/");
        boolean found = parts.length == 2 && !parts[1].equals("0");
        result.setText(found ? parts[0] + " di " + parts[1] : "Nessun risultato");
        field.setStyle(found ? "" : "-fx-background-color: #f6d5d5; -fx-text-fill: #7a1c1c;");
    }

    private static Finder pageFinder(Supplier<Optional<WebView>> page) {
        return (query, matchCase, dir) -> String.valueOf(page.get().map(view -> {
            view.getEngine().executeScript(SCRIPT);
            return view.getEngine().executeScript("window.__pmFind(" + jsString(query) + ", " + matchCase + ", " + dir + ")");
        }).orElse("0/0"));
    }

    static String jsString(String value) {
        StringBuilder out = new StringBuilder("'");
        for (char c : value.toCharArray()) {
            if (c == '\\' || c == '\'') out.append('\\').append(c);
            else if (c < 0x20 || c == 0x2028 || c == 0x2029) out.append(String.format("\\u%04x", (int) c));
            else out.append(c);
        }
        return out.append('\'').toString();
    }
}
