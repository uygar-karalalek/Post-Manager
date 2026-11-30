package org.uygar.postit.controllers.post.document;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The HTML of a post-it document. Only the body written by the user matters: the
 * page style is added every time, so the document looks like a sheet of paper
 * both in the editor and in the viewer.
 */
public final class DocumentHtml {

    private static final Pattern BODY = Pattern.compile("<body[^>]*>(.*)</body>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    private static final String PAGE_STYLE =
            "html { background: #e7e9ee; }" +
            "body { background: white; color: #1d2127; max-width: 700px; min-height: 950px;" +
            "  margin: 28px auto 60px auto; padding: 64px 76px; box-shadow: 0 2px 14px rgba(0,0,0,0.22);" +
            "  font-family: 'Liberation Serif', 'DejaVu Serif', Georgia, serif; font-size: 16px; line-height: 1.55; }" +
            "h1, h2, h3, h4 { font-family: 'Noto Sans', 'DejaVu Sans', Arial, sans-serif; line-height: 1.25; margin: 0.8em 0 0.4em; }" +
            "h1 { font-size: 2em; } h2 { font-size: 1.5em; } h3 { font-size: 1.2em; }" +
            "p { margin: 0 0 0.7em; }" +
            "a { color: #2d5cc4; }" +
            "img { max-width: 100%; height: auto; }" +
            "table { border-collapse: collapse; width: 100%; margin: 0.6em 0; }" +
            "td, th { border: 1px solid #b9bec8; padding: 6px 9px; vertical-align: top; }" +
            "th { background: #f1f3f6; font-weight: bold; text-align: left; }" +
            "hr { border: none; border-top: 1px solid #c9cdd5; margin: 1.2em 0; }" +
            "blockquote { border-left: 4px solid #d5d9e0; margin: 0.6em 0; padding-left: 14px; color: #555b66; }" +
            // "Pagina intera": the text uses the whole window instead of a sheet of paper
            "html.full-page { background: white; }" +
            "html.full-page body { max-width: none; margin: 0; min-height: 100vh; box-shadow: none;" +
            "  padding: 40px 7vw 80px 7vw; box-sizing: border-box; }";

    // The viewer is narrower than the editor window: a slightly smaller page
    private static final String VIEW_STYLE = "body { min-height: 600px; margin-top: 20px; }";

    private DocumentHtml() {
    }

    /** The body of a stored or edited document. */
    public static String bodyOf(String html) {
        if (html == null) return "";
        Matcher matcher = BODY.matcher(html);
        return matcher.find() ? matcher.group(1).strip() : html.strip();
    }

    /** A full page for the editor (editing = true) or for storing and viewing. */
    public static String page(String body, boolean editing) {
        return "<html><head><meta charset=\"utf-8\"><style>" + PAGE_STYLE + (editing ? "" : VIEW_STYLE)
                + "</style></head><body>" + body + "</body></html>";
    }

    /** A page that stands on its own, e.g. exported to a file. */
    public static String standalone(String title, String body) {
        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>" + escape(title) + "</title><style>"
                + PAGE_STYLE + "</style></head><body>" + body + "</body></html>";
    }

    public static boolean isEmpty(String body) {
        return body == null || body.replaceAll("<[^>]+>", "").replace("&nbsp;", "").isBlank()
                && !body.toLowerCase().contains("<img");
    }

    public static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

}
