package be.capstan.customizer.builder;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

public final class PrefsXmlHelper {

    private PrefsXmlHelper() {
    }

    public static Map<String, String> readPrefs(Path file) throws IOException {
        Map<String, String> map = new LinkedHashMap<>();
        if (file == null || !Files.isRegularFile(file)) {
            return map;
        }
        try (InputStream in = Files.newInputStream(file)) {
            DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
            dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            Document doc = dbf.newDocumentBuilder().parse(in);
            NodeList prefNodes = doc.getElementsByTagName("preference");
            if (prefNodes.getLength() == 0) {
                return map;
            }
            Node pref = prefNodes.item(0);
            NodeList children = pref.getChildNodes();
            for (int i = 0; i < children.getLength(); i++) {
                Node n = children.item(i);
                if (n.getNodeType() == Node.ELEMENT_NODE) {
                    Element el = (Element) n;
                    map.put(el.getTagName(), el.getTextContent() == null ? "" : el.getTextContent());
                }
            }
        } catch (Exception ex) {
            throw new IOException("Failed to parse omegat.prefs: " + ex.getMessage(), ex);
        }
        return map;
    }

    public static byte[] buildPrefsXml(Map<String, String> selectedPrefs) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" ?>\n");
        sb.append("<omegat>\n");
        sb.append("  <preference version=\"1.0\">\n");
        for (Map.Entry<String, String> e : selectedPrefs.entrySet()) {
            sb.append("    <").append(e.getKey()).append(">")
                    .append(escapeXml(e.getValue()))
                    .append("</").append(e.getKey()).append(">\n");
        }
        sb.append("  </preference>\n");
        sb.append("</omegat>\n");
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String escapeXml(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;");
    }
}