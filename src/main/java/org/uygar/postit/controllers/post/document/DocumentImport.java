package org.uygar.postit.controllers.post.document;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.parser.Parser;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Turns a document file into HTML for the document editor: ODT (LibreOffice / OpenOffice),
 * Word (.docx), PDF (the text), HTML, Markdown and plain text are read here; older formats
 * (.doc, .rtf, WordPerfect, Works, Pages) are first converted to ODT by LibreOffice, if installed.
 * Headings, bold/italic/underline/strike, colors, alignment, lists, tables, links, footnotes and
 * images are kept; fonts and sizes are not, so the note keeps the look of the editor.
 */
public final class DocumentImport {

    public static final List<String> NATIVE = List.of("odt", "ott", "fodt", "docx", "docm", "dotx", "pdf",
            "html", "htm", "xhtml", "md", "markdown", "txt", "text");
    public static final List<String> VIA_LIBREOFFICE = List.of("doc", "dot", "rtf", "wpd", "wps", "pages", "sxw", "abw");
    static final long MAX_IMAGE_BYTES = 6 * 1024 * 1024;

    /** The HTML of the document, and what could not be brought over. */
    public static final class Result {
        public final String html;
        public final List<String> warnings;

        Result(String html, Collection<String> warnings) {
            this.html = html;
            this.warnings = List.copyOf(warnings);
        }
    }

    private DocumentImport() {
    }

    public static boolean isDocument(File file) {
        String ext = extension(file);
        // Not the lock files Word and LibreOffice leave next to an open document
        if (file.getName().startsWith("~$") || file.getName().startsWith(".~lock")) return false;
        return file.isFile() && (NATIVE.contains(ext) || VIA_LIBREOFFICE.contains(ext));
    }

    /** For the file chooser: "*.odt", "*.docx"... */
    public static List<String> patterns() {
        List<String> patterns = new ArrayList<>();
        Stream.concat(NATIVE.stream(), VIA_LIBREOFFICE.stream()).forEach(ext -> patterns.add("*." + ext));
        return patterns;
    }

    public static Result toHtml(File file) throws IOException {
        if (!file.isFile()) throw new IOException("il file non esiste");
        Set<String> warnings = new LinkedHashSet<>();
        String ext = extension(file);
        String html;
        switch (ext) {
            case "odt", "ott", "fodt" -> html = new Odt(warnings, file.getAbsoluteFile().getParentFile()).convert(file);
            case "docx", "docm", "dotx" -> html = new Docx(warnings).convert(file);
            case "pdf" -> html = pdf(file);
            case "html", "htm", "xhtml" -> html = html(file, warnings);
            case "md", "markdown" -> html = markdown(readText(file));
            case "txt", "text" -> html = plainText(readText(file));
            default -> {
                if (!VIA_LIBREOFFICE.contains(ext)) throw new IOException("formato non supportato (." + ext + ")");
                html = viaLibreOffice(file, warnings);
            }
        }
        if (html.isBlank()) throw new IOException("il documento è vuoto");
        return new Result(html, warnings);
    }

    // ================================================================== ODT

    private static final class Odt {
        private final Set<String> warnings;
        private final Map<String, Element> styles = new HashMap<>();
        private final Map<String, Element> listStyles = new HashMap<>();
        private final StringBuilder notes = new StringBuilder();
        private int noteCount;
        private final File folder;
        private ZipFile zip;

        /** @param folder where the document is: images can be linked from there instead of embedded */
        Odt(Set<String> warnings, File folder) {
            this.warnings = warnings;
            this.folder = folder;
        }

        String convert(File file) throws IOException {
            if (extension(file).equals("fodt")) {
                Document flat = xml(Files.readAllBytes(file.toPath()));
                collectStyles(flat);
                return body(flat);
            }
            try (ZipFile zip = open(file)) {
                this.zip = zip;
                if (zip.getEntry("content.xml") == null) throw new IOException("non è un documento ODT valido");
                byte[] content = read(zip, "content.xml");
                if (encrypted(zip)) throw new IOException("il documento è protetto da password: aprilo e salvalo senza password");
                byte[] stylesXml = read(zip, "styles.xml");
                if (stylesXml != null) collectStyles(xml(stylesXml));
                Document doc = xml(content);
                collectStyles(doc);
                return body(doc);
            }
        }

        private boolean encrypted(ZipFile zip) throws IOException {
            byte[] manifest = read(zip, "META-INF/manifest.xml");
            return manifest != null && new String(manifest, StandardCharsets.UTF_8).contains("encryption-data");
        }

        private void collectStyles(Document doc) {
            for (Element style : doc.getElementsByTag("style:style"))
                styles.put(style.attr("style:family") + "/" + style.attr("style:name"), style);
            for (Element list : doc.getElementsByTag("text:list-style"))
                listStyles.put(list.attr("style:name"), list);
        }

        private String body(Document doc) {
            Element text = doc.getElementsByTag("office:text").first();
            if (text == null) return "";
            StringBuilder out = new StringBuilder();
            blocks(text, out);
            if (noteCount > 0) out.append("<hr><ol>").append(notes).append("</ol>");
            return out.toString();
        }

        private Fmt fmt(String family, String name, int depth) {
            Element style = name.isEmpty() || depth > 20 ? null : styles.get(family + "/" + name);
            if (style == null) return Fmt.NONE;
            Fmt parent = fmt(family, style.attr("style:parent-style-name"), depth + 1);
            Fmt own = new Fmt();
            Element text = child(style, "style:text-properties");
            if (text != null) {
                own.bold = weight(text.attr("fo:font-weight"));
                String italic = text.attr("fo:font-style");
                own.italic = italic.isEmpty() ? null : !italic.equals("normal");
                String underline = text.attr("style:text-underline-style");
                own.underline = underline.isEmpty() ? null : !underline.equals("none");
                String strike = text.attr("style:text-line-through-style");
                own.strike = strike.isEmpty() ? null : !strike.equals("none");
                own.color = color(text.attr("fo:color"), "#000000");
                own.background = color(text.attr("fo:background-color"), "#ffffff");
            }
            Element paragraph = child(style, "style:paragraph-properties");
            if (paragraph != null) own.align = align(paragraph.attr("fo:text-align"));
            return parent.with(own);
        }

