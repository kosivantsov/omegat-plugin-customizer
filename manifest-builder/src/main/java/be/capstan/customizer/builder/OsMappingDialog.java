package be.capstan.customizer.builder;

import be.capstan.customizer.builder.ManifestModel.EntryData;
import be.capstan.customizer.builder.ManifestModel.OsVariant;

import javax.swing.AbstractAction;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Frame;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Future;

public final class OsMappingDialog extends JDialog {

    private boolean confirmed = false;
    private final Path configRoot;
    private final Set<String> occupiedRepoPaths;
    private final List<Future<?>> tasks = new ArrayList<>();

    private final JTextField targetField;
    private final JComboBox<String> modeBox;
    private final Map<String, OsRow> osRows = new LinkedHashMap<>();

    private static final class OsRow {
        final JCheckBox check;
        final JPanel fieldsPanel;
        final JTextField sourceField;
        final JPanel conflictPanel;
        final JTextField conflictRepoField;
        String existingHash = "";
        String existingRepoPath = "";

        OsRow(JCheckBox check, JPanel fieldsPanel, JTextField sourceField, JPanel conflictPanel, JTextField conflictRepoField) {
            this.check = check;
            this.fieldsPanel = fieldsPanel;
            this.sourceField = sourceField;
            this.conflictPanel = conflictPanel;
            this.conflictRepoField = conflictRepoField;
        }
    }

    public OsMappingDialog(Frame owner, EntryData initial, Path configRoot, Set<String> occupiedRepoPaths) {
        super(owner, Messages.get("dialog.os.title"), true);
        this.configRoot = configRoot;
        this.occupiedRepoPaths = occupiedRepoPaths;
        setLayout(new BorderLayout(8, 8));

        installEscAndCleanup(this, tasks);

        JPanel form = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(5, 6, 5, 6);
        c.fill = GridBagConstraints.HORIZONTAL;

        targetField = new JTextField(initial.targetPath, 34);
        modeBox = new JComboBox<>(new String[]{"tracked", "strict", "merge"});
        modeBox.setSelectedItem(initial.mode);

        c.gridx = 0; c.gridy = 0; form.add(new JLabel(Messages.get("dialog.targetPath")), c);
        c.gridx = 1; c.weightx = 1.0; form.add(targetField, c);
        c.gridx = 0; c.gridy = 1; c.weightx = 0; form.add(new JLabel(Messages.get("dialog.strategy")), c);
        c.gridx = 1; c.weightx = 1.0; form.add(modeBox, c);

        String[][] defs = {
                {"w", Messages.get("dialog.os.win")},
                {"m", Messages.get("dialog.os.mac")},
                {"l", Messages.get("dialog.os.linux")}
        };

        int gridRow = 2;
        for (String[] def : defs) {
            String key = def[0];
            OsVariant existing = initial.osVariants.get(key);
            JCheckBox cb = new JCheckBox(def[1], existing != null);

            JPanel fieldsPanel = new JPanel(new GridBagLayout());
            GridBagConstraints fc = new GridBagConstraints();
            fc.insets = new Insets(2, 16, 2, 4);
            fc.fill = GridBagConstraints.HORIZONTAL;

            String initSrc = "";
            if (existing != null) {
                if (existing.localSourceFile != null) {
                    initSrc = existing.localSourceFile.toString();
                } else if (configRoot != null && Files.isRegularFile(configRoot.resolve(existing.repoPath))) {
                    initSrc = configRoot.resolve(existing.repoPath).toString();
                } else {
                    initSrc = existing.repoPath;
                }
            }
            JTextField srcField = new JTextField(initSrc, 28);
            JButton browseBtn = new JButton(Messages.get("top.browse"));

            JPanel conflictPanel = new JPanel(new BorderLayout(6, 0));
            JTextField conflictField = new JTextField(24);
            conflictPanel.add(new JLabel(Messages.get("dialog.repoPathConflict")), BorderLayout.WEST);
            conflictPanel.add(conflictField, BorderLayout.CENTER);
            conflictPanel.setVisible(false);

            OsRow osRow = new OsRow(cb, fieldsPanel, srcField, conflictPanel, conflictField);
            if (existing != null) {
                osRow.existingHash = existing.sha256;
                osRow.existingRepoPath = existing.repoPath;
            }
            osRows.put(key, osRow);

            browseBtn.addActionListener(e -> {
                JFileChooser chooser = new JFileChooser(configRoot != null ? configRoot.toFile() : null);
                if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                    Path picked = chooser.getSelectedFile().toPath();
                    srcField.setText(picked.toString());
                    updateConflictVisibility(osRow, picked);
                }
            });

            fc.gridx = 0; fc.gridy = 0; fieldsPanel.add(new JLabel(Messages.get("dialog.sourceFile")), fc);
            fc.gridx = 1; fc.weightx = 1.0; fieldsPanel.add(srcField, fc);
            fc.gridx = 2; fc.weightx = 0; fieldsPanel.add(browseBtn, fc);
            fc.gridx = 0; fc.gridy = 1; fc.gridwidth = 3; fc.weightx = 1.0; fieldsPanel.add(conflictPanel, fc);
            fieldsPanel.setVisible(cb.isSelected());

            cb.addActionListener(e -> {
                fieldsPanel.setVisible(cb.isSelected());
                pack();
            });

            c.gridx = 0; c.gridy = gridRow++; c.gridwidth = 2; form.add(cb, c);
            c.gridx = 0; c.gridy = gridRow++; c.gridwidth = 2; form.add(fieldsPanel, c);
        }

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        JButton saveBtn = new JButton(Messages.get("btn.save"));
        saveBtn.addActionListener(e -> {
            if (validateInputs()) {
                confirmed = true;
                dispose();
            }
        });
        JButton cancelBtn = new JButton(Messages.get("btn.cancel"));
        cancelBtn.addActionListener(e -> dispose());
        buttons.add(saveBtn);
        buttons.add(cancelBtn);

