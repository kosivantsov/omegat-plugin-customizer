package be.capstan.customizer.builder;

import be.capstan.customizer.builder.ManifestModel.EntryData;
import be.capstan.customizer.builder.ManifestModel.OsVariant;

import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JTextField;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Frame;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Future;

public final class OverrideDialog extends JDialog {

    private boolean confirmed = false;
    private final String originalTargetPath;
    private final Path configRoot;
    private final Set<String> occupiedRepoPaths;
    private final List<Future<?>> tasks = new ArrayList<>();

    private final JRadioButton replaceRadio;
    private final JRadioButton sameTargetRadio;
    private final JTextField targetField;
    private final JComboBox<String> modeBox;
    private final JTextField sourceField;
    private final JPanel conflictPanel;
    private final JTextField conflictRepoField;

    public static final class OverrideResult {
        public final String removeOldPath; // non-null when replacing with a new filename
        public final EntryData newEntry;

        public OverrideResult(String removeOldPath, EntryData newEntry) {
            this.removeOldPath = removeOldPath;
            this.newEntry = newEntry;
        }
    }

    public OverrideDialog(Frame owner, String targetPath, String initialMode, Path configRoot, Set<String> occupiedRepoPaths) {
        super(owner, Messages.get("dialog.override.title"), true);
        this.originalTargetPath = ManifestModel.normalizeRelPath(targetPath);
        this.configRoot = configRoot;
        this.occupiedRepoPaths = occupiedRepoPaths;
        setLayout(new BorderLayout(8, 8));

        OsMappingDialog.installEscAndCleanup(this, tasks);

        JPanel form = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(5, 6, 5, 6);
        c.fill = GridBagConstraints.HORIZONTAL;

        boolean isJar = this.originalTargetPath.endsWith(".jar");
        replaceRadio = new JRadioButton(Messages.get("dialog.override.modeReplace"), isJar);
        sameTargetRadio = new JRadioButton(Messages.get("dialog.override.modeSameTarget"), !isJar);
        ButtonGroup bg = new ButtonGroup();
        bg.add(replaceRadio);
        bg.add(sameTargetRadio);

        targetField = new JTextField(this.originalTargetPath, 34);
        targetField.setEditable(!isJar);
        replaceRadio.addActionListener(e -> targetField.setEditable(false));
        sameTargetRadio.addActionListener(e -> targetField.setEditable(true));

        modeBox = new JComboBox<>(new String[]{"tracked", "strict", "merge"});
        modeBox.setSelectedItem(initialMode);
        sourceField = new JTextField(28);
        JButton browseBtn = new JButton(Messages.get("top.browse"));

        conflictPanel = new JPanel(new BorderLayout(6, 0));
        conflictRepoField = new JTextField(24);
        conflictPanel.add(new JLabel(Messages.get("dialog.repoPathConflict")), BorderLayout.WEST);
        conflictPanel.add(conflictRepoField, BorderLayout.CENTER);
        conflictPanel.setVisible(false);

        browseBtn.addActionListener(e -> {
            JFileChooser fc = new JFileChooser(configRoot != null ? configRoot.toFile() : null);
            if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                Path picked = fc.getSelectedFile().toPath();
                sourceField.setText(picked.toString());
                if (OsMappingDialog.isInsideConfig(picked, configRoot)) {
                    conflictPanel.setVisible(false);
                } else {
                    String candidate = OsMappingDialog.candidateOutsideRepoPath(originalTargetPath, picked);
                    boolean conflict = occupiedRepoPaths.contains(candidate)
                            || (configRoot != null && Files.exists(configRoot.resolve(candidate)));
                    conflictRepoField.setText(candidate);
                    conflictPanel.setVisible(conflict);
                }
                pack();
            }
        });

