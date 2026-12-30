package be.capstan.customizer.core;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

public final class PluginConflictScanner {

    private static final String BOOTSTRAP_PLUGIN_CLASS =
            "be.capstan.customizer.bootstrap.CustomizerBootstrap";

    public static final class PluginInfo {
        public final Path jarPath;
        public final String pluginClass;
        public final String pluginName;
        public final String pluginVersion;
        public final boolean readOnly;

        public PluginInfo(Path jarPath, String pluginClass, String pluginName, String pluginVersion, boolean readOnly) {
            this.jarPath = jarPath;
            this.pluginClass = pluginClass;
            this.pluginName = pluginName;
            this.pluginVersion = pluginVersion;
            this.readOnly = readOnly;
        }

        public boolean conflictsWith(PluginInfo other) {
            if (!pluginClass.isEmpty() && pluginClass.equals(other.pluginClass)) {
                return true;
            }
            return !pluginName.isEmpty() && pluginName.equalsIgnoreCase(other.pluginName);
        }

        public String displayLabel() {
            String name = pluginName.isEmpty() ? jarPath.getFileName().toString() : pluginName;
            String ver = pluginVersion.isEmpty() ? "?" : pluginVersion;
            return name + " (" + ver + ") - " + jarPath.toAbsolutePath();
        }
    }

    private PluginConflictScanner() {
    }

    public static PluginInfo inspectJar(Path jarPath, boolean readOnly) {
        try (JarFile jar = new JarFile(jarPath.toFile())) {
            Manifest mf = jar.getManifest();
            if (mf == null) {
                return new PluginInfo(jarPath, "", "", "", readOnly);
            }
            Attributes a = mf.getMainAttributes();
            String cls = firstNonEmpty(a.getValue("OmegaT-Plugins"), a.getValue("OmegaT-Plugin"));
            String name = firstNonEmpty(a.getValue("Plugin-Name"), a.getValue("Implementation-Title"));
            String ver = firstNonEmpty(a.getValue("Plugin-Version"), a.getValue("Implementation-Version"));
            return new PluginInfo(jarPath, cls, name, ver, readOnly);
        } catch (IOException ex) {
            return new PluginInfo(jarPath, "", "", "", readOnly);
        }
    }

    public static List<PluginInfo> findConflicts(
            List<Path> incomingJars,
            Path configPluginsDir,
            Path installPluginsDir,
            Set<Path> explicitRemovals,
            Set<Path> exactTargets
    ) {
        List<PluginInfo> incomingInfos = new ArrayList<>();
        for (Path jar : incomingJars) {
            incomingInfos.add(inspectJar(jar, false));
        }

        List<PluginInfo> existing = new ArrayList<>();
        scanDir(configPluginsDir, false, existing);
        scanDir(installPluginsDir, !Files.isWritable(installPluginsDir), existing);

        Path normInstallDir = installPluginsDir.toAbsolutePath().normalize();
        List<PluginInfo> conflicts = new ArrayList<>();
        for (PluginInfo local : existing) {
            Path norm = local.jarPath.toAbsolutePath().normalize();
            if (explicitRemovals.contains(norm) || exactTargets.contains(norm)) {
                continue;
            }
            if (norm.startsWith(normInstallDir) && isBootstrapJar(local)) {
                continue;
            }
            for (PluginInfo inc : incomingInfos) {
                if (inc.conflictsWith(local)) {
                    conflicts.add(local);
                    break;
                }
            }
        }
        return conflicts;
    }

    private static boolean isBootstrapJar(PluginInfo info) {
        if (BOOTSTRAP_PLUGIN_CLASS.equals(info.pluginClass)) {
            return true;
        }
        String fileName = info.jarPath.getFileName().toString();
        return "customizer-bootstrap.jar".equalsIgnoreCase(fileName);
    }

    private static void scanDir(Path dir, boolean readOnly, List<PluginInfo> out) {
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir, "*.jar")) {
            for (Path jar : stream) {
                out.add(inspectJar(jar, readOnly || !Files.isWritable(jar)));
            }
        } catch (IOException ignored) {
        }
    }

    private static String firstNonEmpty(String a, String b) {
        if (a != null && !a.isBlank()) {
            return a.trim();
        }
        if (b != null && !b.isBlank()) {
            return b.trim();
        }
        return "";
    }
}
