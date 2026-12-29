package be.capstan.customizer.core;

import be.capstan.customizer.bootstrap.CustomizerBootstrap;
import be.capstan.customizer.bootstrap.RepoSyncer;
import be.capstan.customizer.core.CustomizationManifest.FileEntry;
import be.capstan.customizer.core.CustomizationManifest.StreamSection;
import be.capstan.customizer.core.CustomizationManifest.SyncMode;
import be.capstan.customizer.core.PluginConflictScanner.PluginInfo;
import be.capstan.customizer.core.merge.AutotextMerger;
import be.capstan.customizer.core.merge.FileMerger;
import be.capstan.customizer.core.merge.FinderXmlMerger;
import be.capstan.customizer.core.merge.PrefsMerger;
import org.omegat.core.Core;
import org.omegat.gui.main.ProjectUICommands;
import org.omegat.util.Preferences;

import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Toolkit;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

public final class CustomizerCore {

    public static final String PREF_CORE_URL = "capstan_customizer_core_url";
    public static final String PREF_STREAM = "capstan_customizer_stream";
    public static final String PREF_UPDATE_MODE = "capstan_customizer_update_mode";

    public static final String DEFAULT_STREAM = "default";
    public static final String MODE_DISABLED = "DISABLED";
    public static final String MODE_NOTIFY = "NOTIFY";
    public static final String MODE_AUTO = "AUTO";

    private static volatile boolean sessionCancelled = false;

    private static final PrefsMerger PREFS_MERGER = new PrefsMerger();
    private static final Map<String, FileMerger> MERGERS = new HashMap<>();

    static {
        MERGERS.put("omegat.prefs", PREFS_MERGER);
        MERGERS.put("omegat.autotext", new AutotextMerger());
        MERGERS.put("finder.xml", new FinderXmlMerger());
    }

    private CustomizerCore() {
    }

    public static void run(Map<String, Object> context) {
        String action = String.valueOf(context.getOrDefault("action", "check"));
        Path rawConfigRoot = Paths.get(String.valueOf(context.get("configRoot")));
        Path configRoot = resolveRealPath(rawConfigRoot);
        Path installRoot = resolveRealPath(Paths.get(String.valueOf(context.get("installRoot"))));
        Path customizerDir = resolveRealPath(Paths.get(String.valueOf(context.get("customizerDir"))));
        Path pendingOpsFile = Paths.get(String.valueOf(context.get("pendingOpsFile")));
        boolean headless = Boolean.TRUE.equals(context.get("headless"));

        try {
            RepoSyncer.ensureDirectory(customizerDir);
        } catch (IOException ignored) {
        }

        switch (action) {
            case "settings":
                if (!headless) {
                    showSettingsDialog(customizerDir);
                }
                break;
            case "viewLog":
                if (!headless) {
                    showLogDialog(customizerDir.resolve("customizer.log"));
                }
                break;
            case "about":
                if (!headless) {
                    showAboutDialog(context, customizerDir);
                }
                break;
            case "reinstall":
                if (!headless && confirm(Messages.format("reinstall.confirm", getStream()))) {
                    executeUpdate(rawConfigRoot, configRoot, installRoot, customizerDir, pendingOpsFile, true, false, "reinstall");
                } else if (headless) {
                    executeUpdate(rawConfigRoot, configRoot, installRoot, customizerDir, pendingOpsFile, true, true, "console-reinstall");
                }
                break;
            case "startup":
                String mode = getUpdateMode();
                if (MODE_DISABLED.equals(mode) || sessionCancelled) {
                    return;
                }
                executeUpdate(rawConfigRoot, configRoot, installRoot, customizerDir, pendingOpsFile, false, headless, "startup");
                break;
            case "console":
                boolean reinstall = Boolean.parseBoolean(System.getProperty("capstan.reinstall"));
                executeUpdate(rawConfigRoot, configRoot, installRoot, customizerDir, pendingOpsFile, reinstall, true, "console");
                break;
            case "check":
            default:
                executeUpdate(rawConfigRoot, configRoot, installRoot, customizerDir, pendingOpsFile, false, headless, "manual");
                break;
        }
    }

