package org.vosk.livesubtitle;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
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

    private TranscriptDocument() {}

    /** @param body paragraphs separated by blank lines; single line breaks are only wrapping */
    static void write(OutputStream output, String title, String subtitle, String body) throws IOException {
        StringBuilder xml = new StringBuilder(HEADER)
                .append("<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>");
        paragraph(xml, title, 36, "<w:b/>", 60);
        paragraph(xml, subtitle, 20, "<w:color w:val=\"666666\"/>", 360);
        for (String text : body.trim().split("\n\n")) paragraph(xml, text.replace('\n', ' '), 24, "", 200);
        xml.append("<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/>")
                .append("<w:pgMar w:top=\"1418\" w:right=\"1418\" w:bottom=\"1418\" w:left=\"1418\"")
                .append(" w:header=\"709\" w:footer=\"709\" w:gutter=\"0\"/></w:sectPr></w:body></w:document>");
        try (ZipOutputStream zip = new ZipOutputStream(output)) {
            entry(zip, "[Content_Types].xml", CONTENT_TYPES);
            entry(zip, "_rels/.rels", RELATIONSHIPS);
            entry(zip, "word/document.xml", xml.toString());
        }
    }

    /** @param halfPoints font size, in Word's unit of half a point */
    private static void paragraph(StringBuilder xml, String text, int halfPoints, String style, int spaceAfter) {
        xml.append("<w:p><w:pPr><w:spacing w:after=\"").append(spaceAfter)
                .append("\" w:line=\"300\" w:lineRule=\"auto\"/></w:pPr><w:r><w:rPr>")
                .append("<w:rFonts w:ascii=\"Georgia\" w:hAnsi=\"Georgia\" w:cs=\"Georgia\"/>").append(style)
                .append("<w:sz w:val=\"").append(halfPoints).append("\"/></w:rPr><w:t xml:space=\"preserve\">")
                .append(text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"))
                .append("</w:t></w:r></w:p>");
    }

    private static void entry(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
