package be.capstan.customizer.cli;

import be.capstan.customizer.bootstrap.RepoSyncer;
import be.capstan.customizer.core.CustomizationManifest;
import be.capstan.customizer.core.CustomizationManifest.FileEntry;
import be.capstan.customizer.core.CustomizationManifest.StreamSection;
import be.capstan.customizer.core.CustomizationManifest.SyncMode;
import be.capstan.customizer.core.merge.AutotextMerger;
import be.capstan.customizer.core.merge.FileMerger;
import be.capstan.customizer.core.merge.FinderXmlMerger;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class CustomizerCli {

    private static final String SUBDIR_NAME = "capstan_customizer";
    private static final String FALLBACK_REPO_URL = "https://cat.capstan.be/OmegaT/v572/";
    private static final Pattern LEAF_ELEMENT = Pattern.compile("(<([A-Za-z0-9_.-]+)>)([^<]*)(</\\2>)");
    private static final Pattern BARE_AMP = Pattern.compile("&(?!(?:amp|lt|gt|quot|apos|#\\d+|#x[0-9a-fA-F]+);)");

    private static final Map<String, FileMerger> MERGERS = new LinkedHashMap<>();
    static {
        MERGERS.put("omegat.prefs", CustomizerCli::mergePrefsFile);
        MERGERS.put("omegat.autotext", new AutotextMerger());
        MERGERS.put("finder.xml", new FinderXmlMerger());
    }

    private CustomizerCli() {
    }

    public static void main(String[] args) {
        int code = run(args);
        System.exit(code);
    }

    public static int run(String[] args) {
        String repoUrl = readDefaultRepoUrl();
        String configDirArg = null;
        String streamName = "default";
        boolean reinstall = false;
        boolean dryRun = false;
        boolean force = false;
        boolean listStreams = false;

        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            switch (arg) {
                case "-h":
                case "--help":
                    printUsage(repoUrl);
                    return 0;
                case "--reinstall":
                    reinstall = true;
                    break;
                case "--dry-run":
                    dryRun = true;
                    break;
                case "--force":
                    force = true;
                    break;
                case "--list-streams":
                    listStreams = true;
                    break;
                case "--repo":
                case "--manifest-url":
                    if (i + 1 >= args.length) {
                        System.err.println("Missing value for " + arg);
                        return 1;
                    }
                    repoUrl = args[++i];
                    break;
                case "--config-dir":
                    if (i + 1 >= args.length) {
                        System.err.println("Missing value for " + arg);
                        return 1;
                    }
                    configDirArg = args[++i];
                    break;
                case "--stream":
                    if (i + 1 >= args.length) {
                        System.err.println("Missing value for " + arg);
                        return 1;
                    }
                    streamName = args[++i];
                    break;
                default:
                    if (arg.startsWith("--repo=")) {
                        repoUrl = arg.substring("--repo=".length());
                    } else if (arg.startsWith("--manifest-url=")) {
                        repoUrl = arg.substring("--manifest-url=".length());
                    } else if (arg.startsWith("--config-dir=")) {
                        configDirArg = arg.substring("--config-dir=".length());
                    } else if (arg.startsWith("--stream=")) {
                        streamName = arg.substring("--stream=".length());
                    } else {
                        System.err.println("Unknown argument: " + arg);
                        printUsage(repoUrl);
                        return 1;
                    }
                    break;
            }
        }

        Path configRoot = (configDirArg != null && !configDirArg.isBlank())
                ? Paths.get(configDirArg).toAbsolutePath().normalize()
                : resolveDefaultConfigDir();

        if (!listStreams && !dryRun && !force) {
            Optional<Long> runningPid = findRunningOmegaTPid();
            if (runningPid.isPresent()) {
                System.err.println("ERROR: OmegaT appears to be running (PID " + runningPid.get() + ").");
                System.err.println("Close OmegaT before running customizer-cli, or pass --force to override.");
                return 2;
            }
        }

        try {
            if (!dryRun && !listStreams) {
                Files.createDirectories(configRoot);
            }
            Path customizerDir = configRoot.resolve(SUBDIR_NAME);
            Path workDir = (dryRun || listStreams)
                    ? Files.createTempDirectory("capstan-customizer-cli-")
                    : customizerDir;
            Files.createDirectories(workDir);

            Path localRepoCache = null;
            String httpBase = null;
            Path manifestFile = workDir.resolve("manifest-remote.ini");

            if (RepoSyncer.isGitUrl(repoUrl)) {
                localRepoCache = RepoSyncer.syncGitRepo(repoUrl, workDir.resolve("repo_cache"));
                Path mf = localRepoCache.resolve("manifest.ini");
                if (!Files.isRegularFile(mf)) {
                    throw new IOException("manifest.ini not found in Git repository: " + repoUrl);
                }
                Files.copy(mf, manifestFile, StandardCopyOption.REPLACE_EXISTING);
            } else if (RepoSyncer.isFileUrl(repoUrl)) {
                localRepoCache = RepoSyncer.syncFileRepo(repoUrl, workDir.resolve("repo_cache"));
                Path mf = localRepoCache.resolve("manifest.ini");
                if (!Files.isRegularFile(mf)) {
                    throw new IOException("manifest.ini not found in local repository: " + repoUrl);
                }
                Files.copy(mf, manifestFile, StandardCopyOption.REPLACE_EXISTING);
            } else {
                String manifestUrl = repoUrl.endsWith("manifest.ini")
                        ? repoUrl
                        : RepoSyncer.normalizeBaseUrl(repoUrl) + "manifest.ini";
                RepoSyncer.downloadHttpRaw(manifestUrl, manifestFile);
                httpBase = RepoSyncer.normalizeBaseUrl(
                        repoUrl.endsWith("manifest.ini")
                                ? repoUrl.substring(0, repoUrl.length() - "manifest.ini".length())
                                : repoUrl
                );
            }

            CustomizationManifest manifest = CustomizationManifest.parseFile(manifestFile);

            if (listStreams) {
                System.out.println("Available streams in " + repoUrl + ":");
                for (StreamSection s : manifest.streams.values()) {
                    String ver = s.version.isEmpty() ? manifest.metaVersion : s.version;
                    String desc = s.description.isEmpty() ? "" : " - " + s.description;
                    System.out.println("  " + s.name + " (version " + ver + ")" + desc);
                }
                return 0;
            }

            StreamSection stream = manifest.resolveStream(streamName);
            if (stream == null) {
                System.err.println("ERROR: Stream not found in manifest: " + streamName);
                return 1;
            }

            if (httpBase != null && !manifest.baseUrl.isEmpty()) {
                httpBase = manifest.baseUrl;
            }

            Path installedStateFile = customizerDir.resolve("installed-state.properties");
            Path logFile = customizerDir.resolve("customizer.log");
            Properties installed = loadProperties(installedStateFile);

            List<FileEntry> toInstall = new ArrayList<>();
            for (FileEntry entry : stream.installs.values()) {
                if (reinstall || needsInstall(entry, configRoot, installed)) {
                    toInstall.add(entry);
                }
            }

            List<String> toRemove = new ArrayList<>();
            for (String rem : stream.removals) {
                Path target = resolveSafe(configRoot, rem);
                if (Files.exists(target)) {
                    toRemove.add(rem);
                }
            }

            System.out.println("Config dir: " + configRoot);
            System.out.println("Repository: " + repoUrl);
            System.out.println("Stream:     " + streamName + " (version " + stream.version + ")");

            if (toInstall.isEmpty() && toRemove.isEmpty()) {
                System.out.println("Already up to date.");
                return 0;
            }

            if (dryRun) {
                System.out.println("[DRY RUN] Planned changes:");
                for (FileEntry e : toInstall) {
                    System.out.println("  + " + e.path + " (" + e.mode.name().toLowerCase(Locale.ROOT) + ")");
                }
                for (String r : toRemove) {
                    System.out.println("  - " + r);
                }
                return 0;
            }

            StringBuilder log = new StringBuilder();
            log.append("[").append(LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME))
                    .append("] trigger=cli stream=").append(streamName)
                    .append(" url=").append(repoUrl).append("\n");

            int failures = 0;
            for (FileEntry entry : toInstall) {
                Path target = resolveSafe(configRoot, entry.path);
                Path tmp = customizerDir.resolve("cli-dl-" + Math.abs(entry.path.hashCode()) + ".tmp");
                try {
                    fetchEntry(entry.remotePath, localRepoCache, httpBase, tmp);
                    if (entry.mode == SyncMode.MERGE) {
                        FileMerger merger = MERGERS.get(entry.path);
                        if (merger == null) {
                            throw new IOException("No merger registered for " + entry.path);
                        }
                        merger.merge(tmp, target);
                        Files.deleteIfExists(tmp);
                        System.out.println("  MERGED  " + entry.path);
                        log.append("MERGED: ").append(entry.path).append("\n");
                    } else {
                        if (target.getParent() != null) {
                            Files.createDirectories(target.getParent());
                        }
                        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
                        System.out.println("  UPDATED " + entry.path);
                        log.append("UPDATED: ").append(entry.path).append("\n");
                    }
                    installed.setProperty("hash:" + entry.path, entry.sha256);
                } catch (Exception ex) {
                    failures++;
                    Files.deleteIfExists(tmp);
                    System.err.println("  FAILED  " + entry.path + ": " + ex.getMessage());
                    log.append("FAILED_UPDATE: ").append(entry.path).append(" - ")
                            .append(ex.getClass().getSimpleName()).append(": ").append(ex.getMessage()).append("\n");
                }
            }

            for (String rem : toRemove) {
                Path target = resolveSafe(configRoot, rem);
                try {
                    Files.deleteIfExists(target);
                    installed.setProperty("removed:" + rem, "true");
                    System.out.println("  REMOVED " + rem);
                    log.append("REMOVED: ").append(rem).append("\n");
                } catch (IOException ex) {
                    failures++;
                    System.err.println("  FAILED REMOVE " + rem + ": " + ex.getMessage());
                    log.append("FAILED_REMOVE: ").append(rem).append(" - ").append(ex.getMessage()).append("\n");
                }
            }

            installed.setProperty("stream", streamName);
            installed.setProperty("version", stream.version);
            saveProperties(installedStateFile, installed);
            Files.writeString(logFile, log.toString() + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);

            if (failures > 0) {
                System.err.println("Completed with " + failures + " error(s).");
                return 1;
            }
            System.out.println("Customization update finished.");
            return 0;
        } catch (Exception ex) {
            System.err.println("ERROR: " + ex.getMessage());
            return 1;
        }
    }

    static Path resolveDefaultConfigDir() {
        String home = System.getProperty("user.home", ".");
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            Path roaming = Paths.get(home, "AppData", "Roaming");
            if (Files.isDirectory(roaming)) {
                return roaming.resolve("OmegaT_cApStAn");
            }
            Path appData = Paths.get(home, "Application Data");
            if (Files.isDirectory(appData)) {
                return appData.resolve("OmegaT_cApStAn");
            }
            return Paths.get(home, "OmegaT_cApStAn");
        }
        if (os.contains("mac") || os.contains("darwin")) {
            return Paths.get(home, "Library", "Preferences", "OmegaT_cApStAn");
        }
        return Paths.get(home, ".omegat_capstan");
    }

    private static Optional<Long> findRunningOmegaTPid() {
        long self = ProcessHandle.current().pid();
        return ProcessHandle.allProcesses()
                .filter(ph -> ph.pid() != self)
                .filter(ph -> {
                    String cmd = ph.info().command().orElse("").toLowerCase(Locale.ROOT);
                    String cmdLine = ph.info().commandLine().orElse("").toLowerCase(Locale.ROOT);
                    if (cmdLine.contains("customizer-cli")) {
                        return false;
                    }
                    return cmd.contains("omegat") || cmdLine.contains("omegat.jar") || cmdLine.contains("org.omegat.main");
                })
                .map(ProcessHandle::pid)
                .findFirst();
    }

    private static void fetchEntry(String remotePath, Path localRepoCache, String httpBase, Path dest) throws Exception {
        if (localRepoCache != null) {
            Path src = localRepoCache.resolve(remotePath);
            if (!Files.isRegularFile(src)) {
                throw new IOException("File not found in repository: " + remotePath);
            }
            Files.copy(src, dest, StandardCopyOption.REPLACE_EXISTING);
            return;
        }
        RepoSyncer.downloadHttpRaw(httpBase + encodePath(remotePath), dest);
    }

    private static boolean needsInstall(FileEntry entry, Path configRoot, Properties installed) {
        String installedHash = installed.getProperty("hash:" + entry.path, "");
        if (!entry.sha256.equalsIgnoreCase(installedHash)) {
            return true;
        }
        Path localFile = resolveSafe(configRoot, entry.path);
        if (!Files.isRegularFile(localFile)) {
            return true;
        }
        if (entry.mode == SyncMode.STRICT) {
            try {
                return !entry.sha256.equalsIgnoreCase(sha256(localFile));
            } catch (Exception ex) {
                return true;
            }
        }
        return false;
    }

    private static void mergePrefsFile(Path remoteFile, Path localFile) throws Exception {
        Map<String, String> merged = new LinkedHashMap<>();
        if (Files.isRegularFile(localFile)) {
            readPrefsXml(localFile, merged);
        }
        readPrefsXml(remoteFile, merged);

        DocumentBuilder builder = DocumentBuilderFactory.newInstance().newDocumentBuilder();
        Document doc = builder.newDocument();
        Element root = doc.createElement("omegat");
        Element pref = doc.createElement("preference");
        pref.setAttribute("version", "1.0");
        root.appendChild(pref);
        doc.appendChild(root);

        for (Map.Entry<String, String> e : merged.entrySet()) {
            Element el = doc.createElement(e.getKey());
            el.setTextContent(e.getValue());
            pref.appendChild(el);
        }

        if (localFile.getParent() != null) {
            Files.createDirectories(localFile.getParent());
        }
        Transformer tf = TransformerFactory.newInstance().newTransformer();
        tf.setOutputProperty(OutputKeys.INDENT, "yes");
        tf.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
        tf.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "2");
        tf.transform(new DOMSource(doc), new StreamResult(localFile.toFile()));
    }

    private static void readPrefsXml(Path file, Map<String, String> target) throws Exception {
        String xml = Files.readString(file, StandardCharsets.UTF_8);
        Document doc;
        try {
            doc = parseXml(xml);
        } catch (SAXException ex) {
            doc = parseXml(sanitizeLeafElements(xml));
        }
        NodeList prefNodes = doc.getElementsByTagName("preference");
        Node container = prefNodes.getLength() > 0 ? prefNodes.item(0) : doc.getDocumentElement();
        if (container == null) {
            return;
        }
        NodeList children = container.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node n = children.item(i);
            if (n.getNodeType() == Node.ELEMENT_NODE) {
                target.put(n.getNodeName(), n.getTextContent());
            }
        }
    }

    private static Document parseXml(String xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        return factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
    }

    private static String sanitizeLeafElements(String xml) {
        Matcher m = LEAF_ELEMENT.matcher(xml);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String tag = m.group(2);
            String body = m.group(3);
            String escaped = BARE_AMP.matcher(body).replaceAll("&amp;")
                    .replace("<", "&lt;")
                    .replace(">", "&gt;");
            m.appendReplacement(sb, Matcher.quoteReplacement("<" + tag + ">" + escaped + "</" + tag + ">"));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static Path resolveSafe(Path root, String relPath) {
        Path normRoot = root.toAbsolutePath().normalize();
        Path resolved = normRoot.resolve(relPath).normalize();
        if (!resolved.startsWith(normRoot)) {
            throw new SecurityException("Path escapes config dir: " + relPath);
        }
        return resolved;
    }

    private static String encodePath(String relPath) {
        String[] segments = relPath.split("/", -1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < segments.length; i++) {
            if (i > 0) sb.append('/');
            sb.append(URLEncoder.encode(segments[i], StandardCharsets.UTF_8).replace("+", "%20"));
        }
        return sb.toString();
    }

    private static String sha256(Path file) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] digest = md.digest(Files.readAllBytes(file));
        StringBuilder hex = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            hex.append(String.format("%02x", b));
        }
        return hex.toString();
    }

    private static Properties loadProperties(Path file) {
        Properties props = new Properties();
        if (Files.isRegularFile(file)) {
            try (InputStream in = Files.newInputStream(file)) {
                props.load(in);
            } catch (IOException ignored) {
            }
        }
        return props;
    }

    private static void saveProperties(Path file, Properties props) throws IOException {
        if (file.getParent() != null) {
            Files.createDirectories(file.getParent());
        }
        try (var out = Files.newOutputStream(file)) {
            props.store(out, "cApStAn Customizer installed state");
        }
    }

    private static String readDefaultRepoUrl() {
        try {
            Path jarPath = Paths.get(CustomizerCli.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            if (Files.isRegularFile(jarPath)) {
                try (JarFile jar = new JarFile(jarPath.toFile())) {
                    Manifest mf = jar.getManifest();
                    if (mf != null) {
                        String val = mf.getMainAttributes().getValue("Default-Repo-Url");
                        if (val != null && !val.isBlank()) {
                            return val.trim();
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return FALLBACK_REPO_URL;
    }

    private static void printUsage(String defaultRepo) {
        System.out.println("cApStAn Customizer CLI");
        System.out.println();
        System.out.println("Usage: java -jar customizer-cli.jar [options]");
        System.out.println();
        System.out.println("Options:");
        System.out.println("  --config-dir <path>   Target OmegaT config directory");
        System.out.println("                        (default: " + resolveDefaultConfigDir() + ")");
        System.out.println("  --repo <url>          Customization repository URL (http(s)://, file://, or git)");
        System.out.println("                        (default: " + defaultRepo + ")");
        System.out.println("  --stream <name>       Customization stream to install (default: default)");
        System.out.println("  --reinstall           Re-download and re-apply all files, ignoring local hashes");
        System.out.println("  --dry-run             Show planned changes without modifying any files");
        System.out.println("  --list-streams        List available streams from the repository manifest");
        System.out.println("  --force               Skip running-OmegaT check");
        System.out.println("  -h, --help            Show this help message");
    }
}
