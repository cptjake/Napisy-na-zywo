package org.vosk.livesubtitle;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Writes a transcript as a minimal Word document. */
final class TranscriptDocument {
    static final String MIME_TYPE = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

    private static final String HEADER = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n";
    private static final String CONTENT_TYPES = HEADER
            + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
            + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
            + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
            + "<Override PartName=\"/word/document.xml\" ContentType=\"" + MIME_TYPE + ".main+xml\"/>"
            + "</Types>";
    private static final String RELATIONSHIPS = HEADER
            + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
            + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>"
            + "</Relationships>";

    private static final String SERIF = "Georgia";
    private static final String SANS = "Arial";
    private static final String BODY_SPACING = "<w:spacing w:after=\"240\" w:line=\"300\" w:lineRule=\"auto\"/>";

    private TranscriptDocument() {}

    /** @param body paragraphs separated by blank lines; single line breaks are only wrapping */
    static void write(OutputStream output, String title, String subtitle, String body) throws IOException {
        List<BookFormatter.Block> blocks = new ArrayList<>();
        for (String text : body.trim().split("\n\n")) {
            blocks.add(new BookFormatter.Block(BookFormatter.Kind.PARAGRAPH, null, text.replace('\n', ' '), 0));
        }
        write(output, title, subtitle, blocks, false);
    }

    static void write(OutputStream output, String title, String subtitle, List<BookFormatter.Block> blocks,
                      boolean timestamps) throws IOException {
        StringBuilder xml = new StringBuilder(HEADER)
                .append("<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>");
        String gray = "<w:color w:val=\"808080\"/>";
        paragraph(xml, "<w:spacing w:after=\"0\"/>", run(title, SANS, 18, gray));
        paragraph(xml, "<w:spacing w:after=\"480\"/>", run(subtitle, SANS, 18, gray));
        for (BookFormatter.Block block : blocks) {
            String time = timestamps ? run(BookLayout.time(block.start) + " ", SANS, 16, gray) : "";
            String text = BookLayout.withoutOrphans(block.text);
            switch (block.kind) {
                case HEADING:
                    paragraph(xml, "<w:keepNext/><w:spacing w:before=\"480\" w:after=\"240\"/>",
                            time + run(text, SANS, 40, "<w:b/>"));
                    break;
                case DIALOGUE:
                    paragraph(xml, BODY_SPACING + "<w:ind w:left=\"1134\" w:hanging=\"425\"/>",
                            time + run(block.speaker + ": ", "Courier New", 22, "<w:b/>") + run(text, SERIF, 24, ""));
                    break;
                default:
                    // An introduction such as "She said:" stays on the page of what it introduces.
                    paragraph(xml, (text.endsWith(":") ? "<w:keepNext/>" : "") + BODY_SPACING + "<w:jc w:val=\"both\"/>", time + run(text, SERIF, 24, ""));
            }
        }
        xml.append("<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/>")
                .append("<w:pgMar w:top=\"1418\" w:right=\"1418\" w:bottom=\"1418\" w:left=\"1418\"")
                .append(" w:header=\"709\" w:footer=\"709\" w:gutter=\"0\"/></w:sectPr></w:body></w:document>");
        try (ZipOutputStream zip = new ZipOutputStream(output)) {
            entry(zip, "[Content_Types].xml", CONTENT_TYPES);
            entry(zip, "_rels/.rels", RELATIONSHIPS);
            entry(zip, "word/document.xml", xml.toString());
        }
    }

    private static void paragraph(StringBuilder xml, String properties, String runs) {
        xml.append("<w:p><w:pPr>").append(properties).append("</w:pPr>").append(runs).append("</w:p>");
    }

    /** @param halfPoints font size, in Word's unit of half a point */
    private static String run(String text, String font, int halfPoints, String style) {
        return "<w:r><w:rPr><w:rFonts w:ascii=\"" + font + "\" w:hAnsi=\"" + font + "\" w:cs=\"" + font + "\"/>"
                + style + "<w:sz w:val=\"" + halfPoints + "\"/></w:rPr><w:t xml:space=\"preserve\">"
                + text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;") + "</w:t></w:r>";
    }

    private static void entry(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