        private void blocks(Element parent, StringBuilder out) {
            for (Element e : parent.children()) block(e, out);
        }

        private void block(Element e, StringBuilder out) {
            String tag = e.tagName();
            switch (tag) {
                case "text:p" -> paragraph("p", e, out);
                case "text:h" -> paragraph("h" + clamp(e.attr("text:outline-level"), 1, 6), e, out);
                case "text:list" -> list(e, out, "", 1);
                case "table:table" -> table(e, out);
                case "draw:frame", "draw:a" -> {
                    String inline = inline(e);
                    if (!inline.isBlank()) out.append("<p>").append(inline).append("</p>");
                }
                case "office:annotation", "office:forms", "text:tracked-changes", "text:sequence-decls",
                     "text:variable-decls", "text:user-field-decls", "table:table-columns", "table:table-column",
                     "text:soft-page-break" -> {
                }
                default -> {
                    // Tables of contents and indexes: only their text, not their templates
                    if (!tag.endsWith("-source")) blocks(e, out);
                }
            }
        }

        private void paragraph(String tag, Element e, StringBuilder out) {
            Fmt fmt = fmt("paragraph", e.attr("text:style-name"), 0);
            String inline = inline(e);
            if (inline.isBlank() && !inline.contains("<img")) {
                if (tag.equals("p")) out.append("<p><br></p>");
                return;
            }
            out.append('<').append(tag).append(fmt.alignAttr()).append('>').append(fmt.wrap(inline))
                    .append("</").append(tag).append('>');
        }

        private String inline(Element parent) {
            StringBuilder out = new StringBuilder();
            for (Node node : parent.childNodes()) {
                if (node instanceof TextNode text) {
                    out.append(escape(text.getWholeText().replaceAll("[ \\t\\r\\n]+", " ")));
                    continue;
                }
                if (!(node instanceof Element e)) continue;
                switch (e.tagName()) {
                    case "text:span" -> out.append(fmt("text", e.attr("text:style-name"), 0).wrap(inline(e)));
                    case "text:a" -> out.append(link(e.attr("xlink:href"), inline(e)));
                    case "text:s" -> out.append("&nbsp;".repeat(clamp(e.attr("text:c"), 1, 200)));
                    case "text:tab" -> out.append("&emsp;");
                    case "text:line-break" -> out.append("<br>");
                    case "text:note" -> out.append(note(e));
                    case "draw:frame" -> out.append(frame(e));
                    case "office:annotation", "office:annotation-end", "text:bookmark", "text:bookmark-start",
                         "text:bookmark-end", "text:soft-page-break", "text:change", "text:change-start",
                         "text:change-end", "draw:custom-shape", "draw:g", "draw:line", "draw:rect",
                         "draw:ellipse", "draw:connector" -> {
                    }
                    default -> out.append(inline(e));
                }
            }
            return out.toString();
        }

        private String note(Element e) {
            Element body = child(e, "text:note-body");
            if (body == null) return "";
            noteCount++;
            StringBuilder text = new StringBuilder();
            for (Element paragraph : body.children()) {
                if (text.length() > 0) text.append("<br>");
                text.append(inline(paragraph));
            }
            notes.append("<li>").append(text).append("</li>");
            return "<sup>" + noteCount + "</sup>";
        }

        private String frame(Element frame) {
            Integer width = lengthToPx(frame.attr("svg:width"));
            for (Element image : frame.getElementsByTag("draw:image")) {
                if (image.parent() != frame) continue;
                String href = image.attr("xlink:href");
                if (href.startsWith("http://") || href.startsWith("https://"))
                    return "<img src=\"" + escape(href) + "\"" + widthAttr(width) + ">";
                byte[] data = null;
                Element binary = child(image, "office:binary-data");
                if (binary != null) data = Base64.getMimeDecoder().decode(binary.text());
                else if (!href.isEmpty()) {
                    try {
                        if (zip != null) data = read(zip, href.startsWith("./") ? href.substring(2) : href);
                        // A linked image: "../" is the folder of the document
                        if (data == null) data = linkedFile(folder, href.startsWith("../") ? href.substring(3) : href);
                    } catch (IOException ignored) {
                    }
                }
                // Several images in a frame are alternatives (e.g. SVG and PNG): the first that shows
                String tag = data == null ? "" : image(data, width, warnings, false);
                if (!tag.isEmpty()) return tag;
            }
            Element textBox = child(frame, "draw:text-box");
            if (textBox != null) {
                StringBuilder out = new StringBuilder();
                for (Element block : textBox.children()) {
                    if (out.length() > 0) out.append("<br>");
                    out.append(inline(block));
                }
                return out.toString();
            }
            if (!frame.getElementsByTag("draw:image").isEmpty() || child(frame, "draw:object") != null
                    || child(frame, "draw:object-ole") != null)
                warnings.add("alcune immagini o oggetti incorporati (grafici, formule, disegni) non si possono importare");
            return "";
        }

        private void list(Element list, StringBuilder out, String styleName, int level) {
            if (!list.attr("text:style-name").isEmpty()) styleName = list.attr("text:style-name");
            String tag = ordered(styleName, level) ? "ol" : "ul";
            out.append('<').append(tag).append('>');
            for (Element item : list.children()) {
                boolean header = item.tagName().equals("text:list-header");
                if (!header && !item.tagName().equals("text:list-item")) continue;
                out.append(header ? "<li style=\"list-style:none\">" : "<li>");
                boolean first = true;
                for (Element c : item.children()) {
                    switch (c.tagName()) {
                        case "text:list" -> list(c, out, styleName, level + 1);
                        case "text:p" -> {
                            if (!first) out.append("<br>");
                            Fmt fmt = fmt("paragraph", c.attr("text:style-name"), 0);
                            out.append(fmt.wrap(inline(c)));
                        }
                        default -> block(c, out);
                    }
                    first = false;
                }
                out.append("</li>");
            }
            out.append("</").append(tag).append('>');
        }

