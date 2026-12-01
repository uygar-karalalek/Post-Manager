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
            "  padding: 40px 7vw 80px 7vw; box-sizing: border-box; }" +
            // Editor only (classes set by the editor, never stored): dark page. Text that carries its own
            // colors (pasted from a website with a white or cream background and near-black text,
            // highlights, colored words) gets dark versions of them from DARK_SCRIPT.
            "html.dark { background: #14161b; }" +
            "html.dark body { background: #1e2128; color: #dfe3ea; box-shadow: 0 2px 24px rgba(0,0,0,0.6); }" +
            "html.dark.full-page { background: #1e2128; }" +
            "html.dark a { color: #8ab4ff; }" +
            "html.dark td, html.dark th { border-color: #3a404b; }" +
            "html.dark th { background: #262a33; }" +
            "html.dark hr { border-top-color: #3a404b; }" +
            "html.dark blockquote { border-left-color: #3a404b; color: #a9b0bc; }" +
            // Editor only: big soft shapes on both sides of the sheet. Each side is a fixed strip next to
            // the sheet (an element the editor adds after the body: never saved) and only the shapes inside
            // it move (AMBIENT_SCRIPT), so moving them repaints the strips only, never the sheet.
            "html.ambient body { position: relative; z-index: 1; }" +
            "html .pm-amb { display: none; }" +
            "html.ambient .pm-amb { display: block; position: fixed; z-index: 0; pointer-events: none;" +
            "  top: 0; bottom: 0; width: calc(50vw - 446px); }" +
            "html.ambient #pm-amb-l { left: 0; }" +
            "html.ambient #pm-amb-r { right: 0; }" +
            "html.ambient.full-page .pm-amb { display: none; }" +
            "";

    /**
     * Moves the shapes of html.ambient about 8 times a second: their centres and sizes drift on slow waves
     * that never repeat exactly. (A CSS animation would repaint the page 60 times a second: a whole
     * processor core.) It changes only two elements outside the body; the body, which is what is saved, is
     * never touched.
     */
    public static final String AMBIENT_SCRIPT =
            // the mark is on the document: when the editor loads the text again (a new document) it starts again
            "(function(){ if (document.__pmAmbient) return; document.__pmAmbient = true;" +
            " var start = Date.now() - Math.random() * 600000;" +
            " function w(t, p, f) { return Math.sin(t / p + f); }" +
            " function blob(t, rx, ry, cx, cy, p, f, rgba) {" +
            "  var x = cx + 22 * w(t, p, f) + 9 * w(t, p * .43, f * 2.1), y = cy + 18 * w(t, p * 1.27, f + 1.7) + 7 * w(t, p * .51, f * 3.3);" +
            "  var sx = rx * (1 + .18 * w(t, p * .83, f + .9)), sy = ry * (1 + .15 * w(t, p * .67, f + 2.4));" +
            "  return 'radial-gradient(' + sx.toFixed(1) + '% ' + sy.toFixed(1) + '% at ' + x.toFixed(2) + '% ' + y.toFixed(2) + '%, rgba(' + rgba + '), rgba(' + rgba.replace(/[^,]*$/, '0') + ') 72%)';" +
            " }" +
            // the strips are children of <html> after <body>: the editor saves only the body
            " function strip(id) { var e = document.getElementById(id);" +
            "  if (!e) { e = document.createElement('div'); e.id = id; e.className = 'pm-amb'; document.documentElement.appendChild(e); }" +
            "  return e; }" +
            " function tick() {" +
            "  var root = document.documentElement; if (!root) return;" +
            "  var c = ' ' + root.className + ' '; if (c.indexOf(' ambient ') < 0 || c.indexOf(' full-page ') >= 0) return;" +
            "  var dark = c.indexOf(' dark ') >= 0, t = (Date.now() - start) / 1000;" +
            "  var L = dark ? ['70,95,255,0.34', '140,60,255,0.28', '0,150,255,0.22'] : ['110,150,255,0.42', '190,140,255,0.36', '120,210,255,0.30'];" +
            "  var R = dark ? ['255,80,120,0.24', '0,190,160,0.26', '255,120,40,0.18'] : ['255,170,140,0.40', '120,215,185,0.36', '255,140,200,0.28'];" +
            "  strip('pm-amb-l').style.background = blob(t, 95, 30, 45, 25, 23, 0, L[0]) + ',' + blob(t, 85, 26, 55, 62, 29, 2, L[1]) + ',' + blob(t, 80, 24, 40, 88, 19, 4, L[2]);" +
            "  strip('pm-amb-r').style.background = blob(t, 95, 30, 55, 30, 26, 1, R[0]) + ',' + blob(t, 85, 27, 45, 65, 21, 3, R[1]) + ',' + blob(t, 80, 24, 60, 90, 31, 5, R[2]);" +
            " }" +
            " tick(); setInterval(tick, 125);" +
            "})();";

    /** The marks DARK_SCRIPT puts on colored text while the page is dark: never part of what is saved. */
    private static final Pattern DARK_MARK = Pattern.compile(" data-pm-dk=\"\\d+\"");

    /**
     * Dark page: every piece of text with its own colors gets a dark version of them (lightness turned
     * around, hue kept): white/cream backgrounds become dark, near-black text light, a yellow highlight a
     * deep yellow with light text. The pieces are marked with data-pm-dk (removed from what is saved, see
     * {@link #bodyOf}) and the colors go in a style element in the head. Recomputed when the text changes.
     * pmDark(true/false) switches it.
     */
    public static final String DARK_SCRIPT =
            "(function(){ if (document.__pmDarkReady) return; document.__pmDarkReady = true;" +
            " var probe = null, timer = null, observer = null;" +
            " function rgb(value) {" +
            "  if (!value) return null;" +
            "  if (!probe) { probe = document.createElement('i'); probe.style.display = 'none'; document.documentElement.appendChild(probe); }" +
            "  probe.style.color = ''; probe.style.color = value;" +
            "  var m = getComputedStyle(probe).color.match(/rgba?\\(([\\d.]+),\\s*([\\d.]+),\\s*([\\d.]+)(?:,\\s*([\\d.]+))?/);" +
            "  if (!m || (m[4] !== undefined && +m[4] === 0)) return null;" +
            "  return [m[1] / 255, m[2] / 255, m[3] / 255, m[4] === undefined ? 1 : +m[4]]; }" +
            " function hsl(c) { var r = c[0], g = c[1], b = c[2], max = Math.max(r, g, b), min = Math.min(r, g, b), l = (max + min) / 2, h = 0, s = 0;" +
            "  if (max !== min) { var d = max - min; s = l > .5 ? d / (2 - max - min) : d / (max + min);" +
            "   h = max === r ? (g - b) / d + (g < b ? 6 : 0) : max === g ? (b - r) / d + 2 : (r - g) / d + 4; h *= 60; }" +
            "  return [h, s, l]; }" +
            // same amount of color at the new lightness (a barely tinted cream stays barely tinted)
            " function css(c, l, a) { var o = hsl(c), chroma = Math.max(c[0], c[1], c[2]) - Math.min(c[0], c[1], c[2]);" +
            "  var room = 1 - Math.abs(2 * l - 1), s = room > 0 ? Math.min(1, chroma / room) : 0;" +
            "  return 'hsla(' + o[0].toFixed(0) + ',' + (s * 100).toFixed(0) + '%,' + (l * 100).toFixed(0) + '%,' + a + ')'; }" +
            " function build() {" +
            "  var root = document.documentElement, on = (' ' + root.className + ' ').indexOf(' dark ') >= 0;" +
            "  var marked = document.querySelectorAll('[data-pm-dk]'); for (var i = 0; i < marked.length; i++) marked[i].removeAttribute('data-pm-dk');" +
            "  var st = document.getElementById('pm-dark-colors');" +
            "  if (!on || !document.body) { if (st) st.parentNode.removeChild(st); return; }" +
            "  if (!st) { st = document.createElement('style'); st.id = 'pm-dark-colors'; (document.head || root).appendChild(st); }" +
            "  var rules = [], n = 0, els = document.body.querySelectorAll('[style*=\"color\"], font[color], [bgcolor], [style*=\"background\"]');" +
            "  for (var k = 0; k < els.length; k++) { var e = els[k], rule = '';" +
            "   var fg = rgb(e.style.color || e.getAttribute('color')), bg = rgb(e.style.backgroundColor || e.getAttribute('bgcolor'));" +
            "   if (fg) rule += 'color:' + css(fg, .18 + (1 - hsl(fg)[2]) * .74, fg[3]) + ' !important;';" +
            "   if (bg) rule += 'background-color:' + css(bg, .10 + (1 - hsl(bg)[2]) * .45, bg[3]) + ' !important;';" +
            "   if (!bg && /background:\\s*(white|#fff)/i.test(e.getAttribute('style') || '')) rule += 'background:transparent !important;';" +
            "   if (!rule) continue;" +
            "   e.setAttribute('data-pm-dk', String(++n)); rules.push('[data-pm-dk=\"' + n + '\"]{' + rule + '}'); }" +
            "  st.textContent = rules.join(''); }" +
            " function later() { clearTimeout(timer); timer = setTimeout(build, 300); }" +
            " window.pmDark = function(on) {" +
            "  if (observer) { observer.disconnect(); observer = null; }" +
            "  build();" +
            "  if (on && document.body && window.MutationObserver) {" +
            "   observer = new MutationObserver(later);" +
            "   observer.observe(document.body, {childList: true, subtree: true, characterData: false, attributes: true, attributeFilter: ['style', 'color', 'bgcolor']}); } };" +
            "})();";

    // The viewer is narrower than the editor window: a slightly smaller page
    private static final String VIEW_STYLE = "body { min-height: 600px; margin-top: 20px; }";

    private DocumentHtml() {
    }

    /** The body of a stored or edited document. */
    public static String bodyOf(String html) {
        if (html == null) return "";
        Matcher matcher = BODY.matcher(html);
        String body = matcher.find() ? matcher.group(1).strip() : html.strip();
        return body.contains("data-pm-dk") ? DARK_MARK.matcher(body).replaceAll("") : body;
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
