package be.capstan.customizer.bootstrap;

import org.omegat.core.Core;
import org.omegat.core.CoreEvents;
import org.omegat.core.events.IApplicationEventListener;
import org.omegat.util.Preferences;
import org.omegat.util.StaticUtils;

import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.event.MenuEvent;
import javax.swing.event.MenuListener;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GraphicsEnvironment;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.io.IOException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class CustomizerBootstrap {

    private static final Logger LOG = Logger.getLogger(CustomizerBootstrap.class.getName());

    public static final String SUBDIR_NAME = "capstan_customizer";
    public static final String CORE_JAR_NAME = "customizer-core.jar";
    public static final String CORE_JAR_NEW_NAME = "customizer-core.jar.new";
    public static final String PENDING_OPS_NAME = "pending_plugin_ops.txt";
    public static final String PREF_BOOTSTRAP_URL = "capstan_customizer_bootstrap_url";
    private static final String FALLBACK_REPO_URL = "https://cat.capstan.be/OmegaT/v572/";
    public static final String DEFAULT_REPO_URL = readDefaultRepoUrl();

    private static final String CORE_MAIN_CLASS = "be.capstan.customizer.core.CustomizerCore";
    private static final String[] CORE_JAR_CANDIDATES = {
            CORE_JAR_NAME,
            SUBDIR_NAME + "/" + CORE_JAR_NAME
    };

    private static JMenu customizerMenu;
    private static volatile boolean cleanupSpawned = false;

    private CustomizerBootstrap() {
    }

    public static void loadPlugins() {
        CoreEvents.registerApplicationEventListener(new IApplicationEventListener() {
            @Override
            public void onApplicationStartup() {
                if (isHeadlessOrConsole()) {
                    return;
                }
                SwingUtilities.invokeLater(CustomizerBootstrap::installMenu);
                CompletableFuture.runAsync(CustomizerBootstrap::startupCheck);
            }

            @Override
            public void onApplicationShutdown() {
                spawnCleanupIfPending();
            }
        });

        Runtime.getRuntime().addShutdownHook(new Thread(CustomizerBootstrap::spawnCleanupIfPending, "capstan-cleanup-hook"));
    }

    public static void unloadPlugins() {
    }

    public static void spawnCleanupIfPending() {
        if (cleanupSpawned) {
            return;
        }
        Path opsFile = getConfigCoreDir().resolve(PENDING_OPS_NAME);
        if (!Files.isRegularFile(opsFile)) {
            return;
        }
        try {
            if (Files.size(opsFile) == 0L) {
                return;
            }
        } catch (IOException ex) {
            return;
        }

        cleanupSpawned = true;
        try {
            String javaHome = System.getProperty("java.home");
            boolean isWin = System.getProperty("os.name", "").toLowerCase().contains("win");
            Path javaBin = Paths.get(javaHome, "bin", isWin ? "javaw.exe" : "java");
            Path bootstrapJar = Paths.get(
                    CustomizerBootstrap.class.getProtectionDomain().getCodeSource().getLocation().toURI()
            );

            List<String> cmd = new ArrayList<>();
            cmd.add(javaBin.toAbsolutePath().toString());
            cmd.add("-cp");
            cmd.add(bootstrapJar.toAbsolutePath().toString());
            cmd.add(CleanupHelper.class.getName());
            cmd.add(Long.toString(ProcessHandle.current().pid()));
            cmd.add(opsFile.toAbsolutePath().toString());
            System.out.println("[cApStAn Customizer] Spawning CleanupHelper for pending plugin operations: " + opsFile);
            new ProcessBuilder(cmd).inheritIO().start();
        } catch (Exception ex) {
            LOG.log(Level.WARNING, "Failed to spawn CleanupHelper: " + ex.getMessage(), ex);
        }
    }

    private static boolean isHeadlessOrConsole() {
        if (GraphicsEnvironment.isHeadless()) {
            return true;
        }
        return Core.getMainWindow() == null || Core.getMainWindow().getMainMenu() == null;
    }

    private static void installMenu() {
        JMenu toolsMenu = Core.getMainWindow().getMainMenu().getToolsMenu();
        if (toolsMenu == null) {
            return;
        }
        customizerMenu = new JMenu(Messages.get("menu.title"));
        customizerMenu.addMenuListener(new MenuListener() {
            @Override
            public void menuSelected(MenuEvent e) {
                rebuildMenu();
            }

            @Override
            public void menuDeselected(MenuEvent e) {
            }

            @Override
            public void menuCanceled(MenuEvent e) {
            }
        });
        rebuildMenu();
        toolsMenu.addSeparator();
        toolsMenu.add(customizerMenu);
    }

    private static void rebuildMenu() {
        if (customizerMenu == null) {
            return;
        }
        customizerMenu.removeAll();
        Path coreJar = resolveBestCoreJar();
        if (coreJar == null) {
            JMenuItem getCoreItem = new JMenuItem(Messages.get("menu.downloadCore"));
            getCoreItem.addActionListener(e -> downloadAndInvokeAsync(true));
            customizerMenu.add(getCoreItem);

            JMenuItem settingsItem = new JMenuItem(Messages.get("menu.settings"));
            settingsItem.addActionListener(e -> showBootstrapSettingsDialog());
            customizerMenu.add(settingsItem);
        } else {
            JMenuItem checkItem = new JMenuItem(Messages.get("menu.checkUpdates"));
            checkItem.addActionListener(e -> invokeCoreAsync(coreJar, "check", true));
            customizerMenu.add(checkItem);

            JMenuItem reinstallItem = new JMenuItem(Messages.get("menu.reinstall"));
            reinstallItem.addActionListener(e -> invokeCoreAsync(coreJar, "reinstall", true));
            customizerMenu.add(reinstallItem);

            customizerMenu.addSeparator();

            JMenuItem settingsItem = new JMenuItem(Messages.get("menu.settings"));
            settingsItem.addActionListener(e -> invokeCoreAsync(coreJar, "settings", true));
            customizerMenu.add(settingsItem);

            JMenuItem logItem = new JMenuItem(Messages.get("menu.viewLog"));
            logItem.addActionListener(e -> invokeCoreAsync(coreJar, "viewLog", true));
            customizerMenu.add(logItem);

            JMenuItem aboutItem = new JMenuItem(Messages.get("menu.about"));
            aboutItem.addActionListener(e -> invokeCoreAsync(coreJar, "about", true));
            customizerMenu.add(aboutItem);
        }
        customizerMenu.revalidate();
        customizerMenu.repaint();
    }

    private static void showBootstrapSettingsDialog() {
        JDialog dialog = new JDialog(Core.getMainWindow().getApplicationFrame(), Messages.get("settings.title"), true);
        dialog.setLayout(new BorderLayout(8, 8));

        JPanel form = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(8, 8, 8, 8);
        c.fill = GridBagConstraints.HORIZONTAL;

        JTextField urlField = new JTextField(getBootstrapUrl(), 36);
        c.gridx = 0; c.gridy = 0; form.add(new JLabel(Messages.get("settings.repoUrl")), c);
        c.gridx = 1; form.add(urlField, c);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        JButton defaultBtn = new JButton(Messages.get("settings.restoreDefaults"));
        defaultBtn.addActionListener(e -> urlField.setText(DEFAULT_REPO_URL));

        JButton saveBtn = new JButton(Messages.get("settings.save"));
        saveBtn.addActionListener(e -> {
            Preferences.setPreference(PREF_BOOTSTRAP_URL, urlField.getText().trim());
            Preferences.save();
            dialog.dispose();
        });

        JButton cancelBtn = new JButton(Messages.get("settings.cancel"));
        cancelBtn.addActionListener(e -> dialog.dispose());

        buttons.add(defaultBtn);
        buttons.add(saveBtn);
        buttons.add(cancelBtn);

        dialog.add(form, BorderLayout.CENTER);
        dialog.add(buttons, BorderLayout.SOUTH);
        dialog.pack();
        dialog.setLocationRelativeTo(Core.getMainWindow().getApplicationFrame());
        dialog.setVisible(true);
    }

    private static void startupCheck() {
        ensureDefaultBootstrapUrl();
        applyPendingCoreSwap();
        Path coreJar = resolveBestCoreJar();
        if (coreJar == null) {
            String url = getBootstrapUrl();
            try {
                coreJar = downloadCoreJar(url);
                if (!isHeadlessOrConsole()) {
                    SwingUtilities.invokeLater(CustomizerBootstrap::rebuildMenu);
                }
            } catch (Exception ex) {
                LOG.log(Level.WARNING, "Unable to download customizer-core.jar from " + url + ": " + ex.getMessage());
                if (!isHeadlessOrConsole()) {
                    SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(
                            Core.getMainWindow().getApplicationFrame(),
                            Messages.format("dialog.downloadError", url, ex.getClass().getSimpleName() + ": " + ex.getMessage()),
                            Messages.get("dialog.title"),
                            JOptionPane.ERROR_MESSAGE
                    ));
                }
                return;
            }
        }
        try {
            String action = Boolean.parseBoolean(System.getProperty("capstan.update")) ? "console" : "startup";
            invokeCore(coreJar, action);
        } catch (Exception ex) {
            LOG.log(Level.WARNING, "Failed to run customizer-core.jar on startup: " + ex.getMessage(), ex);
            if (!isHeadlessOrConsole()) {
                SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(
                        Core.getMainWindow().getApplicationFrame(),
                        Messages.format("dialog.loadError", ex.getClass().getSimpleName() + ": " + ex.getMessage()),
                        Messages.get("dialog.title"),
                        JOptionPane.ERROR_MESSAGE
                ));
            }
        }
    }

    private static void downloadAndInvokeAsync(boolean showErrors) {
        CompletableFuture.runAsync(() -> {
            String url = getBootstrapUrl();
            try {
                Path coreJar = downloadCoreJar(url);
                if (!isHeadlessOrConsole()) {
                    SwingUtilities.invokeLater(CustomizerBootstrap::rebuildMenu);
                }
                invokeCore(coreJar, "check");
            } catch (Exception ex) {
                LOG.log(Level.WARNING, "Download failed from " + url, ex);
                if (showErrors && !isHeadlessOrConsole()) {
                    SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(
                            Core.getMainWindow().getApplicationFrame(),
                            Messages.format("dialog.downloadError", url, ex.getClass().getSimpleName() + ": " + ex.getMessage()),
                            Messages.get("dialog.title"),
                            JOptionPane.ERROR_MESSAGE
                    ));
                }
            }
        });
    }

    private static void invokeCoreAsync(Path coreJar, String action, boolean showErrors) {
        CompletableFuture.runAsync(() -> {
            try {
                applyPendingCoreSwap();
                Path best = resolveBestCoreJar();
                invokeCore(best != null ? best : coreJar, action);
            } catch (Exception ex) {
                LOG.log(Level.WARNING, "Failed to invoke customizer-core.jar", ex);
                if (showErrors && !isHeadlessOrConsole()) {
                    SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(
                            Core.getMainWindow().getApplicationFrame(),
                            Messages.format("dialog.loadError", ex.getClass().getSimpleName() + ": " + ex.getMessage()),
                            Messages.get("dialog.title"),
                            JOptionPane.ERROR_MESSAGE
                    ));
                }
            }
        });
    }

    private static void invokeCore(Path coreJar, String action) throws Exception {
        Map<String, Object> context = new HashMap<>();
        context.put("action", action);
        context.put("coreJarPath", coreJar.toAbsolutePath().toString());
        context.put("coreVersion", readJarVersion(coreJar));
        context.put("bootstrapVersion", getBootstrapVersion());
        context.put("configRoot", StaticUtils.getConfigDir());
        context.put("installRoot", StaticUtils.installDir());
        context.put("customizerDir", getConfigCoreDir().toAbsolutePath().toString());
        context.put("pendingOpsFile", getConfigCoreDir().resolve(PENDING_OPS_NAME).toAbsolutePath().toString());
        context.put("headless", isHeadlessOrConsole());

        URL[] urls = new URL[]{coreJar.toUri().toURL()};
        try (URLClassLoader loader = new URLClassLoader(urls, CustomizerBootstrap.class.getClassLoader())) {
            Class<?> coreClass = Class.forName(CORE_MAIN_CLASS, true, loader);
            Method runMethod = coreClass.getMethod("run", Map.class);
            runMethod.invoke(null, context);
        } finally {
            applyPendingCoreSwap();
        }
    }

    private static void ensureDefaultBootstrapUrl() {
        String pref = Preferences.getPreference(PREF_BOOTSTRAP_URL);
        if (pref == null || pref.isBlank()) {
            Preferences.setPreference(PREF_BOOTSTRAP_URL, DEFAULT_REPO_URL);
            Preferences.save();
        }
    }

    private static String readDefaultRepoUrl() {
        try {
            Path bootstrapJar = Paths.get(
                    CustomizerBootstrap.class.getProtectionDomain().getCodeSource().getLocation().toURI()
            );
            if (Files.isRegularFile(bootstrapJar)) {
                try (JarFile jar = new JarFile(bootstrapJar.toFile())) {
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

    public static String getDefaultRepoUrl() {
        return DEFAULT_REPO_URL;
    }

    public static String getBootstrapUrl() {
        String sysProp = System.getProperty("capstan.core.url");
        if (sysProp != null && !sysProp.isBlank()) {
            return sysProp.trim();
        }
        String pref = Preferences.getPreference(PREF_BOOTSTRAP_URL);
        if (pref != null && !pref.isBlank()) {
            return pref.trim();
        }
        return DEFAULT_REPO_URL;
    }

    private static String getBootstrapVersion() {
        Package pkg = CustomizerBootstrap.class.getPackage();
        String ver = pkg != null ? pkg.getImplementationVersion() : null;
        return ver != null ? ver : "0.2.0";
    }

    private static Path getConfigCoreDir() {
        return Paths.get(StaticUtils.getConfigDir(), SUBDIR_NAME);
    }

    private static Path getInstallCoreDir() {
        return Paths.get(StaticUtils.installDir(), SUBDIR_NAME);
    }

    private static void applyPendingCoreSwap() {
        Path configDir = getConfigCoreDir();
        Path pending = configDir.resolve(CORE_JAR_NEW_NAME);
        Path target = configDir.resolve(CORE_JAR_NAME);
        if (Files.isRegularFile(pending)) {
            try {
                Files.move(pending, target, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException ex) {
                LOG.log(Level.WARNING, "Could not swap pending customizer-core.jar.new: " + ex.getMessage());
            }
        }
    }

    private static Path resolveBestCoreJar() {
        Path installJar = getInstallCoreDir().resolve(CORE_JAR_NAME);
        Path configJar = getConfigCoreDir().resolve(CORE_JAR_NAME);

        boolean hasInstall = Files.isRegularFile(installJar);
        boolean hasConfig = Files.isRegularFile(configJar);

        if (!hasInstall && !hasConfig) {
            return null;
        }
        if (hasInstall && !hasConfig) {
            return installJar;
        }
        if (!hasInstall) {
            return configJar;
        }

        String installVer = readJarVersion(installJar);
        String configVer = readJarVersion(configJar);
        return compareVersions(configVer, installVer) >= 0 ? configJar : installJar;
    }

    private static Path downloadCoreJar(String repoUrl) throws Exception {
        Path configDir = getConfigCoreDir();
        RepoSyncer.ensureDirectory(configDir);
        Path tmpFile = configDir.resolve(CORE_JAR_NAME + ".tmp");
        Path targetFile = configDir.resolve(CORE_JAR_NAME);

        try {
            if (RepoSyncer.isGitUrl(repoUrl)) {
                Path localRepo = RepoSyncer.syncGitRepo(repoUrl, configDir.resolve("repo_cache"));
                Path found = findCoreJarInDir(localRepo);
                if (found == null) {
                    throw new IOException("customizer-core.jar not found in Git repository: " + repoUrl);
                }
                Files.copy(found, tmpFile, StandardCopyOption.REPLACE_EXISTING);
            } else if (RepoSyncer.isFileUrl(repoUrl)) {
                Path localCache = RepoSyncer.syncFileRepo(repoUrl, configDir.resolve("repo_cache"));
                Path found = findCoreJarInDir(localCache);
                if (found == null) {
                    throw new IOException("customizer-core.jar not found in local repository: " + repoUrl);
                }
                Files.copy(found, tmpFile, StandardCopyOption.REPLACE_EXISTING);
            } else {
                String base = RepoSyncer.normalizeBaseUrl(repoUrl);
                Exception lastEx = null;
                boolean downloaded = false;
                for (String rel : CORE_JAR_CANDIDATES) {
                    try {
                        RepoSyncer.downloadHttpRaw(base + rel, tmpFile);
                        downloaded = true;
                        break;
                    } catch (Exception ex) {
                        lastEx = ex;
                    }
                }
                if (!downloaded) {
                    throw lastEx != null ? lastEx : new IOException("Could not download customizer-core.jar from " + base);
                }
            }

            validateCoreJar(tmpFile);
            Files.move(tmpFile, targetFile, StandardCopyOption.REPLACE_EXISTING);
            return targetFile;
        } catch (Exception ex) {
            Files.deleteIfExists(tmpFile);
            throw ex;
        }
    }

    private static Path findCoreJarInDir(Path dir) {
        for (String rel : CORE_JAR_CANDIDATES) {
            Path candidate = dir.resolve(rel);
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    private static void validateCoreJar(Path jarPath) throws IOException {
        try (JarFile jar = new JarFile(jarPath.toFile())) {
            String entryName = CORE_MAIN_CLASS.replace('.', '/') + ".class";
            if (jar.getEntry(entryName) == null) {
                throw new IOException("Downloaded JAR does not contain " + CORE_MAIN_CLASS);
            }
        }
    }

    private static String readJarVersion(Path jarPath) {
        try (JarFile jar = new JarFile(jarPath.toFile())) {
            Manifest manifest = jar.getManifest();
            if (manifest != null) {
                String version = manifest.getMainAttributes().getValue("Implementation-Version");
                if (version != null && !version.isBlank()) {
                    return version.trim();
                }
            }
        } catch (IOException ex) {
            LOG.log(Level.WARNING, "Unable to read manifest from " + jarPath + ": " + ex.getMessage());
        }
        return "0.0.0";
    }

    private static int compareVersions(String v1, String v2) {
        String[] p1 = v1.split("[^0-9]+");
        String[] p2 = v2.split("[^0-9]+");
        int max = Math.max(p1.length, p2.length);
        for (int i = 0; i < max; i++) {
            int n1 = (i < p1.length && !p1[i].isEmpty()) ? Integer.parseInt(p1[i]) : 0;
            int n2 = (i < p2.length && !p2[i].isEmpty()) ? Integer.parseInt(p2[i]) : 0;
            if (n1 != n2) {
                return Integer.compare(n1, n2);
            }
        }
        return 0;
    }
}
