package be.capstan.customizer.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Parses the unified INI-style manifest supporting:
 * - [meta] (version, base_url)
 * - [stream:<name>] (version, description, inherits)
 * - + <path> <mode> sha256:<hash>
 * - - <path>  (automatically overrides inherited + entries for <path>)
 * - @ <target_path>
 *     w <remote_win> <mode> sha256:<hash>
 *     m <remote_mac> <mode> sha256:<hash>
 *     l <remote_linux> <mode> sha256:<hash>
 */
public final class CustomizationManifest {

    public enum SyncMode {
        STRICT,
        TRACKED,
        MERGE;

        public static SyncMode parse(String token) {
            switch (token.toLowerCase(Locale.ROOT)) {
                case "strict":
                    return STRICT;
                case "tracked":
                    return TRACKED;
                case "merge":
                    return MERGE;
                default:
                    throw new IllegalArgumentException("Unknown sync mode: " + token);
            }
        }
    }

    public static final class FileEntry {
        public final String path;
        public final String remotePath;
        public final SyncMode mode;
        public final String sha256;

        public FileEntry(String path, String remotePath, SyncMode mode, String sha256) {
            this.path = path;
            this.remotePath = remotePath;
            this.mode = mode;
            this.sha256 = sha256;
        }
    }

    public static final class OsMappingBlock {
        public final String targetPath;
        public FileEntry win;
        public FileEntry mac;
        public FileEntry linux;

        public OsMappingBlock(String targetPath) {
            this.targetPath = targetPath;
        }

        public FileEntry resolveForCurrentOs() {
            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            if (os.contains("mac") || os.contains("darwin")) {
                return mac != null ? mac : win;
            }
            if (os.contains("win")) {
                return win;
            }
            // Linux and other OSes: use Linux if defined, else Windows
            return linux != null ? linux : win;
        }
    }

    public static final class StreamSection {
        public final String name;
        public String version = "";
        public String description = "";
        public String inherits = "";
        public final Map<String, FileEntry> installs = new LinkedHashMap<>();
        public final List<String> removals = new ArrayList<>();

        public StreamSection(String name) {
            this.name = name;
        }
    }

    public String metaVersion = "";
    public String baseUrl = "";
    public final Map<String, StreamSection> streams = new LinkedHashMap<>();

    public static CustomizationManifest parseFile(Path file) throws IOException {
        return parse(Files.readString(file, StandardCharsets.UTF_8));
    }

    public static CustomizationManifest parse(String content) {
        CustomizationManifest manifest = new CustomizationManifest();
        String currentSection = "";
        StreamSection currentStream = null;
        OsMappingBlock currentOsBlock = null;

        for (String rawLine : content.split("\\R")) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) {
                continue;
            }
            if (line.startsWith("[") && line.endsWith("]")) {
                flushOsBlock(currentStream, currentOsBlock);
                currentOsBlock = null;
                currentSection = line.substring(1, line.length() - 1).trim();
                if (currentSection.startsWith("stream:")) {
                    String streamName = currentSection.substring("stream:".length()).trim();
                    currentStream = manifest.streams.computeIfAbsent(streamName, StreamSection::new);
                } else {
                    currentStream = null;
                }
                continue;
            }

            if ("meta".equals(currentSection)) {
                int eq = line.indexOf('=');
                if (eq > 0) {
                    String k = line.substring(0, eq).trim();
                    String v = line.substring(eq + 1).trim();
                    if ("version".equals(k)) {
                        manifest.metaVersion = v;
                    } else if ("base_url".equals(k)) {
                        manifest.baseUrl = v.endsWith("/") ? v : v + "/";
                    }
                }
                continue;
            }

            if (currentStream == null) {
                continue;
            }