    private static void executeUpdate(
            Path rawConfigRoot,
            Path configRoot,
            Path installRoot,
            Path customizerDir,
            Path pendingOpsFile,
            boolean forceReinstall,
            boolean headless,
            String trigger
    ) {
        Path logFile = customizerDir.resolve("customizer.log");
        Path cacheDir = customizerDir.resolve("repo_cache");
        Path installedStateFile = customizerDir.resolve("installed-state.properties");
        String repoUrl = getCoreRepoUrl();
        String streamName = getStream();
        String mode = getUpdateMode();

        StringBuilder log = new StringBuilder();
        log.append("=== ").append(LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME))
                .append(" | trigger=").append(trigger)
                .append(" | stream=").append(streamName)
                .append(" | url=").append(repoUrl)
                .append(" ===\n");

        try {
            Path manifestFile = syncManifestToCache(repoUrl, cacheDir);
            CustomizationManifest manifest = CustomizationManifest.parseFile(manifestFile);
            StreamSection stream = manifest.resolveStream(streamName);
            if (stream == null) {
                log.append("FAILED_UPDATE | stream not found: ").append(streamName).append("\n");
                appendLog(logFile, log.toString());
                if (!headless) {
                    showError(Messages.format("update.streamNotFound", streamName));
                }
                return;
            }

            Properties installed = loadProperties(installedStateFile);
            List<FileEntry> toInstall = new ArrayList<>();
            List<String> toRemove = new ArrayList<>();

            for (FileEntry entry : stream.installs.values()) {
                if (forceReinstall || needsInstall(entry, configRoot, installed)) {
                    toInstall.add(entry);
                }
            }
            for (String rem : stream.removals) {
                Path target = resolveSafe(configRoot, rem);
                if (Files.exists(target)) {
                    toRemove.add(rem);
                } else if (forceReinstall || !installed.containsKey("removed:" + rem)) {
                    log.append("SKIPPED_REMOVE (not found): ").append(rem).append("\n");
                }
            }

            if (toInstall.isEmpty() && toRemove.isEmpty()) {
                ensureScriptsDir(rawConfigRoot);
                log.append("UP_TO_DATE | version=").append(stream.version).append("\n");
                appendLog(logFile, log.toString());
                if (!headless && "manual".equals(trigger)) {
                    showInfo(Messages.format("update.upToDate", streamName, stream.version));
                }
                return;
            }

            if (!headless && ("manual".equals(trigger) || ("startup".equals(trigger) && MODE_NOTIFY.equals(mode)))) {
                StringBuilder summary = new StringBuilder();
                summary.append(Messages.format("update.availableHeader", streamName,
                        installed.getProperty("version", "-"), stream.version)).append("\n\n");
                for (FileEntry fe : toInstall) {
                    summary.append("+ ").append(fe.path).append("\n");
                }
                for (String r : toRemove) {
                    summary.append("- ").append(r).append("\n");
                }
                if (!confirmScrollable(summary.toString(), Messages.get("update.availableTitle"),
                        Messages.get("update.applyNow"), Messages.get("update.later"))) {
                    log.append("DEFERRED_BY_USER\n");
                    appendLog(logFile, log.toString());
                    return;
                }
            }

            if (hasOtherOmegaTInstances()) {
                log.append("ABORTED (another OmegaT instance is running)\n");
                appendLog(logFile, log.toString());
                if (!headless) {
                    showError(Messages.get("otherInstance.message"));
                }
                return;
            }

            boolean hasNonJarChanges = toInstall.stream().anyMatch(e -> !isPluginJar(e.path))
                    || toRemove.stream().anyMatch(p -> !isPluginJar(p));

            if (hasNonJarChanges && !headless && Core.getProject() != null && Core.getProject().isProjectLoaded()) {
                boolean closeNow = confirmCustom(Messages.get("projectOpen.message"),
                        Messages.get("projectOpen.title"),
                        Messages.get("projectOpen.closeAndUpdate"),
                        Messages.get("projectOpen.cancelSession"));
                if (!closeNow) {
                    sessionCancelled = true;
                    log.append("CANCELLED_FOR_SESSION (project open)\n");
                    appendLog(logFile, log.toString());
                    return;
                }
                runOnEdtAndWait(ProjectUICommands::projectClose);
                if (Core.getProject().isProjectLoaded()) {
                    showInfo(Messages.get("projectOpen.stillOpen"));
                    log.append("ABORTED (project remained open)\n");
                    appendLog(logFile, log.toString());
                    return;
                }
            }

            String httpBase = manifest.baseUrl.isEmpty() ? RepoSyncer.normalizeBaseUrl(repoUrl) : manifest.baseUrl;
            boolean isHttp = !RepoSyncer.isGitUrl(repoUrl) && !RepoSyncer.isFileUrl(repoUrl);
            Set<String> keepInHttpCache = new HashSet<>();
            keepInHttpCache.add("manifest.ini");
            for (FileEntry fe : stream.installs.values()) {
                keepInHttpCache.add(fe.remotePath);
            }

            Path stagingDir = customizerDir.resolve("plugins_staging");
            List<Path> stagedJars = new ArrayList<>();
            Set<Path> exactTargets = new HashSet<>();
            Set<Path> explicitRemovals = new HashSet<>();
            List<String> pendingOps = new ArrayList<>();
            boolean pluginCloseNeeded = false;
            boolean colorCloseNeeded = false;
            boolean hadIssues = false;

            for (FileEntry entry : toInstall) {
                Path target = resolveSafe(configRoot, entry.path);
                try {
                    Path cachedSource;
                    if (isHttp) {
                        cachedSource = RepoSyncer.downloadHttpFile(httpBase, entry.remotePath, cacheDir, entry.sha256);
                    } else {
                        cachedSource = resolveSafe(cacheDir, entry.remotePath);
                        if (!Files.isRegularFile(cachedSource)) {
                            throw new IOException("File not found in repository: " + entry.remotePath);
                        }
                    }

                    if (isPluginJar(entry.path)) {
                        RepoSyncer.ensureDirectory(stagingDir);
                        Path staged = stagingDir.resolve(target.getFileName());
                        Files.copy(cachedSource, staged, StandardCopyOption.REPLACE_EXISTING);
                        stagedJars.add(staged);
                        exactTargets.add(target.toAbsolutePath().normalize());
                        pendingOps.add("MOVE\t" + staged.toAbsolutePath() + "\t" + target.toAbsolutePath());
                        pluginCloseNeeded = true;
                        log.append("STAGED_ADD: ").append(entry.path).append("\n");
                    } else if (entry.mode == SyncMode.MERGE) {
                        FileMerger merger = MERGERS.get(entry.path);
                        if (merger == null) {
                            hadIssues = true;
                            log.append("FAILED_UPDATE (no merger): ").append(entry.path).append("\n");
                            continue;
                        }
                        merger.merge(cachedSource, target);
                        if (merger == PREFS_MERGER && PREFS_MERGER.hadColorChanges()) {
                            colorCloseNeeded = true;
                        }
                        log.append("MERGED: ").append(entry.path).append("\n");
                    } else {
                        RepoSyncer.ensureDirectory(target.getParent());
                        Files.copy(cachedSource, target, StandardCopyOption.REPLACE_EXISTING);
                        log.append("UPDATED: ").append(entry.path).append("\n");
                    }
                    installed.setProperty("hash:" + entry.path, entry.sha256);
                } catch (Exception ex) {
                    hadIssues = true;
                    log.append("FAILED_UPDATE: ").append(entry.path)
                            .append(" -> ").append(ex.getClass().getSimpleName())
                            .append(": ").append(ex.getMessage()).append("\n");
                }
            }

            if (isHttp) {
                try {
                    RepoSyncer.pruneCache(cacheDir, keepInHttpCache);
                } catch (IOException ignored) {
                }
            }

            for (String rem : toRemove) {
                Path target = resolveSafe(configRoot, rem);
                explicitRemovals.add(target.toAbsolutePath().normalize());
                if (isPluginJar(rem)) {
                    pendingOps.add("DELETE\t" + target.toAbsolutePath());
                    pluginCloseNeeded = true;
                    log.append("STAGED_REMOVE: ").append(rem).append("\n");
                } else {
                    try {
                        Files.deleteIfExists(target);
                        installed.setProperty("removed:" + rem, "true");
                        log.append("REMOVED: ").append(rem).append("\n");
                    } catch (IOException ex) {
                        hadIssues = true;
                        log.append("FAILED_REMOVE: ").append(rem)
                                .append(" -> ").append(ex.getClass().getSimpleName())
                                .append(": ").append(ex.getMessage()).append("\n");
                    }
                }
            }

            if (!stagedJars.isEmpty()) {
                List<PluginInfo> conflicts = PluginConflictScanner.findConflicts(
                        stagedJars,
                        configRoot.resolve("plugins"),
                        installRoot.resolve("plugins"),
                        explicitRemovals,
                        exactTargets
                );
                if (!conflicts.isEmpty()) {
                    List<String> readOnlyList = new ArrayList<>();
                    List<PluginInfo> removable = new ArrayList<>();
                    for (PluginInfo ci : conflicts) {
                        if (ci.readOnly) {
                            readOnlyList.add(ci.displayLabel());
                            log.append("CONFLICT_READONLY: ").append(ci.jarPath).append("\n");
                        } else {
                            removable.add(ci);
                        }
                    }
                    if (!removable.isEmpty()) {
                        boolean queueAll = !headless && promptConflicts(removable);
                        if (queueAll || (headless && Boolean.parseBoolean(System.getProperty("capstan.removeConflicts")))) {
                            for (PluginInfo ci : removable) {
                                pendingOps.add("DELETE\t" + ci.jarPath.toAbsolutePath());
                                log.append("STAGED_REMOVE (conflict): ").append(ci.jarPath).append("\n");
                            }
                        } else {
                            for (PluginInfo ci : removable) {
                                log.append("CONFLICT_IGNORED: ").append(ci.jarPath).append("\n");
                            }
                        }
                    }
                    if (!readOnlyList.isEmpty() && !headless) {
                        showInfo(Messages.get("update.readOnlyNotice") + "\n\n" + String.join("\n", readOnlyList));
                    }
                }
            }

            if (!pendingOps.isEmpty()) {
                Files.write(pendingOpsFile, pendingOps, StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }

            ensureScriptsDir(rawConfigRoot);

            installed.setProperty("stream", streamName);
            installed.setProperty("version", stream.version);
            saveProperties(installedStateFile, installed);
            appendLog(logFile, log.toString());

            if (!headless && hadIssues) {
                boolean viewLog = confirmCustom(Messages.format("update.finishedWithIssues", streamName, stream.version),
                        Messages.get("dialog.title"),
                        Messages.get("update.viewLog"),
                        Messages.get("update.close"));
                if (viewLog) {
                    showLogDialog(logFile);
                }
            }

            if (!headless && pluginCloseNeeded) {
                boolean closeNow = confirmCustom(Messages.format("update.closeRequired", streamName, stream.version),
                        Messages.get("dialog.title"),
                        Messages.get("update.closeNow"),
                        Messages.get("update.postpone"));
                if (closeNow) {
                    CustomizerBootstrap.spawnCleanupIfPending();
                    System.exit(0);
                }
            } else if (!headless && colorCloseNeeded) {
                boolean closeNow = confirmCustom(Messages.format("update.colorsRestart", streamName, stream.version),
                        Messages.get("dialog.title"),
                        Messages.get("update.closeNow"),
                        Messages.get("update.postpone"));
                if (closeNow) {
                    System.exit(0);
                }
            } else if (!headless && !hadIssues && "manual".equals(trigger)) {
                showInfo(Messages.format("update.finished", streamName, stream.version));
            }
        } catch (Exception ex) {
            log.append("ERROR: ").append(ex.getClass().getSimpleName())
                    .append(": ").append(ex.getMessage()).append("\n");
            appendLog(logFile, log.toString());
            if (!headless) {
                showError(Messages.format("update.error", repoUrl,
                        ex.getClass().getSimpleName() + ": " + ex.getMessage()));
            }
        }
    }

