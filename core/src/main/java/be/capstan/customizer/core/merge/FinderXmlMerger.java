package be.capstan.customizer.core.merge;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

public final class FinderXmlMerger implements FileMerger {

    @Override
    public void merge(Path remoteFile, Path localFile) throws Exception {
        DocumentBuilder builder = DocumentBuilderFactory.newInstance().newDocumentBuilder();
        Document remoteDoc = builder.parse(remoteFile.toFile());
        Document outDoc = builder.newDocument();
        Element outRoot = outDoc.createElement("items");

        String priority = "1";
        Map<String, Element> merged = new LinkedHashMap<>();

        if (Files.isRegularFile(localFile)) {
            Document localDoc = builder.parse(localFile.toFile());
            String localPrio = localDoc.getDocumentElement().getAttribute("priority");
            if (localPrio != null && !localPrio.isBlank()) {
                priority = localPrio;
            }
            collectItems(localDoc, merged);
        } else {
            String remotePrio = remoteDoc.getDocumentElement().getAttribute("priority");
            if (remotePrio != null && !remotePrio.isBlank()) {
                priority = remotePrio;
            }
        }

        collectItems(remoteDoc, merged);

        outRoot.setAttribute("priority", priority);
        outDoc.appendChild(outRoot);
        for (Element item : merged.values()) {
            outRoot.appendChild(outDoc.importNode(item, true));
        }

        Path parent = localFile.getParent();
        if (parent != null && !Files.isDirectory(parent)) {
            Files.createDirectories(parent);
        }
        Transformer transformer = TransformerFactory.newInstance().newTransformer();
        transformer.setOutputProperty(OutputKeys.INDENT, "yes");
        transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
        transformer.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "4");
        transformer.transform(new DOMSource(outDoc), new StreamResult(localFile.toFile()));
    }

    private void collectItems(Document doc, Map<String, Element> target) {
        NodeList nodes = doc.getElementsByTagName("item");
        for (int i = 0; i < nodes.getLength(); i++) {
            Node n = nodes.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) {
                continue;
            }
            Element el = (Element) n;
            NodeList nameNodes = el.getElementsByTagName("name");
            if (nameNodes.getLength() > 0) {
                String name = nameNodes.item(0).getTextContent().trim();
                if (!name.isEmpty()) {
                    target.put(name, el);
                }
            }
        }
    }
}
