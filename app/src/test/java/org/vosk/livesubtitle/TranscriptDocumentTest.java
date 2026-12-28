package org.vosk.livesubtitle;

import static org.junit.Assert.assertEquals;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import javax.xml.parsers.DocumentBuilderFactory;

public class TranscriptDocumentTest {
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
