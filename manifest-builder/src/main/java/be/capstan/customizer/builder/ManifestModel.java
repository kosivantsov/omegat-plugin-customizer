package be.capstan.customizer.builder;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

public final class ManifestModel {

    public String metaVersion = "";
    public String baseUrl = "";
    public final Map<String, StreamData> streams = new LinkedHashMap<>();

    public static final class StreamData {
        public String name;
        public String version = "1.0.0";
        public String description = "";
        public String inherits = "";
        public final Map<String, EntryData> installs = new LinkedHashMap<>();
        public final Map<String, String> removals = new LinkedHashMap<>(); // path -> source tag

        public StreamData(String name) {
            this.name = name;
        }

        public StreamData copyAs(String newName) {
            StreamData copy = new StreamData(newName);
            copy.version = this.version;
            copy.description = this.description;
            copy.inherits = this.inherits;
            for (Map.Entry<String, EntryData> e : this.installs.entrySet()) {
                copy.installs.put(e.getKey(), e.getValue().copy());
            }
            copy.removals.putAll(this.removals);
            return copy;
        }
    }

    public static final class EntryData {
        public String targetPath;
        public String mode = "tracked"; // strict | tracked | merge
        public String sha256 = "";
        public Path localSourceFile;
        public boolean osSpecific = false;
        public final Map<String, OsVariant> osVariants = new LinkedHashMap<>(); // keys: "w", "m", "l"

        public EntryData(String targetPath) {
            this.targetPath = targetPath;
        }

        public EntryData copy() {
            EntryData c = new EntryData(this.targetPath);
            c.mode = this.mode;
            c.sha256 = this.sha256;
            c.localSourceFile = this.localSourceFile;
            c.osSpecific = this.osSpecific;
            for (Map.Entry<String, OsVariant> e : this.osVariants.entrySet()) {
                c.osVariants.put(e.getKey(), e.getValue().copy());
            }
            return c;
        }
    }

    public static final class OsVariant {
        public String repoPath;
        public String mode = "tracked";
        public String sha256 = "";
        public Path localSourceFile;

        public OsVariant(String repoPath, String mode, String sha256, Path localSourceFile) {
            this.repoPath = repoPath;
            this.mode = (mode == null || mode.isBlank()) ? "tracked" : mode;
            this.sha256 = sha256 == null ? "" : sha256;
            this.localSourceFile = localSourceFile;
        }

        public OsVariant copy() {
            return new OsVariant(repoPath, mode, sha256, localSourceFile);
        }
    }

    public static final class PluginMeta {
        public final String name;
        public final String version;
        public final String author;

        public PluginMeta(String name, String version, String author) {
            this.name = name;
            this.version = version;
            this.author = author;
        }
    }

    public static ManifestModel createDefault() {
        ManifestModel m = new ManifestModel();
        m.streams.put("default", new StreamData("default"));
        return m;
    }

    public static ManifestModel parse(Path file) throws IOException {
        ManifestModel model = new ManifestModel();
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        String section = "";
        StreamData currentStream = null;
        EntryData currentOsEntry = null;

        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) {
                continue;
            }
            if (line.startsWith("[") && line.endsWith("]")) {
                section = line.substring(1, line.length() - 1).trim();
                currentOsEntry = null;
                if (section.startsWith("stream:")) {
                    String sName = section.substring("stream:".length()).trim();
                    currentStream = model.streams.computeIfAbsent(sName, StreamData::new);
                } else {
                    currentStream = null;
                }
                continue;
            }
            if ("meta".equalsIgnoreCase(section)) {
                int eq = line.indexOf('=');
                if (eq > 0) {
                    String k = line.substring(0, eq).trim();
                    String v = line.substring(eq + 1).trim();
                    if ("version".equalsIgnoreCase(k)) {
                        model.metaVersion = v;
                    } else if ("base_url".equalsIgnoreCase(k)) {
                        model.baseUrl = v;
                    }
                }
                continue;
            }
            if (currentStream == null) {
                continue;
            }