        private boolean ordered(String styleName, int level) {
            Element style = listStyles.get(styleName);
            if (style == null) return false;
            Element best = null;
            for (Element levelStyle : style.children()) {
                int styleLevel = clamp(levelStyle.attr("text:level"), 1, 10);
                if (styleLevel == level) best = levelStyle;
            }
            if (best == null) best = style.children().first();
            return best != null && best.tagName().equals("text:list-level-style-number")
                    && !best.attr("style:num-format").isEmpty();
        }

        private void table(Element table, StringBuilder out) {
            out.append("<table><tbody>");
            rows(table, out, false);
            out.append("</tbody></table>");
        }

        private void rows(Element parent, StringBuilder out, boolean header) {
            for (Element e : parent.children()) {
                switch (e.tagName()) {
                    case "table:table-header-rows" -> rows(e, out, true);
                    case "table:table-rows", "table:table-row-group" -> rows(e, out, header);
                    case "table:table-row" -> {
                        int repeat = Math.min(clamp(e.attr("table:number-rows-repeated"), 1, 1000), 50);
                        StringBuilder row = new StringBuilder("<tr>");
                        for (Element cell : e.children()) {
                            if (!cell.tagName().equals("table:table-cell")) continue;
                            String tag = header ? "th" : "td";
                            int columns = clamp(cell.attr("table:number-columns-spanned"), 1, 100);
                            int rows = clamp(cell.attr("table:number-rows-spanned"), 1, 1000);
                            String html = '<' + tag + (columns > 1 ? " colspan=\"" + columns + "\"" : "")
                                    + (rows > 1 ? " rowspan=\"" + rows + "\"" : "") + '>' + cell(cell) + "</" + tag + '>';
                            row.append(html.repeat(Math.min(clamp(cell.attr("table:number-columns-repeated"), 1, 1000), 30)));
                        }
                        row.append("</tr>");
                        out.append(row.toString().repeat(repeat));
                    }
                    default -> {
                    }
                }
            }
        }

        private String cell(Element cell) {
            boolean simple = cell.children().stream().allMatch(c -> c.tagName().equals("text:p"));
            StringBuilder out = new StringBuilder();
            if (simple) {
                for (Element paragraph : cell.children()) {
                    if (out.length() > 0) out.append("<br>");
                    out.append(fmt("paragraph", paragraph.attr("text:style-name"), 0).wrap(inline(paragraph)));
                }
            } else {
                blocks(cell, out);
            }
            return out.length() == 0 ? "&nbsp;" : out.toString();
        }

        private static Boolean weight(String value) {
            if (value.isEmpty()) return null;
            if (value.equals("bold")) return true;
            if (value.matches("\\d+")) return Integer.parseInt(value) >= 600;
            return false;
        }
    }

    // ================================================================== DOCX

    private static final class Docx {
        private final Set<String> warnings;
        private final Map<String, Element> styles = new HashMap<>();
        private final Map<String, String> relations = new HashMap<>();
        private final Set<String> external = new HashSet<>();
        private final Map<String, Map<Integer, String>> numberFormats = new HashMap<>();
        private final Map<String, Element> footnotes = new HashMap<>();
        private final StringBuilder notes = new StringBuilder();
        private int noteCount;
        private ZipFile zip;

        Docx(Set<String> warnings) {
            this.warnings = warnings;
        }

        String convert(File file) throws IOException {
            try (ZipFile zip = open(file)) {
                this.zip = zip;
                byte[] document = read(zip, "word/document.xml");
                if (document == null) {
                    if (zip.getEntry("EncryptedPackage") != null)
                        throw new IOException("il documento è protetto da password: aprilo e salvalo senza password");
                    throw new IOException("non è un documento Word valido");
                }
                loadStyles();
                loadRelations();
                loadNumbering();
                loadNotes("word/footnotes.xml", "w:footnote");
                loadNotes("word/endnotes.xml", "w:endnote");
                Element body = xml(document).getElementsByTag("w:body").first();
                if (body == null) return "";
                StringBuilder out = new StringBuilder();
                Lists lists = new Lists(out);
                blocks(body, out, lists);
                lists.close();
                if (noteCount > 0) out.append("<hr><ol>").append(notes).append("</ol>");
                return out.toString();
            }
        }

        private void loadStyles() throws IOException {
            byte[] data = read(zip, "word/styles.xml");
            if (data == null) return;
            for (Element style : xml(data).getElementsByTag("w:style")) styles.put(style.attr("w:styleId"), style);
        }

        private void loadRelations() throws IOException {
            byte[] data = read(zip, "word/_rels/document.xml.rels");
            if (data == null) return;
            for (Element relation : xml(data).getElementsByTag("Relationship")) {
                String id = relation.attr("Id"), target = relation.attr("Target");
                if (relation.attr("TargetMode").equalsIgnoreCase("External")) {
                    external.add(id);
                    relations.put(id, target);
                } else {
                    relations.put(id, target.startsWith("/") ? target.substring(1) : "word/" + target);
                }
            }
        }

        private void loadNumbering() throws IOException {
            byte[] data = read(zip, "word/numbering.xml");
            if (data == null) return;
            Document numbering = xml(data);
            Map<String, Map<Integer, String>> abstracts = new HashMap<>();
            for (Element abstractNum : numbering.getElementsByTag("w:abstractNum")) {
                Map<Integer, String> formats = new HashMap<>();
                for (Element level : abstractNum.getElementsByTag("w:lvl")) {
                    Element format = child(level, "w:numFmt");
                    formats.put(clamp(level.attr("w:ilvl"), 0, 9), format == null ? "bullet" : format.attr("w:val"));
                }
                abstracts.put(abstractNum.attr("w:abstractNumId"), formats);
            }
            for (Element num : numbering.getElementsByTag("w:num")) {
                Element abstractId = child(num, "w:abstractNumId");
                if (abstractId != null && abstracts.containsKey(abstractId.attr("w:val")))
                    numberFormats.put(num.attr("w:numId"), abstracts.get(abstractId.attr("w:val")));
            }
        }