    private static Path syncManifestToCache(String repoUrl, Path cacheDir) throws Exception {
        if (RepoSyncer.isGitUrl(repoUrl)) {
            RepoSyncer.syncGitRepo(repoUrl, cacheDir);
            Path mf = cacheDir.resolve("manifest.ini");
            if (!Files.isRegularFile(mf)) {
                throw new IOException("manifest.ini not found in Git repository: " + repoUrl);
            }
            return mf;
        }
        if (RepoSyncer.isFileUrl(repoUrl)) {
            RepoSyncer.syncFileRepo(repoUrl, cacheDir);
            Path mf = cacheDir.resolve("manifest.ini");
            if (!Files.isRegularFile(mf)) {
                throw new IOException("manifest.ini not found in local repository: " + repoUrl);
            }
            return mf;
        }
        return RepoSyncer.downloadHttpFile(repoUrl, "manifest.ini", cacheDir, null);
    }

    private static boolean hasOtherOmegaTInstances() {
        long myPid = ProcessHandle.current().pid();
        return ProcessHandle.allProcesses()
                .filter(ph -> ph.pid() != myPid)
                .anyMatch(ph -> {
                    String cmd = ph.info().command().orElse("").toLowerCase(Locale.ROOT);
                    String cmdLine = ph.info().commandLine().orElse("").toLowerCase(Locale.ROOT);
                    if (cmdLine.contains("cleanuphelper")) {
                        return false;
                    }
                    return cmd.contains("omegat") || cmdLine.contains("omegat.jar") || cmdLine.contains("org.omegat.main");
                });
    }