            if (currentOsBlock != null && (line.startsWith("w ") || line.startsWith("m ") || line.startsWith("l ")
                    || line.startsWith("w\t") || line.startsWith("m\t") || line.startsWith("l\t"))) {
                char osKey = line.charAt(0);
                String rest = line.substring(1).trim();
                FileEntry entry = parseFileEntry(currentOsBlock.targetPath, rest);
                if (entry != null) {
                    if (osKey == 'w') {
                        currentOsBlock.win = entry;
                    } else if (osKey == 'm') {
                        currentOsBlock.mac = entry;
                    } else if (osKey == 'l') {
                        currentOsBlock.linux = entry;
                    }
                }
                continue;
            } else if (currentOsBlock != null) {
                flushOsBlock(currentStream, currentOsBlock);
                currentOsBlock = null;
            }

            if (line.startsWith("@")) {
                String targetPath = line.substring(1).trim();
                if (!targetPath.isEmpty()) {
                    currentOsBlock = new OsMappingBlock(targetPath);
                }
            } else if (line.startsWith("+")) {
                String rest = line.substring(1).trim();
                FileEntry entry = parseFileEntry(null, rest);
                if (entry != null) {
                    currentStream.installs.put(entry.path, entry);
                }
            } else if (line.startsWith("-")) {
                String relPath = line.substring(1).trim();
                if (!relPath.isEmpty()) {
                    currentStream.removals.add(relPath);
                }
            } else {
                int eq = line.indexOf('=');
                if (eq > 0) {
                    String k = line.substring(0, eq).trim();
                    String v = line.substring(eq + 1).trim();
                    switch (k) {
                        case "version":
                            currentStream.version = v;
                            break;
                        case "description":
                            currentStream.description = v;
                            break;
                        case "inherits":
                            currentStream.inherits = v;
                            break;
                        default:
                            break;
                    }
                }
            }
        }
        flushOsBlock(currentStream, currentOsBlock);
        return manifest;
    }

    private static void flushOsBlock(StreamSection stream, OsMappingBlock block) {
        if (stream == null || block == null) {
            return;
        }
        FileEntry resolved = block.resolveForCurrentOs();
        if (resolved != null) {
            stream.installs.put(resolved.path, resolved);
        }
    }

    private static FileEntry parseFileEntry(String forcedTargetPath, String rest) {
        String[] parts = rest.split("\\s+");
        if (parts.length < 3) {
            return null;
        }
        String hashToken = parts[parts.length - 1];
        String modeToken = parts[parts.length - 2];
        int modeIdx = rest.lastIndexOf(modeToken);
        if (modeIdx <= 0) {
            return null;
        }
        String remotePath = rest.substring(0, modeIdx).trim();
        String targetPath = forcedTargetPath != null ? forcedTargetPath : remotePath;
        String hash = hashToken.startsWith("sha256:") ? hashToken.substring(7) : hashToken;
        return new FileEntry(targetPath, remotePath, SyncMode.parse(modeToken), hash);
    }

    public StreamSection resolveStream(String name) {
        StreamSection target = streams.get(name);
        if (target == null) {
            return null;
        }
        StreamSection resolved = new StreamSection(name);
        resolved.version = target.version.isEmpty() ? metaVersion : target.version;
        resolved.description = target.description;

        if (!target.inherits.isEmpty() && !target.inherits.equals(name)) {
            StreamSection parent = resolveStream(target.inherits);
            if (parent != null) {
                resolved.installs.putAll(parent.installs);
                resolved.removals.addAll(parent.removals);
            }
        }

        // Child installs override inherited installs and cancel inherited removals
        for (Map.Entry<String, FileEntry> e : target.installs.entrySet()) {
            resolved.installs.put(e.getKey(), e.getValue());
            resolved.removals.remove(e.getKey());
        }

        // Child removals automatically override inherited installs
        for (String rem : target.removals) {
            resolved.installs.remove(rem);
            if (!resolved.removals.contains(rem)) {
                resolved.removals.add(rem);
            }
        }
        return resolved;
    }
}