        private void loadNotes(String path, String tag) throws IOException {
            byte[] data = read(zip, path);
            if (data == null) return;
            for (Element note : xml(data).getElementsByTag(tag)) footnotes.put(tag + "/" + note.attr("w:id"), note);
        }

        private void blocks(Element parent, StringBuilder out, Lists lists) {
            for (Element e : parent.children()) {
                switch (e.tagName()) {
                    case "w:p" -> paragraph(e, out, lists);
                    case "w:tbl" -> {
                        lists.close();
                        table(e, out);
                    }
                    case "w:sdt" -> {
                        Element content = child(e, "w:sdtContent");
                        if (content != null) blocks(content, out, lists);
                    }
                    case "w:sectPr", "w:del", "w:moveFrom", "w:bookmarkStart", "w:bookmarkEnd" -> {
                    }
                    default -> blocks(e, out, lists);
                }
            }
        }

        private void paragraph(Element p, StringBuilder out, Lists lists) {
            Element properties = child(p, "w:pPr");
            String styleId = properties == null ? "" : val(child(properties, "w:pStyle"));
            Fmt fmt = styleFmt(styleId, 0);
            String align = properties == null ? null : align(val(child(properties, "w:jc")));
            String content = fmt.wrap(runs(p, Fmt.NONE));

            Element numPr = properties == null ? null : child(properties, "w:numPr");
            if (numPr == null) numPr = styleNumbering(styleId, 0);
            String numId = numPr == null ? "" : val(child(numPr, "w:numId"));
            int heading = headingLevel(styleId, 0);
            // Numbered headings stay headings; "none" is a list without numbers or bullets
            if (heading == 0 && !numId.isEmpty() && !numId.equals("0")) {
                int level = clamp(val(child(numPr, "w:ilvl")), 0, 8);
                String format = numberFormats.getOrDefault(numId, Map.of()).getOrDefault(level, "bullet");
                if (!format.equals("none")) {
                    lists.item(level + 1, format.equals("bullet") ? "ul" : "ol", content);
                    return;
                }
            }
            lists.close();
            String tag = heading > 0 ? "h" + Math.min(heading, 6) : "p";
            if (content.isBlank() && !content.contains("<img")) {
                if (tag.equals("p")) out.append("<p><br></p>");
                return;
            }
            out.append('<').append(tag).append(align == null ? "" : " style=\"text-align:" + align + "\"").append('>')
                    .append(content).append("</").append(tag).append('>');
        }

        private Fmt styleFmt(String styleId, int depth) {
            Element style = styleId.isEmpty() || depth > 20 ? null : styles.get(styleId);
            if (style == null) return Fmt.NONE;
            Fmt parent = styleFmt(val(child(style, "w:basedOn")), depth + 1);
            Element runProperties = child(style, "w:rPr");
            return runProperties == null ? parent : parent.with(runFmt(runProperties));
        }

        private Element styleNumbering(String styleId, int depth) {
            Element style = styleId.isEmpty() || depth > 20 ? null : styles.get(styleId);
            if (style == null) return null;
            Element properties = child(style, "w:pPr");
            Element numPr = properties == null ? null : child(properties, "w:numPr");
            return numPr != null ? numPr : styleNumbering(val(child(style, "w:basedOn")), depth + 1);
        }

        private int headingLevel(String styleId, int depth) {
            Element style = styleId.isEmpty() || depth > 20 ? null : styles.get(styleId);
            if (style == null) return 0;
            String name = val(child(style, "w:name")).toLowerCase(Locale.ROOT);
            Matcher heading = Pattern.compile("heading (\\d)").matcher(name);
            if (heading.matches()) return Integer.parseInt(heading.group(1));
            if (name.equals("title")) return 1;
            if (name.equals("subtitle")) return 2;
            Element properties = child(style, "w:pPr");
            Element outline = properties == null ? null : child(properties, "w:outlineLvl");
            if (outline != null) {
                int level = clamp(val(outline), 0, 9);
                if (level < 9) return level + 1;
            }
            return headingLevel(val(child(style, "w:basedOn")), depth + 1);
        }

        private String runs(Element parent, Fmt inherited) {
            StringBuilder out = new StringBuilder();
            for (Element e : parent.children()) {
                switch (e.tagName()) {
                    case "w:r" -> out.append(run(e));
                    case "w:hyperlink" -> {
                        String id = e.attr("r:id");
                        String inner = runs(e, inherited);
                        out.append(external.contains(id) ? link(relations.get(id), inner) : inner);
                    }
                    case "w:sdt" -> {
                        Element content = child(e, "w:sdtContent");
                        if (content != null) out.append(runs(content, inherited));
                    }
                    case "w:pPr", "w:del", "w:moveFrom", "w:bookmarkStart", "w:bookmarkEnd", "w:proofErr",
                         "w:commentRangeStart", "w:commentRangeEnd" -> {
                    }
                    case "m:oMath", "m:oMathPara" -> out.append(escape(e.text()));
                    default -> out.append(runs(e, inherited));
                }
            }
            return out.toString();
        }

        private String run(Element run) {
            Element properties = child(run, "w:rPr");
            Fmt fmt = Fmt.NONE;
            if (properties != null) fmt = styleFmt(val(child(properties, "w:rStyle")), 0).with(runFmt(properties));
            StringBuilder out = new StringBuilder();
            for (Element e : run.children()) {
                switch (e.tagName()) {
                    case "w:t" -> out.append(escape(e.wholeText()).replace("  ", " &nbsp;"));
                    case "w:tab", "w:ptab" -> out.append("&emsp;");
                    case "w:br", "w:cr" -> out.append("<br>");
                    case "w:noBreakHyphen" -> out.append('-');
                    case "w:drawing", "w:pict", "w:object" -> out.append(drawing(e));
                    case "w:footnoteReference" -> out.append(note("w:footnote/" + e.attr("w:id")));
                    case "w:endnoteReference" -> out.append(note("w:endnote/" + e.attr("w:id")));
                    case "mc:AlternateContent" -> {
                        Element choice = child(e, "mc:Choice");
                        if (choice != null) out.append(drawing(choice));
                    }
                    default -> {
                    }
                }
            }
            return fmt.wrap(out.toString());
        }