        c.gridx = 0; c.gridy = 0; c.gridwidth = 3; form.add(replaceRadio, c);
        c.gridx = 0; c.gridy = 1; c.gridwidth = 3; form.add(sameTargetRadio, c);
        c.gridwidth = 1;
        c.gridx = 0; c.gridy = 2; c.weightx = 0; form.add(new JLabel(Messages.get("dialog.targetPath")), c);
        c.gridx = 1; c.gridwidth = 2; c.weightx = 1.0; form.add(targetField, c);
        c.gridx = 0; c.gridy = 3; c.gridwidth = 1; c.weightx = 0; form.add(new JLabel(Messages.get("dialog.strategy")), c);
        c.gridx = 1; c.gridwidth = 2; c.weightx = 1.0; form.add(modeBox, c);
        c.gridx = 0; c.gridy = 4; c.gridwidth = 1; c.weightx = 0; form.add(new JLabel(Messages.get("dialog.sourceFile")), c);
        c.gridx = 1; c.weightx = 1.0; form.add(sourceField, c);
        c.gridx = 2; c.weightx = 0; form.add(browseBtn, c);
        c.gridx = 0; c.gridy = 5; c.gridwidth = 3; c.weightx = 1.0; form.add(conflictPanel, c);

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

    private boolean validateInputs() {
        if (targetField.getText().trim().isEmpty()) {
            JOptionPane.showMessageDialog(this, Messages.get("dialog.validation.emptyTarget"));
            return false;
        }
        Path p = Paths.get(sourceField.getText().trim());
        if (!Files.isRegularFile(p)) {
            JOptionPane.showMessageDialog(this, Messages.format("dialog.validation.missingSource", sourceField.getText().trim()));
            return false;
        }
        if (!OsMappingDialog.isInsideConfig(p, configRoot)) {
            String repoPath = conflictPanel.isVisible()
                    ? ManifestModel.normalizeRelPath(conflictRepoField.getText().trim())
                    : OsMappingDialog.candidateOutsideRepoPath(originalTargetPath, p);
            if (repoPath.isEmpty() || occupiedRepoPaths.contains(repoPath)
                    || (configRoot != null && Files.exists(configRoot.resolve(repoPath)))) {
                conflictRepoField.setText(repoPath);
                conflictPanel.setVisible(true);
                pack();
                JOptionPane.showMessageDialog(this, Messages.format("dialog.validation.conflict", repoPath));
                return false;
            }
        }
        return true;
    }

    public boolean isConfirmed() {
        return confirmed;
    }

    public OverrideResult buildResult() throws IOException {
        String target = ManifestModel.normalizeRelPath(targetField.getText().trim());
        String mode = String.valueOf(modeBox.getSelectedItem());
        Path p = Paths.get(sourceField.getText().trim());
        String hash = ManifestModel.sha256(p);
        String repoPath;
        if (OsMappingDialog.isInsideConfig(p, configRoot)) {
            repoPath = ManifestModel.normalizeRelPath(configRoot.toRealPath()
                    .relativize(p.toRealPath()).toString());
        } else {
            repoPath = conflictPanel.isVisible()
                    ? ManifestModel.normalizeRelPath(conflictRepoField.getText().trim())
                    : OsMappingDialog.candidateOutsideRepoPath(originalTargetPath, p);
        }

        if (replaceRadio.isSelected()) {
            EntryData ed = new EntryData(repoPath);
            ed.mode = mode;
            ed.sha256 = hash;
            ed.localSourceFile = p;
            String removeOld = repoPath.equals(originalTargetPath) ? null : originalTargetPath;
            return new OverrideResult(removeOld, ed);
        }

        EntryData ed = new EntryData(target);
        ed.mode = mode;
        if (repoPath.equals(target)) {
            ed.sha256 = hash;
            ed.localSourceFile = p;
        } else {
            ed.osSpecific = true;
            ed.osVariants.put("w", new OsVariant(repoPath, mode, hash, p));
        }
        return new OverrideResult(null, ed);
    }
}