            if (currentOsEntry != null && (line.startsWith("w ") || line.startsWith("m ") || line.startsWith("l ")
                    || line.startsWith("w\t") || line.startsWith("m\t") || line.startsWith("l\t"))) {
                String osKey = line.substring(0, 1);
                String rest = line.substring(1).trim();
                String[] parsed = parseEntryTokens(rest);
                if (parsed != null) {
                    currentOsEntry.osVariants.put(osKey, new OsVariant(parsed[0], parsed[1], parsed[2], null));
                    currentOsEntry.mode = parsed[1];
                }
                continue;
            } else if (currentOsEntry != null) {
                currentOsEntry = null;
            }

            if (line.startsWith("@")) {
                String target = normalizeRelPath(line.substring(1).trim());
                if (!target.isEmpty()) {
                    EntryData ed = new EntryData(target);
                    ed.osSpecific = true;
                    currentStream.installs.put(target, ed);
                    currentOsEntry = ed;
                }
            } else if (line.startsWith("+")) {
                String[] parsed = parseEntryTokens(line.substring(1).trim());
                if (parsed != null) {
                    EntryData ed = new EntryData(parsed[0]);
                    ed.mode = parsed[1];
                    ed.sha256 = parsed[2];
                    currentStream.installs.put(ed.targetPath, ed);
                }
            } else if (line.startsWith("-")) {
                String path = normalizeRelPath(line.substring(1).trim());
                if (!path.isEmpty()) {
                    currentStream.removals.put(path, Messages.get("removals.source.manifest"));
                }
            } else {
                int eq = line.indexOf('=');
                if (eq > 0) {
                    String k = line.substring(0, eq).trim();
                    String v = line.substring(eq + 1).trim();
                    if ("version".equalsIgnoreCase(k)) {
                        currentStream.version = v;
                    } else if ("description".equalsIgnoreCase(k)) {
                        currentStream.description = v;
                    } else if ("inherits".equalsIgnoreCase(k)) {
                        currentStream.inherits = v;
                    }
                }
            }
        }
        if (model.streams.isEmpty()) {
            model.streams.put("default", new StreamData("default"));
        }
        return model;
    }

    private static String[] parseEntryTokens(String rest) {
        String[] parts = rest.split("\\s+");
        if (parts.length < 3) {
            return null;
        }
        String hashToken = parts[parts.length - 1];
        String modeToken = parts[parts.length - 2].toLowerCase(Locale.ROOT);
        int modeIdx = rest.lastIndexOf(parts[parts.length - 2]);
        if (modeIdx <= 0) {
            return null;
        }
        String path = normalizeRelPath(rest.substring(0, modeIdx).trim());
        String hash = hashToken.startsWith("sha256:") ? hashToken.substring(7) : hashToken;
        return new String[]{path, modeToken, hash};
    }

    public String serialize() {
        StringBuilder sb = new StringBuilder();
        if ((metaVersion != null && !metaVersion.isBlank()) || (baseUrl != null && !baseUrl.isBlank())) {
            sb.append("[meta]\n");
            if (metaVersion != null && !metaVersion.isBlank()) {
                sb.append("version=").append(metaVersion.trim()).append("\n");
            }
            if (baseUrl != null && !baseUrl.isBlank()) {
                sb.append("base_url=").append(baseUrl.trim()).append("\n");
            }
            sb.append("\n");
        }
        for (StreamData stream : streams.values()) {
            sb.append("[stream:").append(stream.name).append("]\n");
            sb.append("version=").append(stream.version == null || stream.version.isBlank() ? "1.0.0" : stream.version.trim()).append("\n");
            if (stream.description != null && !stream.description.isBlank()) {
                sb.append("description=").append(stream.description.trim()).append("\n");
            }
            if (stream.inherits != null && !stream.inherits.isBlank()) {
                sb.append("inherits=").append(stream.inherits.trim()).append("\n");
            }
            List<String> keys = new ArrayList<>(stream.installs.keySet());
            Collections.sort(keys);
            for (String key : keys) {
                EntryData ed = stream.installs.get(key);
                if (ed.osSpecific) {
                    sb.append("@ ").append(ed.targetPath).append("\n");
                    for (String osKey : new String[]{"w", "m", "l"}) {
                        OsVariant v = ed.osVariants.get(osKey);
                        if (v != null && v.repoPath != null && !v.repoPath.isBlank()) {
                            sb.append("  ").append(osKey).append(" ").append(v.repoPath)
                                    .append(" ").append(v.mode)
                                    .append(" sha256:").append(v.sha256).append("\n");
                        }
                    }
                } else {
                    sb.append("+ ").append(ed.targetPath)
                            .append(" ").append(ed.mode)
                            .append(" sha256:").append(ed.sha256).append("\n");
                }
            }
            List<String> rems = new ArrayList<>(stream.removals.keySet());
            Collections.sort(rems);
            for (String r : rems) {
                sb.append("- ").append(r).append("\n");
            }
            sb.append("\n");
        }
        return sb.toString();
    }

    public Map<String, EntryData> resolveInheritedInstalls(String streamName) {
        Map<String, EntryData> result = new LinkedHashMap<>();
        StreamData s = streams.get(streamName);
        if (s == null || s.inherits == null || s.inherits.isBlank()) {
            return result;
        }
        resolveRecursive(s.inherits, result, new LinkedHashSet<>());
        return result;
    }

    private void resolveRecursive(String streamName, Map<String, EntryData> out, Set<String> visited) {
        if (streamName == null || streamName.isBlank() || !visited.add(streamName)) {
            return;
        }
        StreamData s = streams.get(streamName);
        if (s == null) {
            return;
        }
        if (s.inherits != null && !s.inherits.isBlank()) {
            resolveRecursive(s.inherits, out, visited);
        }
        for (String rem : s.removals.keySet()) {
            out.remove(rem);
        }
        for (Map.Entry<String, EntryData> e : s.installs.entrySet()) {
            out.put(e.getKey(), e.getValue());
        }
    }

    public Set<String> allUsedRepoPaths() {
        Set<String> used = new LinkedHashSet<>();
        for (StreamData s : streams.values()) {
            for (EntryData ed : s.installs.values()) {
                if (ed.osSpecific) {
                    for (OsVariant v : ed.osVariants.values()) {
                        if (v.repoPath != null && !v.repoPath.isBlank()) {
                            used.add(v.repoPath);
                        }
                    }
                } else {
                    used.add(ed.targetPath);
                }
            }
        }
        return used;
    }

    public static String sha256(Path file) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (InputStream in = Files.newInputStream(file)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    md.update(buf, 0, n);
                }
            }
            return toHex(md.digest());
        } catch (IOException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IOException(ex);
        }
    }

    public static String sha256(byte[] data) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return toHex(md.digest(data));
        } catch (Exception ex) {
            throw new IOException(ex);
        }
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    public static PluginMeta readPluginMeta(Path jarPath) {
        if (jarPath == null || !Files.isRegularFile(jarPath) || !jarPath.toString().endsWith(".jar")) {
            return new PluginMeta("-", "-", "-");
        }
        try (JarFile jar = new JarFile(jarPath.toFile())) {
            Manifest mf = jar.getManifest();
            if (mf == null) {
                return new PluginMeta(jarPath.getFileName().toString(), "-", "-");
            }
            Attributes a = mf.getMainAttributes();
            String name = firstNonBlank(a.getValue("Plugin-Name"), a.getValue("Implementation-Title"), jarPath.getFileName().toString());
            String ver = firstNonBlank(a.getValue("Plugin-Version"), a.getValue("Implementation-Version"), "-");
            String author = firstNonBlank(a.getValue("Plugin-Author"), a.getValue("Implementation-Vendor"), "-");
            return new PluginMeta(name, ver, author);
        } catch (Exception ex) {
            return new PluginMeta(jarPath.getFileName().toString(), "-", "-");
        }
    }

    private static String firstNonBlank(String... vals) {
        for (String v : vals) {
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return "";
    }

    public static String normalizeRelPath(String p) {
        return p.replace('\\', '/').replaceAll("^/+", "");
    }

    public static String defaultModeFor(String relPath) {
        String norm = normalizeRelPath(relPath);
        if ("omegat.prefs".equals(norm) || "omegat.autotext".equals(norm) || "finder.xml".equals(norm)) {
            return "merge";
        }
        if (norm.startsWith("plugins/") && norm.endsWith(".jar")) {
            return "strict";
        }
        return "tracked";
    }
}