        private String drawing(Element drawing) {
            Element blip = drawing.getElementsByTag("a:blip").first();
            String id = blip != null ? blip.attr("r:embed") : "";
            if (id.isEmpty()) {
                Element imageData = drawing.getElementsByTag("v:imagedata").first();
                if (imageData != null) id = imageData.attr("r:id");
            }
            if (id.isEmpty()) {
                // A text box: its text
                Element textBox = drawing.getElementsByTag("w:txbxContent").first();
                if (textBox == null) return "";
                StringBuilder out = new StringBuilder();
                for (Element p : textBox.getElementsByTag("w:p")) {
                    if (out.length() > 0) out.append("<br>");
                    out.append(runs(p, Fmt.NONE));
                }
                return out.toString();
            }
            Integer width = null;
            Element extent = drawing.getElementsByTag("wp:extent").first();
            if (extent != null && extent.attr("cx").matches("\\d+"))
                width = (int) Math.round(Long.parseLong(extent.attr("cx")) / 9525.0);
            if (external.contains(id)) {
                String url = relations.get(id);
                if (url != null && url.startsWith("file:")) {
                    byte[] data = linkedFile(null, url);
                    return data == null ? "" : image(data, width, warnings, true);
                }
                return url != null && url.matches("https?://.*") ? "<img src=\"" + escape(url) + "\"" + widthAttr(width) + ">" : "";
            }
            try {
                byte[] data = relations.containsKey(id) ? read(zip, relations.get(id)) : null;
                return data == null ? "" : image(data, width, warnings, true);
            } catch (IOException e) {
                return "";
            }
        }

        private String note(String key) {
            Element note = footnotes.get(key);
            if (note == null) return "";
            noteCount++;
            StringBuilder text = new StringBuilder();
            for (Element p : note.getElementsByTag("w:p")) {
                if (text.length() > 0) text.append("<br>");
                text.append(runs(p, Fmt.NONE));
            }
            notes.append("<li>").append(text.toString().replaceFirst("^(\\s|&emsp;|&nbsp;)+", "")).append("</li>");
            return "<sup>" + noteCount + "</sup>";
        }

        private void table(Element table, StringBuilder out) {
            // Cells merged vertically: a cell that starts the merge spans the following "continue" cells
            List<List<Object[]>> grid = new ArrayList<>(); // each cell: {Element cell, Integer column, Integer span}
            List<Boolean> headerRows = new ArrayList<>();
            for (Element row : table.children()) {
                if (!row.tagName().equals("w:tr")) continue;
                List<Object[]> cells = new ArrayList<>();
                int column = 0;
                for (Element cell : row.getElementsByTag("w:tc")) {
                    if (cell.parent() != row && !(cell.parent() != null && cell.parent().tagName().equals("w:sdtContent"))) continue;
                    Element properties = child(cell, "w:tcPr");
                    int span = properties == null ? 1 : clamp(val(child(properties, "w:gridSpan")), 1, 100);
                    cells.add(new Object[]{cell, column, span});
                    column += span;
                }
                Element rowProperties = child(row, "w:trPr");
                headerRows.add(rowProperties != null && child(rowProperties, "w:tblHeader") != null);
                grid.add(cells);
            }
            out.append("<table><tbody>");
            for (int r = 0; r < grid.size(); r++) {
                out.append("<tr>");
                for (Object[] entry : grid.get(r)) {
                    Element cell = (Element) entry[0];
                    String merge = verticalMerge(cell);
                    if ("continue".equals(merge)) continue;
                    int rowSpan = 1;
                    if ("restart".equals(merge)) {
                        for (int below = r + 1; below < grid.size(); below++) {
                            Object[] under = cellAt(grid.get(below), (Integer) entry[1]);
                            if (under == null || !"continue".equals(verticalMerge((Element) under[0]))) break;
                            rowSpan++;
                        }
                    }
                    int span = (Integer) entry[2];
                    String tag = headerRows.get(r) ? "th" : "td";
                    out.append('<').append(tag).append(span > 1 ? " colspan=\"" + span + "\"" : "")
                            .append(rowSpan > 1 ? " rowspan=\"" + rowSpan + "\"" : "").append('>')
                            .append(cellContent(cell)).append("</").append(tag).append('>');
                }
                out.append("</tr>");
            }
            out.append("</tbody></table>");
        }

        private static Object[] cellAt(List<Object[]> row, int column) {
            for (Object[] entry : row) if ((Integer) entry[1] == column) return entry;
            return null;
        }

        private static String verticalMerge(Element cell) {
            Element properties = child(cell, "w:tcPr");
            Element merge = properties == null ? null : child(properties, "w:vMerge");
            if (merge == null) return null;
            return merge.attr("w:val").equals("restart") ? "restart" : "continue";
        }

        private String cellContent(Element cell) {
            StringBuilder out = new StringBuilder();
            for (Element e : cell.children()) {
                if (e.tagName().equals("w:p")) {
                    if (out.length() > 0) out.append("<br>");
                    Element properties = child(e, "w:pPr");
                    String styleId = properties == null ? "" : val(child(properties, "w:pStyle"));
                    out.append(styleFmt(styleId, 0).wrap(runs(e, Fmt.NONE)));
                } else if (e.tagName().equals("w:tbl")) {
                    table(e, out);
                }
            }
            return out.toString().isBlank() ? "&nbsp;" : out.toString();
        }