        add(form, BorderLayout.CENTER);
        add(buttons, BorderLayout.SOUTH);
        pack();
        setLocationRelativeTo(owner);
    }

    private void updateConflictVisibility(OsRow row, Path picked) {
        if (isInsideConfig(picked, configRoot)) {
            row.conflictPanel.setVisible(false);
        } else {
            String candidate = candidateOutsideRepoPath(targetField.getText().trim(), picked);
            boolean conflict = occupiedRepoPaths.contains(candidate)
                    || (configRoot != null && Files.exists(configRoot.resolve(candidate)));
            row.conflictRepoField.setText(candidate);
            row.conflictPanel.setVisible(conflict);
        }
        pack();
    }

    private boolean validateInputs() {
        if (targetField.getText().trim().isEmpty()) {
            JOptionPane.showMessageDialog(this, Messages.get("dialog.validation.emptyTarget"));
            return false;
        }
        boolean any = false;
        for (OsRow row : osRows.values()) {
            if (!row.check.isSelected()) continue;
            any = true;
            String src = row.sourceField.getText().trim();
            if (src.isEmpty()) {
                JOptionPane.showMessageDialog(this, Messages.format("dialog.validation.missingSource", src));
                return false;
            }
            Path p = Paths.get(src);
            if (Files.isRegularFile(p) && !isInsideConfig(p, configRoot)) {
                String repoPath = row.conflictPanel.isVisible()
                        ? ManifestModel.normalizeRelPath(row.conflictRepoField.getText().trim())
                        : candidateOutsideRepoPath(targetField.getText().trim(), p);
                if (repoPath.isEmpty() || occupiedRepoPaths.contains(repoPath)
                        || (configRoot != null && Files.exists(configRoot.resolve(repoPath)))) {
                    row.conflictRepoField.setText(repoPath);
                    row.conflictPanel.setVisible(true);
                    pack();
                    JOptionPane.showMessageDialog(this, Messages.format("dialog.validation.conflict", repoPath));
                    return false;
                }
            } else if (!Files.isRegularFile(p) && row.existingHash.isEmpty()) {
                JOptionPane.showMessageDialog(this, Messages.format("dialog.validation.missingSource", src));
                return false;
            }
        }
        if (!any) {
            JOptionPane.showMessageDialog(this, Messages.get("dialog.validation.noOsSelected"));
            return false;
        }
        return true;
    }

    public boolean isConfirmed() {
        return confirmed;
    }

    public EntryData buildEntry() throws IOException {
        String target = ManifestModel.normalizeRelPath(targetField.getText().trim());
        String mode = String.valueOf(modeBox.getSelectedItem());
        EntryData ed = new EntryData(target);
        ed.mode = mode;
        ed.osSpecific = true;
        for (Map.Entry<String, OsRow> e : osRows.entrySet()) {
            OsRow row = e.getValue();
            if (!row.check.isSelected()) continue;
            Path p = Paths.get(row.sourceField.getText().trim());
            if (Files.isRegularFile(p)) {
                String repoPath;
                if (isInsideConfig(p, configRoot)) {
                    repoPath = ManifestModel.normalizeRelPath(configRoot.toAbsolutePath().normalize()
                            .relativize(p.toAbsolutePath().normalize()).toString());
                } else {
                    repoPath = row.conflictPanel.isVisible()
                            ? ManifestModel.normalizeRelPath(row.conflictRepoField.getText().trim())
                            : candidateOutsideRepoPath(target, p);
                }
                ed.osVariants.put(e.getKey(), new OsVariant(repoPath, mode, ManifestModel.sha256(p), p));
            } else {
                ed.osVariants.put(e.getKey(), new OsVariant(row.existingRepoPath, mode, row.existingHash, null));
            }
        }
        return ed;
    }

    static boolean isInsideConfig(Path file, Path configRoot) {
        if (configRoot == null || file == null) return false;
        return file.toAbsolutePath().normalize().startsWith(configRoot.toAbsolutePath().normalize());
    }

    static String candidateOutsideRepoPath(String targetPath, Path picked) {
        String normTarget = ManifestModel.normalizeRelPath(targetPath);
        int slash = normTarget.lastIndexOf('/');
        String dir = slash >= 0 ? normTarget.substring(0, slash + 1) : "";
        return dir + picked.getFileName().toString();
    }

    static void installEscAndCleanup(JDialog dialog, List<Future<?>> tasks) {
        dialog.getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "CLOSE_ON_ESC");
        dialog.getRootPane().getActionMap().put("CLOSE_ON_ESC", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                dialog.dispose();
            }
        });
        dialog.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent e) {
                for (Future<?> f : tasks) {
                    f.cancel(true);
                }
                tasks.clear();
            }
        });
    }
}