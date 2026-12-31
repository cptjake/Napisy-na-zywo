package org.vosk.livesubtitle;

import static org.junit.Assert.assertEquals;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Collections;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import javax.xml.parsers.DocumentBuilderFactory;

public class TranscriptDocumentTest {
    @Test
    public void timingsAreKeptWithTheFile() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        List<BookFormatter.Word> words = Collections.singletonList(new BookFormatter.Word("B&C.", 1, 0.5));
        TranscriptDocument.write(out, "Tytuł", "Język", new BookFormatter(true).format(words), false, words);
        ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()));
        ZipEntry entry;
        do entry = zip.getNextEntry(); while (!entry.getName().equals("customXml/item1.xml"));
        Document xml = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(zip);
        assertEquals("B&C.\t1.00\t0.50\n", xml.getDocumentElement().getTextContent());
    }

    @Test
    public void paragraphsAreUnwrappedAndEscaped() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        TranscriptDocument.write(out, "Tytuł", "Język", "Raz\ndwa.\n\nByć w domu < B & C.\n");
        ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()));
        ZipEntry entry;
        do entry = zip.getNextEntry(); while (!entry.getName().equals("word/document.xml"));
        Document xml = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(zip);
        NodeList texts = xml.getElementsByTagName("w:t");
        assertEquals(4, texts.getLength());
        assertEquals("Raz dwa.", texts.item(2).getTextContent());
        assertEquals("Być w\u00a0domu < B & C.", texts.item(3).getTextContent());
    }
}