        private static Fmt runFmt(Element properties) {
            Fmt fmt = new Fmt();
            fmt.bold = toggle(child(properties, "w:b"));
            fmt.italic = toggle(child(properties, "w:i"));
            Element underline = child(properties, "w:u");
            if (underline != null) fmt.underline = !underline.attr("w:val").equals("none");
            Boolean strike = toggle(child(properties, "w:strike"));
            fmt.strike = strike != null ? strike : toggle(child(properties, "w:dstrike"));
            Element color = child(properties, "w:color");
            if (color != null && color.attr("w:val").matches("[0-9A-Fa-f]{6}"))
                fmt.color = color("#" + color.attr("w:val"), "#000000");
            Element highlight = child(properties, "w:highlight");
            if (highlight != null) fmt.background = HIGHLIGHTS.get(highlight.attr("w:val"));
            Element shading = child(properties, "w:shd");
            if (fmt.background == null && shading != null && shading.attr("w:fill").matches("[0-9A-Fa-f]{6}"))
                fmt.background = color("#" + shading.attr("w:fill"), "#ffffff");
            return fmt;
        }

        private static Boolean toggle(Element e) {
            if (e == null) return null;
            String value = e.attr("w:val");
            return !(value.equals("0") || value.equals("false") || value.equals("off") || value.equals("none"));
        }

        private static String val(Element e) {
            return e == null ? "" : e.attr("w:val");
        }

        private static final Map<String, String> HIGHLIGHTS = Map.ofEntries(
                Map.entry("yellow", "#ffff00"), Map.entry("green", "#00ff00"), Map.entry("cyan", "#00ffff"),
                Map.entry("magenta", "#ff00ff"), Map.entry("blue", "#0000ff"), Map.entry("red", "#ff0000"),
                Map.entry("darkBlue", "#000080"), Map.entry("darkCyan", "#008080"), Map.entry("darkGreen", "#008000"),
                Map.entry("darkMagenta", "#800080"), Map.entry("darkRed", "#800000"), Map.entry("darkYellow", "#808000"),
                Map.entry("darkGray", "#808080"), Map.entry("lightGray", "#c0c0c0"), Map.entry("black", "#000000"));
    }

    /** Builds nested lists from items that only know their level (Word, Markdown). */
    private static final class Lists {
        private final StringBuilder out;
        private final Deque<String> open = new ArrayDeque<>();

        Lists(StringBuilder out) {
            this.out = out;
        }

        void item(int depth, String tag, String content) {
            while (open.size() > depth) out.append("</li></").append(open.pop()).append('>');
            if (open.size() == depth && !open.peek().equals(tag)) out.append("</li></").append(open.pop()).append('>');
            if (open.size() == depth) {
                out.append("</li><li>");
            } else {
                while (open.size() < depth) {
                    out.append('<').append(tag).append("><li>");
                    open.push(tag);
                }
            }
            out.append(content);
        }

        void close() {
            while (!open.isEmpty()) out.append("</li></").append(open.pop()).append('>');
        }
    }

    /** Character and paragraph formatting; null = as the surrounding text. */
    private static final class Fmt {
        static final Fmt NONE = new Fmt();
        Boolean bold, italic, underline, strike;
        String color, background, align;

        Fmt with(Fmt child) {
            Fmt fmt = new Fmt();
            fmt.bold = child.bold != null ? child.bold : bold;
            fmt.italic = child.italic != null ? child.italic : italic;
            fmt.underline = child.underline != null ? child.underline : underline;
            fmt.strike = child.strike != null ? child.strike : strike;
            fmt.color = child.color != null ? child.color : color;
            fmt.background = child.background != null ? child.background : background;
            fmt.align = child.align != null ? child.align : align;
            return fmt;
        }

        String wrap(String html) {
            if (html.isBlank()) return html;
            StringBuilder css = new StringBuilder();
            if (bold != null) css.append("font-weight:").append(bold ? "bold" : "normal").append(';');
            if (italic != null) css.append("font-style:").append(italic ? "italic" : "normal").append(';');
            if (Boolean.TRUE.equals(underline) || Boolean.TRUE.equals(strike))
                css.append("text-decoration:").append(Boolean.TRUE.equals(underline) && Boolean.TRUE.equals(strike)
                        ? "underline line-through" : Boolean.TRUE.equals(underline) ? "underline" : "line-through").append(';');
            if (color != null) css.append("color:").append(color).append(';');
            if (background != null) css.append("background-color:").append(background).append(';');
            return css.length() == 0 ? html : "<span style=\"" + css + "\">" + html + "</span>";
        }

        String alignAttr() {
            return align == null ? "" : " style=\"text-align:" + align + "\"";
        }
    }

    // ================================================================== other formats