    private static void ensureScriptsDir(Path rawConfigRoot) {
        String desired = rawConfigRoot.resolve("scripts").toString();
        String current = Preferences.getPreference("scripts_dir");
        if (!desired.equals(current)) {
            Preferences.setPreference("scripts_dir", desired);
            Preferences.save();
        }
    }

    private static Path resolveRealPath(Path path) {
        try {
            if (Files.exists(path)) {
                return path.toRealPath();
            }
        } catch (IOException ignored) {
        }
        return path.toAbsolutePath().normalize();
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
                String diskHash = RepoSyncer.sha256(localFile);
                return !entry.sha256.equalsIgnoreCase(diskHash);
            } catch (Exception ex) {
                return true;
            }
        }
        return false;
    }

    private static boolean isPluginJar(String relPath) {
        return relPath.startsWith("plugins/") && relPath.endsWith(".jar");
    }

    private static Path resolveSafe(Path root, String relPath) {
        Path normRoot = root.toAbsolutePath().normalize();
        Path resolved = normRoot.resolve(relPath).normalize();
        if (!resolved.startsWith(normRoot)) {
            throw new SecurityException("Path escapes directory: " + relPath);
        }
        return resolved;
    }

    private static String getCoreRepoUrl() {
        String corePref = Preferences.getPreference(PREF_CORE_URL);
        if (corePref != null && !corePref.isBlank()) {
            return corePref.trim();
        }
        return CustomizerBootstrap.getBootstrapUrl();
    }

    private static String getStream() {
        String sys = System.getProperty("capstan.stream");
        if (sys != null && !sys.isBlank()) {
            return sys.trim();
        }
        String p = Preferences.getPreference(PREF_STREAM);
        return (p == null || p.isBlank()) ? DEFAULT_STREAM : p.trim();
    }

    private static String getUpdateMode() {
        String p = Preferences.getPreference(PREF_UPDATE_MODE);
        return (p == null || p.isBlank()) ? MODE_AUTO : p.trim();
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

    private static void saveProperties(Path file, Properties props) {
        try {
            props.store(Files.newOutputStream(file), "cApStAn Customizer installed state");
        } catch (IOException ignored) {
        }
    }

    private static void appendLog(Path logFile, String entry) {
        try {
            Files.writeString(logFile, entry + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ignored) {
        }
    }

    private static void showSettingsDialog(Path customizerDir) {
        runOnEdtAndWait(() -> {
            JDialog dialog = new JDialog(Core.getMainWindow().getApplicationFrame(), Messages.get("settings.title"), true);
            dialog.setLayout(new BorderLayout(8, 8));

            JPanel form = new JPanel(new GridBagLayout());
            GridBagConstraints c = new GridBagConstraints();
            c.insets = new Insets(6, 8, 6, 8);
            c.fill = GridBagConstraints.HORIZONTAL;

            JTextField urlField = new JTextField(getCoreRepoUrl(), 36);

            String currentStream = getStream();
            JComboBox<String> streamBox = new JComboBox<>(new String[]{currentStream});
            streamBox.setEditable(true);
            streamBox.setSelectedItem(currentStream);

            JButton discoverBtn = new JButton(Messages.get("settings.discover"));
            discoverBtn.addActionListener(e -> {
                String url = urlField.getText().trim();
                if (url.isEmpty()) {
                    return;
                }
                discoverBtn.setEnabled(false);
                discoverBtn.setText(Messages.get("settings.discovering"));
                CompletableFuture.runAsync(() -> {
                    try {
                        Path cacheDir = customizerDir.resolve("repo_cache");
                        Path mf = syncManifestToCache(url, cacheDir);
                        CustomizationManifest parsed = CustomizationManifest.parseFile(mf);
                        List<String> names = new ArrayList<>(parsed.streams.keySet());
                        SwingUtilities.invokeLater(() -> {
                            discoverBtn.setText(Messages.get("settings.discover"));
                            discoverBtn.setEnabled(true);
                            if (names.isEmpty()) {
                                JOptionPane.showMessageDialog(dialog, Messages.get("settings.discoverEmpty"),
                                        Messages.get("dialog.title"), JOptionPane.WARNING_MESSAGE);
                                return;
                            }
                            Object prev = streamBox.getEditor().getItem();
                            streamBox.removeAllItems();
                            for (String n : names) {
                                streamBox.addItem(n);
                            }
                            if (prev != null && !prev.toString().isBlank()) {
                                streamBox.setSelectedItem(prev.toString().trim());
                            } else {
                                streamBox.setSelectedIndex(0);
                            }
                            streamBox.showPopup();
                        });
                    } catch (Exception ex) {
                        SwingUtilities.invokeLater(() -> {
                            discoverBtn.setText(Messages.get("settings.discover"));
                            discoverBtn.setEnabled(true);
                            JOptionPane.showMessageDialog(dialog,
                                    Messages.format("settings.discoverError", url,
                                            ex.getClass().getSimpleName() + ": " + ex.getMessage()),
                                    Messages.get("dialog.title"),
                                    JOptionPane.ERROR_MESSAGE);
                        });
                    }
                });
            });

            JPanel streamPanel = new JPanel(new BorderLayout(6, 0));
            streamPanel.add(streamBox, BorderLayout.CENTER);
            streamPanel.add(discoverBtn, BorderLayout.EAST);

            String[] modeLabels = {
                    Messages.get("settings.mode.disabled"),
                    Messages.get("settings.mode.notify"),
                    Messages.get("settings.mode.auto")
            };
            String[] modeKeys = {MODE_DISABLED, MODE_NOTIFY, MODE_AUTO};
            JComboBox<String> modeBox = new JComboBox<>(modeLabels);
            String curMode = getUpdateMode();
            for (int i = 0; i < modeKeys.length; i++) {
                if (modeKeys[i].equals(curMode)) {
                    modeBox.setSelectedIndex(i);
                }
            }

            c.gridx = 0; c.gridy = 0; form.add(new JLabel(Messages.get("settings.manifestUrl")), c);
            c.gridx = 1; form.add(urlField, c);
            c.gridx = 0; c.gridy = 1; form.add(new JLabel(Messages.get("settings.stream")), c);
            c.gridx = 1; form.add(streamPanel, c);
            c.gridx = 0; c.gridy = 2; form.add(new JLabel(Messages.get("settings.updateMode")), c);
            c.gridx = 1; form.add(modeBox, c);

            JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
            JButton defaultsBtn = new JButton(Messages.get("settings.restoreDefaults"));
            defaultsBtn.addActionListener(e -> {
                if (JOptionPane.showConfirmDialog(dialog, Messages.get("settings.confirmRestore"),
                        Messages.get("dialog.title"), JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION) {
                    urlField.setText(CustomizerBootstrap.getDefaultRepoUrl());
                    streamBox.setSelectedItem(DEFAULT_STREAM);
                    modeBox.setSelectedIndex(2);
                }
            });
            JButton saveBtn = new JButton(Messages.get("settings.save"));
            saveBtn.addActionListener(e -> {
                String enteredUrl = urlField.getText().trim();
                String bootstrapUrl = CustomizerBootstrap.getBootstrapUrl();
                if (enteredUrl.equals(bootstrapUrl)) {
                    Preferences.setPreference(PREF_CORE_URL, "");
                } else {
                    Preferences.setPreference(PREF_CORE_URL, enteredUrl);
                }
                Object selStream = streamBox.getEditor().getItem();
                String chosenStream = selStream == null ? DEFAULT_STREAM : selStream.toString().trim();
                Preferences.setPreference(PREF_STREAM, chosenStream.isEmpty() ? DEFAULT_STREAM : chosenStream);
                Preferences.setPreference(PREF_UPDATE_MODE, modeKeys[modeBox.getSelectedIndex()]);
                Preferences.save();
                dialog.dispose();
            });
            JButton cancelBtn = new JButton(Messages.get("settings.cancel"));
            cancelBtn.addActionListener(e -> dialog.dispose());

            buttons.add(defaultsBtn);
            buttons.add(saveBtn);
            buttons.add(cancelBtn);

            dialog.add(form, BorderLayout.CENTER);
            dialog.add(buttons, BorderLayout.SOUTH);
            dialog.pack();
            dialog.setLocationRelativeTo(Core.getMainWindow().getApplicationFrame());
            dialog.setVisible(true);
        });
    }

    private static void showLogDialog(Path logFile) {
        runOnEdtAndWait(() -> {
            String text;
            try {
                text = Files.isRegularFile(logFile)
                        ? Files.readString(logFile, StandardCharsets.UTF_8)
                        : Messages.get("log.empty");
            } catch (IOException ex) {
                text = ex.getMessage();
            }
            JTextArea area = new JTextArea(text, 22, 80);
            area.setEditable(false);
            JOptionPane.showMessageDialog(
                    Core.getMainWindow().getApplicationFrame(),
                    new JScrollPane(area),
                    Messages.get("log.title"),
                    JOptionPane.PLAIN_MESSAGE
            );
        });
    }

    private static void showAboutDialog(Map<String, Object> context, Path customizerDir) {
        Properties installed = loadProperties(customizerDir.resolve("installed-state.properties"));
        String avail = "-";
        Path remoteFile = customizerDir.resolve("repo_cache").resolve("manifest.ini");
        if (Files.isRegularFile(remoteFile)) {
            try {
                StreamSection s = CustomizationManifest.parseFile(remoteFile).resolveStream(getStream());
                if (s != null) {
                    avail = s.version;
                }
            } catch (IOException ignored) {
            }
        }
        String msg = Messages.format("about.body",
                getStream(),
                installed.getProperty("version", "-"),
                avail,
                context.getOrDefault("bootstrapVersion", "-"),
                context.getOrDefault("coreVersion", "-"),
                context.getOrDefault("coreJarPath", "-"));
        showInfo(msg);
    }

    private static boolean promptConflicts(List<PluginInfo> conflicts) {
        StringBuilder sb = new StringBuilder(Messages.get("update.conflictHeader")).append("\n\n");
        for (PluginInfo ci : conflicts) {
            sb.append("- ").append(ci.displayLabel()).append("\n");
        }
        return confirmScrollable(sb.toString(), Messages.get("update.conflictTitle"),
                Messages.get("update.conflictRemove"), Messages.get("update.conflictKeep"));
    }

    private static void showInfo(String msg) {
        runOnEdtAndWait(() -> JOptionPane.showMessageDialog(
                Core.getMainWindow().getApplicationFrame(),
                msg,
                Messages.get("dialog.title"),
                JOptionPane.INFORMATION_MESSAGE
        ));
    }

    private static void showError(String msg) {
        runOnEdtAndWait(() -> JOptionPane.showMessageDialog(
                Core.getMainWindow().getApplicationFrame(),
                msg,
                Messages.get("dialog.title"),
                JOptionPane.ERROR_MESSAGE
        ));
    }

    private static boolean confirm(String msg) {
        int[] res = new int[1];
        runOnEdtAndWait(() -> res[0] = JOptionPane.showConfirmDialog(
                Core.getMainWindow().getApplicationFrame(),
                msg,
                Messages.get("dialog.title"),
                JOptionPane.YES_NO_OPTION
        ));
        return res[0] == JOptionPane.YES_OPTION;
    }

    private static boolean confirmCustom(String msg, String title, String yesLabel, String noLabel) {
        int[] res = new int[1];
        Object[] options = {yesLabel, noLabel};
        runOnEdtAndWait(() -> res[0] = JOptionPane.showOptionDialog(
                Core.getMainWindow().getApplicationFrame(),
                msg,
                title,
                JOptionPane.YES_NO_OPTION,
                JOptionPane.QUESTION_MESSAGE,
                null,
                options,
                options[0]
        ));
        return res[0] == 0;
    }

    private static boolean confirmScrollable(String msg, String title, String yesLabel, String noLabel) {
        int[] res = new int[1];
        Object[] options = {yesLabel, noLabel};
        runOnEdtAndWait(() -> {
            JTextArea area = new JTextArea(msg);
            area.setEditable(false);
            area.setLineWrap(false);
            JScrollPane scroll = new JScrollPane(area);
            Dimension screen = Toolkit.getDefaultToolkit().getScreenSize();
            int maxW = Math.min(680, (int) (screen.width * 0.65));
            int maxH = Math.min(420, (int) (screen.height * 0.5));
            scroll.setPreferredSize(new Dimension(maxW, maxH));
            res[0] = JOptionPane.showOptionDialog(
                    Core.getMainWindow().getApplicationFrame(),
                    scroll,
                    title,
                    JOptionPane.YES_NO_OPTION,
                    JOptionPane.QUESTION_MESSAGE,
                    null,
                    options,
                    options[0]
            );
        });
        return res[0] == 0;
    }

    private static void runOnEdtAndWait(Runnable task) {
        if (SwingUtilities.isEventDispatchThread()) {
            task.run();
            return;
        }
        try {
            SwingUtilities.invokeAndWait(task);
        } catch (Exception ignored) {
        }
    }
}
