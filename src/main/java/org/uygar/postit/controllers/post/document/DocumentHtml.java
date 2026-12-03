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
            "  margin: 28px auto 60px auto; padding: 64px 76px; box-shadow: 0 1px 8px rgba(0,0,0,0.08);" +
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
            "html.dark body { background: #1e2128; color: #dfe3ea; box-shadow: none; }" +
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
            // the strips reach a little under the sheet: no dark gap between the shapes and the sheet
            "html.ambient .pm-amb { display: block; position: fixed; z-index: 0; pointer-events: none;" +
            "  top: 0; bottom: 0; width: calc(50vw - 416px); overflow: hidden; }" +
            "html.ambient .pm-amb canvas { display: block; }" +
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
            " var start = Date.now() - Math.random() * 600000, N = 5;" +
            " function w(t, p, f) { return Math.sin(t / p + f); }" +
            // a strip holds a canvas the ellipses are painted on (soft-edged, each one a radial gradient)
            " function strip(id) { var e = document.getElementById(id);" +
            "  if (!e) { e = document.createElement('div'); e.id = id; e.className = 'pm-amb';" +
            "   e.appendChild(document.createElement('canvas')); document.documentElement.appendChild(e); }" +
            "  return e; }" +
            " function rgba(c, k) { var a = +c.replace(/.*,/, ''); return 'rgba(' + c.replace(/,[^,]*$/, '') + ',' + (a * k).toFixed(3) + ')'; }" +
            // First a soft wash of the side's colors over the whole strip (no bare dark areas), then N big
            // ellipses spread evenly over the height. Each drifts sideways and up and down, grows and
            // shrinks in width and height and slowly turns, on calm waves of 20-60 seconds, so neighbours
            // keep sliding over each other and the colors mix.
            " function side(e, t, f, cols, wash) {" +
            "  var sw = e.clientWidth, sh = e.clientHeight, cv = e.firstChild; if (!cv || sw < 20 || sh < 50) return;" +
            "  if (cv.width !== sw || cv.height !== sh) { cv.width = sw; cv.height = sh; }" +
            "  var g = cv.getContext('2d');" +
            // painted on the page color: WebView shows the transparent parts of a canvas as black
            "  g.globalAlpha = 1; g.fillStyle = getComputedStyle(document.documentElement).backgroundColor; g.fillRect(0, 0, sw, sh);" +
            "  var lg = g.createLinearGradient(sw * (.5 + .3 * w(t, 9, f)), 0, sw * (.5 - .3 * w(t, 9, f)), sh);" +
            "  for (var j = 0; j < cols.length; j++) lg.addColorStop(j / (cols.length - 1), rgba(cols[(j + Math.floor(t / 40)) % cols.length], wash));" +
            "  g.fillStyle = lg; g.fillRect(0, 0, sw, sh);" +
            "  for (var i = 0; i < N; i++) {" +
            "   var p = 4 + (i * 1.37) % 3, q = 5 + (i * 2.11) % 3;" +
            "   var y = sh * (i + .5) / N + sh * .09 * w(t, q + 1.5, f + i * 1.9);" +
            "   var x = sw * (i % 2 ? .68 : .32) + sw * .34 * w(t, p, f + i * 2.3) + sw * .08 * w(t, p * .47, f + i);" +
            "   var R = Math.max(sw * .8, sh * .24, 160);" +
            // height follows width (between about 3/5 and the same as it): oval, never flat
            "   var rx = R * (1 + .25 * w(t, q, f + i * 1.1));" +
            "   var ry = rx * (.8 + .18 * w(t, p * 1.3, f + i * 2.7));" +
            "   var ang = .35 * w(t, p * 1.6, f + i * 3.1);" +
            "   var gr = g.createRadialGradient(0, 0, 0, 0, 0, 1), c = cols[i % cols.length];" +
            "   gr.addColorStop(0, rgba(c, .85)); gr.addColorStop(.5, rgba(c, .5)); gr.addColorStop(1, rgba(c, 0));" +
            "   g.save(); g.translate(x, y); g.rotate(ang); g.scale(rx, ry);" +
            "   g.fillStyle = gr; g.beginPath(); g.arc(0, 0, 1, 0, 2 * Math.PI); g.fill(); g.restore();" +
            "  } }" +
            " function tick() {" +
            "  var root = document.documentElement; if (!root) return;" +
            "  var c = ' ' + root.className + ' '; if (c.indexOf(' ambient ') < 0 || c.indexOf(' full-page ') >= 0) return;" +
            "  var dark = c.indexOf(' dark ') >= 0, t = (Date.now() - start) / 1000;" +
            "  var l = strip('pm-amb-l'), r = strip('pm-amb-r');" +
            "  side(l, t, 0, dark ? ['80,100,255,0.42', '130,70,255,0.38', '0,150,255,0.36', '160,70,235,0.36', '40,120,230,0.38', '100,80,220,0.36']" +
            "                     : ['110,150,255,0.40', '180,140,255,0.36', '110,200,255,0.36', '200,150,255,0.34', '130,170,255,0.36', '160,190,255,0.34'], dark ? .42 : .34);" +
            "  side(r, t, 2.6, dark ? ['255,80,130,0.34', '0,180,160,0.34', '255,130,60,0.30', '230,70,170,0.32', '40,170,200,0.32', '255,100,90,0.30']" +
            "                      : ['255,165,140,0.40', '120,215,185,0.36', '255,140,195,0.34', '255,200,120,0.36', '140,200,230,0.34', '255,170,170,0.34'], dark ? .42 : .34);" +
            " }" +
            // 10 times a second: smooth enough for motion this slow, and cheap (two small canvases)
            " tick(); setInterval(tick, 100);" +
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
        if (isBoard(body))
            return "<html><head><meta charset=\"utf-8\"><style>" + BOARD_PAGE_STYLE + BOARD_VIEW_STYLE + "</style></head><body>" + body + "</body></html>";
        return "<html><head><meta charset=\"utf-8\"><style>" + PAGE_STYLE + (editing ? "" : VIEW_STYLE)
                + "</style></head><body>" + body + "</body></html>";
    }

    /** A page that stands on its own, e.g. exported to a file. */
    public static String standalone(String title, String body) {
        if (isBoard(body))
            return "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>" + escape(title) + "</title><style>"
                    + BOARD_PAGE_STYLE + BOARD_VIEW_STYLE + "</style></head><body>" + body + "</body></html>";
        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>" + escape(title) + "</title><style>"
                + PAGE_STYLE + "</style></head><body>" + body + "</body></html>";
    }

    public static boolean isEmpty(String body) {
        return body == null || body.replaceAll("<[^>]+>", "").replace("&nbsp;", "").isBlank()
                && !body.toLowerCase().contains("<img") && !body.contains("pm-el");
    }

    /** A document written on a board (see BoardEditor) rather than as a page. */
    public static boolean isBoard(String body) {
        return body != null && body.contains("id=\"pm-board\"");
    }

    /** How a saved board looks (shared with the board editor). */
    public static final String BOARD_VIEW_STYLE = resource("org/uygar/board/board-view.css");

    // A board is not a sheet of paper: it gets the whole width, on a light grey background
    private static final String BOARD_PAGE_STYLE = "html { background: #f4f5f7; } body { margin: 24px; font-family: 'Noto Sans', 'DejaVu Sans', Arial, sans-serif; }"
            + "@media print { html { background: white; } }";

    static String resource(String path) {
        try (java.io.InputStream in = DocumentHtml.class.getClassLoader().getResourceAsStream(path)) {
            return in == null ? "" : new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            return "";
        }
    }

    public static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

}