    private static String pdf(File file) throws IOException {
        String text;
        try (PDDocument document = PDDocument.load(file)) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            stripper.setLineSeparator("\n");
            stripper.setParagraphEnd("\n\n");
            stripper.setPageEnd("\n\n");
            text = stripper.getText(document);
        } catch (InvalidPasswordException e) {
            throw new IOException("il PDF è protetto da password");
        }
        if (text.isBlank()) throw new IOException("il PDF non contiene testo (forse è una scansione)");
        StringBuilder out = new StringBuilder();
        for (String paragraph : text.split("\\n\\s*\\n")) {
            String joined = paragraph.strip().replaceAll("(\\p{L})-\\n(\\p{Ll})", "$1$2").replaceAll("\\s*\\n\\s*", " ");
            if (!joined.isBlank()) out.append("<p>").append(escape(joined)).append("</p>");
        }
        return out.toString();
    }

    private static String html(File file, Set<String> warnings) throws IOException {
        Document doc = Jsoup.parse(file, null, file.toURI().toString());
        doc.select("script, style, iframe, frame, frameset, object, embed, form, input, button, select, textarea, "
                + "link, meta, noscript, base, title, svg").remove();
        for (Element e : doc.getAllElements()) {
            for (org.jsoup.nodes.Attribute attribute : List.copyOf(e.attributes().asList()))
                if (attribute.getKey().toLowerCase(Locale.ROOT).startsWith("on")) e.removeAttr(attribute.getKey());
        }
        for (Element a : doc.select("a[href]")) {
            String href = a.attr("href").strip();
            if (href.toLowerCase(Locale.ROOT).startsWith("javascript:")) a.removeAttr("href");
            else if (!href.startsWith("#")) a.attr("href", a.absUrl("href"));
        }
        for (Element img : doc.select("img")) {
            String src = img.attr("src");
            if (src.startsWith("data:image/")) continue;
            String absolute = img.absUrl("src");
            if (absolute.matches("https?://.*")) {
                img.attr("src", absolute);
                continue;
            }
            String tag = "";
            try {
                if (absolute.startsWith("file:")) {
                    Path path = Path.of(URI.create(absolute));
                    if (Files.isRegularFile(path)) tag = image(Files.readAllBytes(path), null, warnings, true);
                }
            } catch (Exception ignored) {
            }
            if (tag.isEmpty()) {
                img.remove();
                continue;
            }
            img.attr("src", Jsoup.parse(tag).selectFirst("img").attr("src"));
        }
        return doc.body().html();
    }

    private static String plainText(String text) {
        StringBuilder out = new StringBuilder();
        for (String paragraph : text.strip().split("\\R\\s*\\R")) {
            if (paragraph.isBlank()) continue;
            out.append("<p>").append(escape(paragraph.strip()).replaceAll("\\R", "<br>")).append("</p>");
        }
        return out.toString();
    }

    private static final Pattern MD_HEADING = Pattern.compile("(#{1,6})\\s+(.*?)\\s*#*\\s*");
    private static final Pattern MD_ITEM = Pattern.compile("(\\s*)([-*+]|\\d+[.)])\\s+(.*)");

    private static String markdown(String text) {
        StringBuilder out = new StringBuilder();
        Lists lists = new Lists(out);
        StringBuilder paragraph = new StringBuilder();
        boolean code = false;
        StringBuilder codeBlock = new StringBuilder();
        for (String line : text.split("\\R", -1)) {
            if (line.strip().startsWith("```")) {
                if (code) {
                    out.append("<pre>").append(escape(codeBlock.toString())).append("</pre>");
                    codeBlock.setLength(0);
                } else {
                    flush(out, paragraph);
                    lists.close();
                }
                code = !code;
                continue;
            }
            if (code) {
                codeBlock.append(line).append('\n');
                continue;
            }
            Matcher heading = MD_HEADING.matcher(line);
            Matcher item = MD_ITEM.matcher(line);
            if (line.isBlank()) {
                flush(out, paragraph);
            } else if (heading.matches()) {
                flush(out, paragraph);
                lists.close();
                int level = heading.group(1).length();
                out.append("<h").append(level).append('>').append(mdInline(heading.group(2))).append("</h").append(level).append('>');
            } else if (line.strip().matches("(-\\s*){3,}|(\\*\\s*){3,}|(_\\s*){3,}")) {
                flush(out, paragraph);
                lists.close();
                out.append("<hr>");
            } else if (item.matches()) {
                flush(out, paragraph);
                int depth = item.group(1).replace("\t", "    ").length() / 2 + 1;
                lists.item(depth, item.group(2).matches("\\d+[.)]") ? "ol" : "ul", mdInline(item.group(3)));
            } else if (line.startsWith(">")) {
                flush(out, paragraph);
                lists.close();
                out.append("<blockquote>").append(mdInline(line.replaceFirst(">\\s?", ""))).append("</blockquote>");
            } else {
                lists.close();
                if (paragraph.length() > 0) paragraph.append(line.endsWith("  ") ? "<br>" : " ");
                paragraph.append(mdInline(line.strip()));
            }
        }
        if (code) out.append("<pre>").append(escape(codeBlock.toString())).append("</pre>");
        flush(out, paragraph);
        lists.close();
        return out.toString();
    }

    private static void flush(StringBuilder out, StringBuilder paragraph) {
        if (paragraph.length() == 0) return;
        out.append("<p>").append(paragraph).append("</p>");
        paragraph.setLength(0);
    }

    private static String mdInline(String text) {
        String html = escape(text);
        html = html.replaceAll("`([^`]+)`", "<code>$1</code>");
        html = html.replaceAll("!\\[([^\\]]*)\\]\\((https?://[^)\\s]+)\\)", "<img src=\"$2\" alt=\"$1\">");
        html = html.replaceAll("\\[([^\\]]+)\\]\\(((?:https?://|mailto:)[^)\\s]+)\\)", "<a href=\"$2\">$1</a>");
        html = html.replaceAll("\\*\\*(.+?)\\*\\*|__(.+?)__", "<b>$1$2</b>");
        html = html.replaceAll("(?<![\\w*])\\*(?!\\s)(.+?)(?<!\\s)\\*(?![\\w*])|(?<!\\w)_(?!\\s)(.+?)(?<!\\s)_(?!\\w)", "<i>$1$2</i>");
        html = html.replaceAll("~~(.+?)~~", "<s>$1</s>");
        return html;
    }

    // ================================================================== LibreOffice

    private static String viaLibreOffice(File file, Set<String> warnings) throws IOException {
        Path work = Files.createTempDirectory("post-manager-import");
        try {
            // Its own profile: works also while LibreOffice is open
            ProcessBuilder builder = new ProcessBuilder(libreOffice(),
                    "-env:UserInstallation=" + work.resolve("profile").toUri(),
                    "--headless", "--norestore", "--nolockcheck", "--convert-to", "odt",
                    "--outdir", work.toString(), file.getAbsolutePath());
            builder.redirectErrorStream(true);
            builder.redirectOutput(work.resolve("log.txt").toFile());
            Process process;
            try {
                process = builder.start();
            } catch (IOException e) {
                throw new IOException("per i file ." + extension(file) + " serve LibreOffice, che non è installato");
            }
            try {
                if (!process.waitFor(120, TimeUnit.SECONDS)) {
                    process.destroyForcibly();
                    throw new IOException("LibreOffice non ha finito la conversione in 2 minuti");
                }
            } catch (InterruptedException e) {
                process.destroyForcibly();
                Thread.currentThread().interrupt();
                throw new IOException("importazione interrotta");
            }
            String name = file.getName();
            int dot = name.lastIndexOf('.');
            File converted = work.resolve((dot > 0 ? name.substring(0, dot) : name) + ".odt").toFile();
            if (!converted.isFile()) throw new IOException("LibreOffice non è riuscito a leggere il file");
            return new Odt(warnings, file.getAbsoluteFile().getParentFile()).convert(converted);
        } finally {
            deleteTree(work);
        }
    }

    private static String libreOffice() {
        for (String candidate : List.of("/usr/bin/soffice", "/usr/local/bin/soffice", "/usr/lib/libreoffice/program/soffice",
                "/opt/libreoffice/program/soffice", "/snap/bin/libreoffice"))
            if (new File(candidate).canExecute()) return candidate;
        return "soffice";
    }

    private static void deleteTree(Path root) {
        try (Stream<Path> paths = Files.walk(root)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
        } catch (IOException ignored) {
        }
    }

    // ================================================================== helpers

    /** An image embedded in the note, or "" if it cannot be shown. */
    private static String image(byte[] data, Integer width, Set<String> warnings, boolean warnIfUnknown) {
        String mime = mimeOf(data);
        if (mime == null) {
            if (warnIfUnknown) warnings.add("alcune immagini sono in un formato che non si può mostrare (es. WMF/EMF)");
            return "";
        }
        if (data.length > MAX_IMAGE_BYTES) {
            warnings.add("alcune immagini sono più grandi di 6 MB e sono state saltate");
            return "";
        }
        return "<img src=\"data:" + mime + ";base64," + Base64.getEncoder().encodeToString(data) + "\"" + widthAttr(width) + ">";
    }

    private static String mimeOf(byte[] d) {
        if (d.length > 8 && (d[0] & 0xff) == 0x89 && d[1] == 'P' && d[2] == 'N' && d[3] == 'G') return "image/png";
        if (d.length > 3 && (d[0] & 0xff) == 0xFF && (d[1] & 0xff) == 0xD8) return "image/jpeg";
        if (d.length > 6 && d[0] == 'G' && d[1] == 'I' && d[2] == 'F') return "image/gif";
        if (d.length > 2 && d[0] == 'B' && d[1] == 'M') return "image/bmp";
        String start = new String(d, 0, Math.min(d.length, 1024), StandardCharsets.UTF_8);
        if (start.contains("<svg")) return "image/svg+xml";
        return null;
    }

    /** An image linked by the document (not inside it): a file:// address, or relative to the document. */
    private static byte[] linkedFile(File folder, String href) {
        try {
            Path path = href.startsWith("file:") ? Path.of(URI.create(href))
                    : folder == null ? null : folder.toPath().resolve(java.net.URLDecoder.decode(href, StandardCharsets.UTF_8));
            if (path == null || !Files.isRegularFile(path) || Files.size(path) > MAX_IMAGE_BYTES * 2) return null;
            return Files.readAllBytes(path);
        } catch (Exception e) {
            return null;
        }
    }

    private static String widthAttr(Integer width) {
        return width == null || width <= 0 ? "" : " width=\"" + width + "\"";
    }

    private static Integer lengthToPx(String length) {
        Matcher m = Pattern.compile("([\\d.]+)(cm|mm|in|pt|px|pc)").matcher(length);
        if (!m.matches()) return null;
        double value = Double.parseDouble(m.group(1));
        double px = switch (m.group(2)) {
            case "cm" -> value * 96 / 2.54;
            case "mm" -> value * 96 / 25.4;
            case "in" -> value * 96;
            case "pt" -> value * 96 / 72;
            case "pc" -> value * 16;
            default -> value;
        };
        return (int) Math.round(px);
    }

    private static String link(String href, String inner) {
        if (href == null) return inner;
        href = href.strip();
        if (!href.matches("(?i)(https?://|mailto:|ftp://|#).*") && href.matches("(?i)www\\..*")) href = "https://" + href;
        if (!href.matches("(?i)(https?://|mailto:|ftp://).*")) return inner;
        return "<a href=\"" + escape(href) + "\">" + inner + "</a>";
    }

    private static String align(String value) {
        return switch (value) {
            case "center" -> "center";
            case "end", "right" -> "right";
            case "justify", "both", "distribute" -> "justify";
            default -> null;
        };
    }

    private static String color(String value, String ignored) {
        if (value == null || !value.matches("#[0-9A-Fa-f]{6}")) return null;
        return value.equalsIgnoreCase(ignored) ? null : value.toLowerCase(Locale.ROOT);
    }

    private static int clamp(String value, int min, int max) {
        try {
            return Math.max(min, Math.min(max, Integer.parseInt(value.strip())));
        } catch (NumberFormatException e) {
            return min;
        }
    }

    private static Element child(Element parent, String tag) {
        for (Element e : parent.children()) if (e.tagName().equals(tag)) return e;
        return null;
    }

    private static Document xml(byte[] data) {
        return Jsoup.parse(new String(data, StandardCharsets.UTF_8), "", Parser.xmlParser());
    }

    private static ZipFile open(File file) throws IOException {
        try {
            return new ZipFile(file);
        } catch (IOException e) {
            throw new IOException("il file è danneggiato o non è nel formato previsto");
        }
    }

    private static byte[] read(ZipFile zip, String name) throws IOException {
        ZipEntry entry = zip.getEntry(name);
        if (entry == null) return null;
        try (var in = zip.getInputStream(entry)) {
            return in.readAllBytes();
        }
    }

    private static String readText(File file) throws IOException {
        byte[] data = Files.readAllBytes(file.toPath());
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(data)).toString().replace("﻿", "");
        } catch (CharacterCodingException e) {
            return new String(data, Charset.forName("windows-1252"));
        }
    }

    private static String extension(File file) {
        String name = file.getName();
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static String escape(String text) {
        return DocumentHtml.escape(text);
    }
}
