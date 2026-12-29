package be.capstan.customizer.core.merge;

import org.omegat.util.Preferences;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class PrefsMerger implements FileMerger {

    private static final Pattern LEAF_ELEMENT = Pattern.compile(
            "<(?!/?(?:omegat|preference)\\b)([A-Za-z_][\\w.-]*)>([\\s\\S]*?)</\\1>"
    );
    private static final Pattern BARE_AMP = Pattern.compile(
            "&(?!(?:amp|lt|gt|quot|apos|#\\d+|#x[0-9a-fA-F]+);)"
    );
    private static final Pattern INT_VALUE = Pattern.compile("-?\\d+");

    private volatile boolean lastMergeHadColorChanges = false;

    public boolean hadColorChanges() {
        return lastMergeHadColorChanges;
    }

    @Override
    public void merge(Path remoteFile, Path localFile) throws Exception {
        lastMergeHadColorChanges = false;
        Document doc = parseLenient(remoteFile);
        NodeList prefNodes = doc.getElementsByTagName("preference");
        if (prefNodes.getLength() == 0) {
            return;
        }
        NodeList children = prefNodes.item(0).getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node node = children.item(i);
            if (node.getNodeType() != Node.ELEMENT_NODE) {
                continue;
            }
            Element el = (Element) node;
            String key = el.getTagName();
            String value = el.getTextContent();
            if (isColorKey(key)) {
                lastMergeHadColorChanges = true;
            }
            applyPreference(key, value);
        }
        Preferences.save();
    }

    private static boolean isColorKey(String key) {
        String lower = key.toLowerCase(Locale.ROOT);
        return lower.contains("color") || lower.startsWith("theme_");
    }

    private static void applyPreference(String key, String value) {
        if ("true".equalsIgnoreCase(value) || "false".equalsIgnoreCase(value)) {
            try {
                Preferences.setPreference(key, Boolean.parseBoolean(value));
            } catch (ClassCastException ex) {
                Preferences.setPreference(key, value);
            }
            return;
        }
        if (INT_VALUE.matcher(value).matches()) {
            try {
                Preferences.setPreference(key, Integer.parseInt(value));
                return;
            } catch (NumberFormatException | ClassCastException ignored) {
            }
        }
        Preferences.setPreference(key, value);
    }

    private static Document parseLenient(Path file) throws Exception {
        String xml = Files.readString(file, StandardCharsets.UTF_8);
        try {
            return parseString(xml);
        } catch (SAXException ex) {
            return parseString(sanitizeLeafElements(xml));
        }
    }

    private static Document parseString(String xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        DocumentBuilder builder = factory.newDocumentBuilder();
        return builder.parse(new InputSource(new StringReader(xml)));
    }

    private static String sanitizeLeafElements(String xml) {
        Matcher m = LEAF_ELEMENT.matcher(xml);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String tag = m.group(1);
            String body = m.group(2);
            String escaped = BARE_AMP.matcher(body).replaceAll("&amp;")
                    .replace("<", "&lt;")
                    .replace(">", "&gt;");
            m.appendReplacement(sb, Matcher.quoteReplacement("<" + tag + ">" + escaped + "</" + tag + ">"));
        }
        m.appendTail(sb);
        return sb.toString();
    }
}
