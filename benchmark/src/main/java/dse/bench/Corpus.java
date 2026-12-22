package dse.bench;

import dse.index.Document;
import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream;

/**
 * Turns the Wikipedia dump into a plain file with one article per line: id, title, body,
 * separated by tabs. Decompressing is slow, so every benchmark reads this file instead, and
 * indexing times do not include XML parsing.
 */
final class Corpus {
    private Corpus() {}

    static int extract(Path dump, Path target) throws IOException, XMLStreamException {
        // The JDK caps the total size of XML text to stop attacks. This file is trusted and large.
        System.setProperty("jdk.xml.totalEntitySizeLimit", "0");
        System.setProperty("jdk.xml.maxGeneralEntitySizeLimit", "0");
        System.setProperty("jdk.xml.entityExpansionLimit", "0");
        XMLInputFactory factory = XMLInputFactory.newInstance();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLInputFactory.IS_COALESCING, true);
        int articles = 0;
        try (InputStream in = new BZip2CompressorInputStream(new BufferedInputStream(Files.newInputStream(dump), 1 << 16), true);
             BufferedWriter out = Files.newBufferedWriter(target)) {
            XMLStreamReader xml = factory.createXMLStreamReader(in, "UTF-8");
            String title = "";
            String id = null;
            String namespace = "";
            boolean redirect = false;
            while (xml.hasNext()) {
                if (xml.next() != XMLStreamConstants.START_ELEMENT) continue;
                switch (xml.getLocalName()) {
                    case "page" -> {
                        id = null;
                        redirect = false;
                    }
                    case "title" -> title = xml.getElementText();
                    case "ns" -> namespace = xml.getElementText();
                    case "redirect" -> redirect = true;
                    case "id" -> {
                        String value = xml.getElementText();
                        if (id == null) id = value;  // the page id comes first, then revision and user ids
                    }
                    case "text" -> {
                        String body = xml.getElementText();
                        if (!namespace.equals("0") || redirect) continue;  // 0 = articles
                        out.write(id + "\t" + title + "\t" + WikiText.strip(body) + "\n");
                        articles++;
                    }
                    default -> { }
                }
            }
        }
        return articles;
    }

    static void forEach(Path corpus, Consumer<Document> action) throws IOException {
        try (BufferedReader in = Files.newBufferedReader(corpus)) {
            for (String line = in.readLine(); line != null; line = in.readLine()) {
                String[] parts = line.split("\t", 3);
                action.accept(new Document(parts[0], parts[1], parts[2]));
            }
        }
    }
}
