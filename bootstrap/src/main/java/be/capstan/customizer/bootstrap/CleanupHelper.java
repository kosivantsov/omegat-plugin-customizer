package be.capstan.customizer.bootstrap;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Desktop;
import java.awt.FlowLayout;
import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Detached helper executed via javaw/java from OmegaT's own JRE.
 * Waits for the OmegaT PID to exit so OS file locks are released,
 * shows a progress dialog, and executes DELETE / MOVE operations
 * listed in pending_plugin_ops.txt with retries (1s x 15).
 */
public final class CleanupHelper {

    private static final Logger LOG = Logger.getLogger(CleanupHelper.class.getName());
    private static final String STDOUT_PREFIX = "[cApStAn Customizer Cleanup] ";
    private static final int MAX_ATTEMPTS = 15;
    private static final long RETRY_DELAY_MS = 1000L;

    private CleanupHelper() {
    }

    private static void logOut(String message) {
        System.out.println(STDOUT_PREFIX + message);
    }

    public static void main(String[] args) {
        if (args.length < 2) {
            return;
        }
        long targetPid;
        try {
            targetPid = Long.parseLong(args[0]);
        } catch (NumberFormatException ex) {
            LOG.log(Level.WARNING, "Invalid PID: " + args[0], ex);
            logOut("ERROR: Invalid PID: " + args[0]);
            return;
        }
        Path opsFile = Paths.get(args[1]);
        boolean headless = GraphicsEnvironment.isHeadless();
        JDialog[] progressDialog = new JDialog[1];

        logOut("Started (waiting for OmegaT PID " + targetPid + " to exit)...");

        if (!headless) {
            try {
                SwingUtilities.invokeAndWait(() -> progressDialog[0] = showProgressDialog());
            } catch (Exception ignored) {
            }
        }

        List<Path> failedFiles = new ArrayList<>();
        try {
            waitForProcessExit(targetPid);
            logOut("OmegaT PID " + targetPid + " exited. Processing " + opsFile.toAbsolutePath());
            if (Files.isRegularFile(opsFile)) {
                executeOps(opsFile, failedFiles);
                try {
                    Files.deleteIfExists(opsFile);
                    logOut("Removed ops file: " + opsFile.toAbsolutePath());
                } catch (IOException ex) {
                    LOG.log(Level.WARNING, "Failed to delete ops file: " + opsFile, ex);
                    logOut("WARNING: Failed to delete ops file: " + opsFile.toAbsolutePath() + " (" + ex.getMessage() + ")");
                }
            } else {
                logOut("No pending ops file found at: " + opsFile.toAbsolutePath());
            }
        } finally {
            if (progressDialog[0] != null) {
                SwingUtilities.invokeLater(() -> progressDialog[0].dispose());
            }
        }

        if (failedFiles.isEmpty()) {
            logOut("Cleanup finished successfully.");
        } else {
            logOut("Cleanup finished with " + failedFiles.size() + " failed operation(s).");
            if (!headless) {
                try {
                    SwingUtilities.invokeAndWait(() -> showFailedDialog(failedFiles));
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static JDialog showProgressDialog() {
        JDialog dialog = new JDialog((java.awt.Frame) null, Messages.get("cleanup.title"), false);
        dialog.setDefaultCloseOperation(JDialog.DO_NOTHING_ON_CLOSE);
        JPanel panel = new JPanel(new BorderLayout(10, 10));
        panel.setBorder(BorderFactory.createEmptyBorder(16, 20, 16, 20));
        panel.add(new JLabel(Messages.get("cleanup.inProgress")), BorderLayout.NORTH);
        JProgressBar bar = new JProgressBar();
        bar.setIndeterminate(true);
        panel.add(bar, BorderLayout.CENTER);
        dialog.setContentPane(panel);
        dialog.pack();
        dialog.setLocationRelativeTo(null);
        dialog.setVisible(true);
        return dialog;
    }

    private static void showFailedDialog(List<Path> failedFiles) {
        JDialog dialog = new JDialog((java.awt.Frame) null, Messages.get("cleanup.title"), true);
        JPanel panel = new JPanel(new BorderLayout(10, 10));
        panel.setBorder(BorderFactory.createEmptyBorder(12, 16, 12, 16));
        panel.add(new JLabel("<html>" + Messages.get("cleanup.failedHeader").replace("\n", "<br>") + "</html>"),
                BorderLayout.NORTH);

        StringBuilder sb = new StringBuilder();
        for (Path p : failedFiles) {
            sb.append(p.toAbsolutePath()).append("\n");
        }
        JTextArea area = new JTextArea(sb.toString(), 8, 60);
        area.setEditable(false);
        panel.add(new JScrollPane(area), BorderLayout.CENTER);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        JButton openBtn = new JButton(Messages.get("cleanup.openFolder"));
        openBtn.addActionListener(e -> {
            Path firstParent = failedFiles.get(0).toAbsolutePath().getParent();
            if (firstParent != null && Desktop.isDesktopSupported()) {
                try {
                    Desktop.getDesktop().open(firstParent.toFile());
                } catch (IOException ignored) {
                }
            }
        });
        JButton closeBtn = new JButton(Messages.get("cleanup.close"));
        closeBtn.addActionListener(e -> dialog.dispose());
        buttons.add(openBtn);
        buttons.add(closeBtn);

        panel.add(buttons, BorderLayout.SOUTH);
        dialog.setContentPane(panel);
        dialog.pack();
        dialog.setLocationRelativeTo(null);
        dialog.setVisible(true);
    }

    private static void waitForProcessExit(long pid) {
        Optional<ProcessHandle> handle = ProcessHandle.of(pid);
        handle.ifPresent(ph -> {
            try {
                ph.onExit().join();
            } catch (Exception ignored) {
            }
        });
        sleepQuiet(500L);
    }

    private static void executeOps(Path opsFile, List<Path> failedFiles) {
        List<String> lines;
        try {
            lines = Files.readAllLines(opsFile, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            LOG.log(Level.WARNING, "Cannot read ops file: " + opsFile, ex);
            logOut("ERROR: Cannot read ops file: " + opsFile.toAbsolutePath() + " (" + ex.getMessage() + ")");
            return;
        }

        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            String[] parts = line.split("\t");
            String op = parts[0];
            if ("DELETE".equals(op) && parts.length >= 2) {
                Path target = Paths.get(parts[1]);
                if (deleteWithRetry(target)) {
                    logOut("DELETED: " + target.toAbsolutePath());
                } else {
                    logOut("FAILED DELETE: " + target.toAbsolutePath());
                    failedFiles.add(target);
                }
            } else if ("MOVE".equals(op) && parts.length >= 3) {
                Path src = Paths.get(parts[1]);
                Path dst = Paths.get(parts[2]);
                if (moveWithRetry(src, dst)) {
                    logOut("MOVED: " + src.toAbsolutePath() + " -> " + dst.toAbsolutePath());
                } else {
                    logOut("FAILED MOVE: " + src.toAbsolutePath() + " -> " + dst.toAbsolutePath());
                    failedFiles.add(dst);
                }
            }
        }
    }

    private static boolean deleteWithRetry(Path path) {
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            try {
                Files.deleteIfExists(path);
                return true;
            } catch (IOException ex) {
                sleepQuiet(RETRY_DELAY_MS);
            }
        }
        LOG.log(Level.WARNING, "Could not delete file after retries: " + path);
        return false;
    }

    private static boolean moveWithRetry(Path src, Path dst) {
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            try {
                if (!Files.exists(src)) {
                    return true;
                }
                Path parent = dst.getParent();
                if (parent != null && !Files.isDirectory(parent)) {
                    Files.createDirectories(parent);
                }
                Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING);
                return true;
            } catch (IOException ex) {
                sleepQuiet(RETRY_DELAY_MS);
            }
        }
        LOG.log(Level.WARNING, "Could not move " + src + " -> " + dst);
        return false;
    }

    private static void sleepQuiet(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }
}
