package be.capstan.customizer.builder;

import be.capstan.customizer.builder.ManifestModel.EntryData;
import be.capstan.customizer.builder.ManifestModel.OsVariant;
import be.capstan.customizer.builder.ManifestModel.PluginMeta;
import be.capstan.customizer.builder.ManifestModel.StreamData;
import be.capstan.customizer.builder.OverrideDialog.OverrideResult;

import javax.swing.BorderFactory;
import javax.swing.DefaultCellEditor;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.event.PopupMenuEvent;
import javax.swing.event.PopupMenuListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.imageio.ImageIO;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Image;
import java.awt.Taskbar;
import java.awt.image.BufferedImage;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class ManifestBuilderApp extends JFrame {

    private static final String CORE_JAR_REL = "capstan_customizer/customizer-core.jar";
    private static final int MAX_HISTORY = 10;

    private static final Color BG_UNCHANGED_LIGHT = Color.WHITE;
    private static final Color BG_MODIFIED_LIGHT = new Color(255, 243, 205);
    private static final Color BG_NEW_LIGHT = new Color(212, 237, 218);
    private static final Color BG_MISSING_LIGHT = new Color(217, 237, 247);
    private static final Color BG_INHERITED_LIGHT = new Color(242, 242, 242);
    private static final Color BG_CHILD_LIGHT = new Color(248, 249, 252);
    private static final Color BG_FOLDER_LIGHT = new Color(235, 238, 245);
    private static final Color BG_REMOVAL_LIGHT = new Color(248, 215, 218);
    private static final Color BG_PINNED_LIGHT = new Color(226, 217, 243);

    private static final Color BG_MODIFIED_DARK = new Color(82, 68, 34);
    private static final Color BG_NEW_DARK = new Color(36, 72, 48);
    private static final Color BG_MISSING_DARK = new Color(36, 62, 82);
    private static final Color BG_INHERITED_DARK = new Color(62, 64, 68);
    private static final Color BG_CHILD_DARK = new Color(50, 54, 62);
    private static final Color BG_FOLDER_DARK = new Color(58, 63, 74);
    private static final Color BG_REMOVAL_DARK = new Color(88, 38, 42);
    private static final Color BG_PINNED_DARK = new Color(64, 52, 86);

    private Path configRoot;
    private Path repoRoot;
    private ManifestModel model = ManifestModel.createDefault();
    private ManifestModel loadedBaseline = null;
    private String activeStreamName = "default";
    private final Set<String> collapsedScriptFolders = new LinkedHashSet<>();
    private final Set<String> pinnedToRepo = new LinkedHashSet<>();

    private final Properties appPrefs = new Properties();
    private final List<String> configHistory = new ArrayList<>();
    private final List<String> repoHistory = new ArrayList<>();
    private final Map<String, String> availableLafs = new LinkedHashMap<>();

    private final JComboBox<String> configDirCombo = new JComboBox<>();
    private final JComboBox<String> repoDirCombo = new JComboBox<>();
    private final JComboBox<String> streamCombo = new JComboBox<>();
    private final JTextField versionField = new JTextField("1.0.0", 10);
    private final JComboBox<String> inheritsCombo = new JComboBox<>();
    private final JTextField baseUrlField = new JTextField(24);

    private final FileTableModel pluginsModel = new FileTableModel(true);
    private final FileTableModel coreModel = new FileTableModel(true);
    private final FileTableModel settingsModel = new FileTableModel(false);
    private final FileTableModel scriptsModel = new FileTableModel(false);
    private final FileTableModel otherModel = new FileTableModel(false);
    private final DiffTableModel diffModel = new DiffTableModel();
    private final RemovalsTableModel removalsModel = new RemovalsTableModel();

    private final PrefsTableModel prefsTableModel = new PrefsTableModel();
    private final JTextField prefsFilterField = new JTextField(20);
    private final JCheckBox prefsSelectedOnlyBox = new JCheckBox(Messages.get("prefs.selectedOnly"));
    private final JCheckBox prefsColorsOnlyBox = new JCheckBox(Messages.get("prefs.colorsOnly"));
    private JPanel prefsTabPanel;

    private final JTextArea previewArea = new JTextArea();
    private final JTabbedPane tabs = new JTabbedPane();
    private boolean updatingControls = false;

    public ManifestBuilderApp() {
        super(Messages.get("app.title"));
        loadAppPrefs();
        discoverLafs();
        applySavedLaf();

        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setSize(1160, 780);
        setLocationRelativeTo(null);
        setLayout(new BorderLayout(8, 8));

        configDirCombo.setEditable(true);
        repoDirCombo.setEditable(true);
        populateHistoryCombo(configDirCombo, configHistory);
        populateHistoryCombo(repoDirCombo, repoHistory);

        add(buildTopPanel(), BorderLayout.NORTH);
        add(buildTabs(), BorderLayout.CENTER);
        add(buildBottomBar(), BorderLayout.SOUTH);

        refreshStreamControls();
        applyAppIcon();
        refreshAllTables();
        SwingUtilities.updateComponentTreeUI(this);
        if (prefsTabPanel != null) {
            SwingUtilities.updateComponentTreeUI(prefsTabPanel);
        }
    }

    private void applyAppIcon() {
        java.net.URL url = ManifestBuilderApp.class.getResource("/be/capstan/customizer/builder/icon.png");
        if (url == null) {
            System.err.println("App icon resource not found");
            return;
        }
        try {
            java.awt.image.BufferedImage base = javax.imageio.ImageIO.read(url);
            if (base == null) return;

            int[] sizes = {16, 32, 64, 128, 256};
            List<java.awt.Image> icons = new ArrayList<>();
            for (int s : sizes) {
                icons.add(base.getScaledInstance(s, s, java.awt.Image.SCALE_SMOOTH));
            }
            setIconImages(icons);

            if (java.awt.Taskbar.isTaskbarSupported()) {
                java.awt.Taskbar taskbar = java.awt.Taskbar.getTaskbar();
                if (taskbar.isSupported(java.awt.Taskbar.Feature.ICON_IMAGE)) {
                    taskbar.setIconImage(base);
                }
            }
        } catch (Exception e) {
            System.err.println("Failed to load app icon: " + e.getMessage());
        }
    }

    private JPanel buildTopPanel() {
        JPanel top = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(4, 6, 4, 6);
        c.fill = GridBagConstraints.HORIZONTAL;

        JButton browseConfigBtn = new JButton(Messages.get("top.browse"));
        browseConfigBtn.addActionListener(e -> chooseDirectory(configDirCombo, true));
        JButton scanBtn = new JButton(Messages.get("top.scanConfig"));
        scanBtn.addActionListener(e -> {
            String text = comboText(configDirCombo);
            if (!text.isBlank()) {
                configRoot = Paths.get(text);
                recordHistory(configHistory, configDirCombo, text);
                onConfigScanned();
            }
        });

        JButton browseRepoBtn = new JButton(Messages.get("top.browse"));
        browseRepoBtn.addActionListener(e -> chooseDirectory(repoDirCombo, false));
        JButton loadManifestBtn = new JButton(Messages.get("top.loadManifest"));
        loadManifestBtn.addActionListener(e -> loadExistingManifest());

        c.gridx = 0; c.gridy = 0; top.add(new JLabel(Messages.get("top.configDir")), c);
        c.gridx = 1; c.weightx = 1.0; top.add(configDirCombo, c);
        c.gridx = 2; c.weightx = 0; top.add(browseConfigBtn, c);
        c.gridx = 3; top.add(scanBtn, c);

        c.gridx = 0; c.gridy = 1; top.add(new JLabel(Messages.get("top.repoDir")), c);
        c.gridx = 1; c.weightx = 1.0; top.add(repoDirCombo, c);
        c.gridx = 2; c.weightx = 0; top.add(browseRepoBtn, c);
        c.gridx = 3; top.add(loadManifestBtn, c);

        JPanel streamBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
        streamCombo.addActionListener(e -> {
            if (!updatingControls && streamCombo.getSelectedItem() != null) {
                activeStreamName = streamCombo.getSelectedItem().toString();
                refreshStreamFields();
                refreshAllTables();
            }
        });
        JButton newStreamBtn = new JButton(Messages.get("top.newStream"));
        newStreamBtn.addActionListener(e -> createNewStream(false));
        JButton dupStreamBtn = new JButton(Messages.get("top.duplicateStream"));
        dupStreamBtn.addActionListener(e -> createNewStream(true));
        JButton delStreamBtn = new JButton(Messages.get("top.deleteStream"));
        delStreamBtn.addActionListener(e -> deleteCurrentStream());

        versionField.getDocument().addDocumentListener(simpleDocListener(() -> {
            if (!updatingControls) {
                currentStream().version = versionField.getText().trim();
                updatePreview();
            }
        }));
        inheritsCombo.addActionListener(e -> {
            if (!updatingControls && inheritsCombo.getSelectedItem() != null) {
                String sel = inheritsCombo.getSelectedItem().toString();
                currentStream().inherits = Messages.get("top.none").equals(sel) ? "" : sel;
                refreshAllTables();
            }
        });
        baseUrlField.getDocument().addDocumentListener(simpleDocListener(() -> {
            if (!updatingControls) {
                model.baseUrl = baseUrlField.getText().trim();
                updatePreview();
            }
        }));

        streamBar.add(new JLabel(Messages.get("top.stream")));
        streamBar.add(streamCombo);
        streamBar.add(newStreamBtn);
        streamBar.add(dupStreamBtn);
        streamBar.add(delStreamBtn);
        streamBar.add(new JLabel("  " + Messages.get("top.version")));
        streamBar.add(versionField);
        streamBar.add(new JLabel("  " + Messages.get("top.inherits")));
        streamBar.add(inheritsCombo);
        streamBar.add(new JLabel("  " + Messages.get("top.baseUrl")));
        streamBar.add(baseUrlField);

        c.gridx = 0; c.gridy = 2; c.gridwidth = 4; c.weightx = 1.0;
        top.add(streamBar, c);
        return top;
    }

    private JTabbedPane buildTabs() {
        prefsTabPanel = buildPrefsPanel();

        JPanel pluginsTop = buildFileTablePanel(pluginsModel, false);
        JPanel coreBottom = buildFileTablePanel(coreModel, false);
        coreBottom.setBorder(BorderFactory.createTitledBorder(Messages.get("plugins.coreSection")));
        JSplitPane pluginsSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, pluginsTop, coreBottom);
        pluginsSplit.setResizeWeight(0.82);

        tabs.addTab(Messages.get("tab.plugins"), pluginsSplit);
        tabs.addTab(Messages.get("tab.settings"), buildFileTablePanel(settingsModel, false));
        tabs.addTab(Messages.get("tab.scripts"), buildFileTablePanel(scriptsModel, true));
        tabs.addTab(Messages.get("tab.other"), buildFileTablePanel(otherModel, false));
        tabs.addTab(Messages.get("tab.removals"), buildRemovalsPanel());
        tabs.addTab(Messages.get("tab.diff"), buildDiffPanel());

        previewArea.setEditable(false);
        previewArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        tabs.addTab(Messages.get("tab.preview"), new JScrollPane(previewArea));
        tabs.addChangeListener(e -> updatePreview());
        return tabs;
    }

    private void updatePrefsTabVisibility() {
        boolean show = currentStream().installs.containsKey("omegat.prefs");
        int idx = tabs.indexOfComponent(prefsTabPanel);
        if (show && idx < 0) {
            tabs.insertTab(Messages.get("tab.prefs"), null, prefsTabPanel, null, 2);
        } else if (!show && idx >= 0) {
            tabs.removeTabAt(idx);
        }
    }

    private JPanel buildFileTablePanel(FileTableModel tableModel, boolean collapsibleFolders) {
        JTable table = new JTable(tableModel);
        table.setSelectionMode(javax.swing.ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        table.setRowHeight(24);
        int modeCol = tableModel.modeColumnIndex();
        JComboBox<String> modeEditor = new JComboBox<>(new String[]{"tracked", "strict", "merge"});
        table.getColumnModel().getColumn(modeCol).setCellEditor(new DefaultCellEditor(modeEditor));
        table.getColumnModel().getColumn(0).setMaxWidth(65);

        table.getColumnModel().getColumn(0).setCellRenderer((tbl, val, sel, focus, row, col) -> {
            FileRow fr = tableModel.getRow(row);
            if (fr.isFolderRow || fr.isChildRow) {
                JLabel empty = new JLabel("");
                empty.setOpaque(true);
                empty.setBackground(sel ? tbl.getSelectionBackground() : (fr.isFolderRow ? bgFolder() : bgChild()));
                return empty;
            }
            JCheckBox cb = new JCheckBox();
            cb.setSelected(Boolean.TRUE.equals(val));
            cb.setHorizontalAlignment(JCheckBox.CENTER);
            cb.setBackground(sel ? tbl.getSelectionBackground() : colorForStatus(fr.status));
            return cb;
        });

        table.getTableHeader().addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (table.columnAtPoint(e.getPoint()) == 0) {
                    toggleAllFileRows(tableModel);
                }
            }
        });

        if (collapsibleFolders) {
            table.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    int row = table.rowAtPoint(e.getPoint());
                    if (row >= 0) {
                        FileRow fr = tableModel.getRow(row);
                        if (fr.isFolderRow) {
                            if (collapsedScriptFolders.contains(fr.relPath)) {
                                collapsedScriptFolders.remove(fr.relPath);
                            } else {
                                collapsedScriptFolders.add(fr.relPath);
                            }
                            refreshAllTables();
                        }
                    }
                }
            });
        }

        DefaultTableCellRenderer renderer = new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable tbl, Object val, boolean sel, boolean focus, int row, int col) {
                Component comp = super.getTableCellRendererComponent(tbl, val, sel, focus, row, col);
                if (!sel) {
                    FileRow fr = tableModel.getRow(row);
                    if (fr.isFolderRow) {
                        comp.setBackground(bgFolder());
                        comp.setFont(comp.getFont().deriveFont(Font.BOLD));
                    } else if (fr.isChildRow) {
                        comp.setBackground(bgChild());
                        comp.setFont(comp.getFont().deriveFont(Font.ITALIC));
                    } else {
                        comp.setBackground(colorForStatus(fr.status));
                        comp.setFont(fr.status == RowStatus.INHERITED
                                ? comp.getFont().deriveFont(Font.ITALIC)
                                : comp.getFont().deriveFont(Font.PLAIN));
                    }
                }
                return comp;
            }
        };
        for (int i = 1; i < table.getColumnCount(); i++) {
            table.getColumnModel().getColumn(i).setCellRenderer(renderer);
        }

        JPopupMenu popup = new JPopupMenu();
        JMenuItem osItem = new JMenuItem(Messages.get("menu.osMapping"));
        osItem.addActionListener(e -> {
            int vr = table.getSelectedRow();
            if (vr >= 0) {
                FileRow fr = tableModel.getRow(vr);
                if (!fr.isChildRow && !fr.isFolderRow) configureOsMapping(fr);
            }
        });
        JMenuItem overrideItem = new JMenuItem(Messages.get("menu.override"));
        overrideItem.addActionListener(e -> {
            int vr = table.getSelectedRow();
            if (vr >= 0) {
                FileRow fr = tableModel.getRow(vr);
                if (!fr.isChildRow && !fr.isFolderRow) configureOverride(fr);
            }
        });
        JMenuItem removeItem = new JMenuItem(Messages.get("menu.markRemoval"));
        removeItem.addActionListener(e -> {
            int vr = table.getSelectedRow();
            if (vr >= 0) {
                FileRow fr = tableModel.getRow(vr);
                if (!fr.isChildRow && !fr.isFolderRow) {
                    if (currentStream().removals.containsKey(fr.relPath)) {
                        currentStream().removals.remove(fr.relPath);
                    } else {
                        currentStream().installs.remove(fr.relPath);
                        currentStream().removals.put(fr.relPath, Messages.get("removals.source.manual"));
                    }
                    refreshAllTables();
                }
            }
        });
        popup.addPopupMenuListener(new PopupMenuListener() {
            @Override
            public void popupMenuWillBecomeVisible(PopupMenuEvent e) {
                boolean canOverride = !"default".equals(activeStreamName)
                        && currentStream().inherits != null && !currentStream().inherits.isBlank();
                overrideItem.setEnabled(canOverride);
            }
            @Override public void popupMenuWillBecomeInvisible(PopupMenuEvent e) {}
            @Override public void popupMenuCanceled(PopupMenuEvent e) {}
        });
        JMenuItem pinItem = new JMenuItem(Messages.get("menu.keepRepoVersion"));
        pinItem.addActionListener(e -> {
            for (int r : table.getSelectedRows()) {
                FileRow fr = tableModel.getRow(r);
                if (!fr.isChildRow && !fr.isFolderRow) {
                    if (isPinnedToRepo(activeStreamName, fr.relPath)) {
                        setPinnedToRepo(activeStreamName, fr.relPath, false);
                    } else if (canPinToRepo(activeStreamName, fr.relPath)) {
                        setPinnedToRepo(activeStreamName, fr.relPath, true);
                    }
                }
            }
            refreshAllTables();
        });
        popup.add(osItem);
        popup.add(overrideItem);
        popup.add(pinItem);
        popup.add(removeItem);
        popup.addPopupMenuListener(new PopupMenuListener() {
            @Override
            public void popupMenuWillBecomeVisible(PopupMenuEvent e) {
                java.awt.Point pt = table.getMousePosition();
                if (pt != null) {
                    int row = table.rowAtPoint(pt);
                    if (row >= 0 && !table.isRowSelected(row)) {
                        table.setRowSelectionInterval(row, row);
                    }
                }
                int sel = table.getSelectedRow();
                boolean marked = sel >= 0 && !tableModel.getRow(sel).isChildRow && !tableModel.getRow(sel).isFolderRow
                        && currentStream().removals.containsKey(tableModel.getRow(sel).relPath);
                removeItem.setText(Messages.get(marked ? "menu.unmarkRemoval" : "menu.markRemoval"));
                boolean validRow = sel >= 0 && !tableModel.getRow(sel).isChildRow && !tableModel.getRow(sel).isFolderRow;
                boolean pinned = validRow && isPinnedToRepo(activeStreamName, tableModel.getRow(sel).relPath);
                pinItem.setText(Messages.get(pinned ? "menu.useLocalVersion" : "menu.keepRepoVersion"));
                pinItem.setEnabled(pinned || (validRow && canPinToRepo(activeStreamName, tableModel.getRow(sel).relPath)));
            }
            @Override public void popupMenuWillBecomeInvisible(PopupMenuEvent e) {}
            @Override public void popupMenuCanceled(PopupMenuEvent e) {}
        });
        table.setComponentPopupMenu(popup);

        JPanel panel = new JPanel(new BorderLayout(4, 4));
        if (tableModel != coreModel) {
            JPanel filterBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
            JTextField filterField = new JTextField(18);
            JCheckBox selectedOnlyBox = new JCheckBox(Messages.get("prefs.selectedOnly"));
            JButton selectVisBtn = new JButton(Messages.get("prefs.selectVisible"));
            JButton clearVisBtn = new JButton(Messages.get("prefs.clearVisible"));
            JButton selectHighBtn = new JButton(Messages.get("prefs.selectHighlighted"));
            selectHighBtn.setVisible(false);

            Runnable apply = () -> tableModel.applyFilter(filterField.getText(), selectedOnlyBox.isSelected());
            filterField.getDocument().addDocumentListener(simpleDocListener(apply));
            selectedOnlyBox.addActionListener(e -> apply.run());
            selectVisBtn.addActionListener(e -> tableModel.setAllVisibleSelected(true));
            clearVisBtn.addActionListener(e -> tableModel.setAllVisibleSelected(false));
            selectHighBtn.addActionListener(e -> tableModel.setRowsSelected(table.getSelectedRows(), true));
            table.getSelectionModel().addListSelectionListener(e -> {
                if (!e.getValueIsAdjusting()) {
                    selectHighBtn.setVisible(table.getSelectedRowCount() > 1);
                }
            });

            filterBar.add(new JLabel(Messages.get("prefs.filter")));
            filterBar.add(filterField);
            filterBar.add(selectedOnlyBox);
            filterBar.add(selectVisBtn);
            filterBar.add(clearVisBtn);
            filterBar.add(selectHighBtn);
            panel.add(filterBar, BorderLayout.NORTH);
        }
        panel.add(new JScrollPane(table), BorderLayout.CENTER);
        return panel;
    }

    private void toggleAllFileRows(FileTableModel tableModel) {
        List<FileRow> selectable = new ArrayList<>();
        boolean allSelected = true;
        for (int i = 0; i < tableModel.getRowCount(); i++) {
            FileRow fr = tableModel.getRow(i);
            if (!fr.isChildRow && !fr.isFolderRow) {
                selectable.add(fr);
                if (!fr.included) allSelected = false;
            }
        }
        if (selectable.isEmpty()) return;
        boolean targetState = !allSelected;
        StreamData stream = currentStream();
        for (FileRow fr : selectable) {
            fr.included = targetState;
            applyFileRowState(stream, fr);
        }
        refreshAllTables();
    }

    private JPanel buildDiffPanel() {
        JTable table = new JTable(diffModel);
        table.setSelectionMode(javax.swing.ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        table.setRowHeight(24);
        DefaultTableCellRenderer renderer = new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable tbl, Object val, boolean sel, boolean focus, int row, int col) {
                Component comp = super.getTableCellRendererComponent(tbl, val, sel, focus, row, col);
                if (!sel) comp.setBackground(colorForStatus(diffModel.getRow(row).status));
                return comp;
            }
        };
        for (int i = 0; i < table.getColumnCount(); i++) {
            table.getColumnModel().getColumn(i).setCellRenderer(renderer);
        }

        JPopupMenu popup = new JPopupMenu();
        JMenuItem pinDiffItem = new JMenuItem(Messages.get("menu.keepRepoVersion"));
        pinDiffItem.addActionListener(e -> {
            for (int r : table.getSelectedRows()) {
                DiffRow dr = diffModel.getRow(r);
                if (isPinnedToRepo(activeStreamName, dr.path)) {
                    setPinnedToRepo(activeStreamName, dr.path, false);
                } else if (canPinToRepo(activeStreamName, dr.path)) {
                    setPinnedToRepo(activeStreamName, dr.path, true);
                }
            }
            refreshAllTables();
        });
        JMenuItem addRemItem = new JMenuItem(Messages.get("menu.addToRemovals"));
        addRemItem.addActionListener(e -> {
            for (int r : table.getSelectedRows()) {
                DiffRow dr = diffModel.getRow(r);
                setPinnedToRepo(activeStreamName, dr.path, false);
                currentStream().installs.remove(dr.path);
                currentStream().removals.put(dr.path, Messages.get("removals.source.diff"));
            }
            refreshAllTables();
        });
        popup.add(pinDiffItem);
        popup.add(addRemItem);
        popup.addPopupMenuListener(new PopupMenuListener() {
            @Override
            public void popupMenuWillBecomeVisible(PopupMenuEvent e) {
                java.awt.Point pt = table.getMousePosition();
                if (pt != null) {
                    int row = table.rowAtPoint(pt);
                    if (row >= 0 && !table.isRowSelected(row)) {
                        table.setRowSelectionInterval(row, row);
                    }
                }
                int sel = table.getSelectedRow();
                boolean pinned = sel >= 0 && isPinnedToRepo(activeStreamName, diffModel.getRow(sel).path);
                pinDiffItem.setText(Messages.get(pinned ? "menu.useLocalVersion" : "menu.keepRepoVersion"));
                pinDiffItem.setEnabled(pinned || (sel >= 0 && canPinToRepo(activeStreamName, diffModel.getRow(sel).path)));
            }
            @Override public void popupMenuWillBecomeInvisible(PopupMenuEvent e) {}
            @Override public void popupMenuCanceled(PopupMenuEvent e) {}
        });
        table.setComponentPopupMenu(popup);

        JPanel filterBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        JTextField diffFilterField = new JTextField(20);
        JCheckBox diffShowPinnedBox = new JCheckBox(Messages.get("diff.showPinned"));
        Runnable applyDiffFilter = () -> diffModel.applyFilter(diffFilterField.getText(), diffShowPinnedBox.isSelected());
        diffFilterField.getDocument().addDocumentListener(simpleDocListener(applyDiffFilter));
        diffShowPinnedBox.addActionListener(e -> applyDiffFilter.run());
        filterBar.add(new JLabel(Messages.get("prefs.filter")));
        filterBar.add(diffFilterField);
        filterBar.add(diffShowPinnedBox);

        JPanel panel = new JPanel(new BorderLayout(4, 4));
        panel.add(filterBar, BorderLayout.NORTH);
        panel.add(new JScrollPane(table), BorderLayout.CENTER);
        return panel;
    }

    private JPanel buildPrefsPanel() {
        JPanel panel = new JPanel(new BorderLayout(6, 6));
        JPanel filterBar = new JPanel(new FlowLayout(FlowLayout.LEFT));
        filterBar.add(new JLabel(Messages.get("prefs.filter")));
        filterBar.add(prefsFilterField);
        filterBar.add(prefsSelectedOnlyBox);
        filterBar.add(prefsColorsOnlyBox);

        JButton selectAllBtn = new JButton(Messages.get("prefs.selectVisible"));
        selectAllBtn.addActionListener(e -> { prefsTableModel.setAllVisibleSelected(true); syncPrefsSelectionToStream(); });
        JButton clearAllBtn = new JButton(Messages.get("prefs.clearVisible"));
        clearAllBtn.addActionListener(e -> { prefsTableModel.setAllVisibleSelected(false); syncPrefsSelectionToStream(); });
        JButton selectHighlightedBtn = new JButton(Messages.get("prefs.selectHighlighted"));
        selectHighlightedBtn.setVisible(false);
        filterBar.add(selectAllBtn);
        filterBar.add(clearAllBtn);
        filterBar.add(selectHighlightedBtn);

        Runnable applyFilter = () -> prefsTableModel.applyFilter(
                prefsFilterField.getText(), prefsSelectedOnlyBox.isSelected(), prefsColorsOnlyBox.isSelected());
        prefsFilterField.getDocument().addDocumentListener(simpleDocListener(applyFilter));
        prefsSelectedOnlyBox.addActionListener(e -> applyFilter.run());
        prefsColorsOnlyBox.addActionListener(e -> applyFilter.run());

        JTable table = new JTable(prefsTableModel);
        table.setSelectionMode(javax.swing.ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        table.setRowHeight(22);
        selectHighlightedBtn.addActionListener(e -> {
            prefsTableModel.setRowsSelected(table.getSelectedRows(), true);
            syncPrefsSelectionToStream();
        });
        table.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                selectHighlightedBtn.setVisible(table.getSelectedRowCount() > 1);
            }
        });
        table.getColumnModel().getColumn(0).setMaxWidth(65);
        table.getTableHeader().addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (table.columnAtPoint(e.getPoint()) == 0) {
                    prefsTableModel.toggleVisible();
                    syncPrefsSelectionToStream();
                }
            }
        });
        prefsTableModel.onChange = this::syncPrefsSelectionToStream;

        panel.add(filterBar, BorderLayout.NORTH);
        panel.add(new JScrollPane(table), BorderLayout.CENTER);
        return panel;
    }

    private JPanel buildRemovalsPanel() {
        JPanel panel = new JPanel(new BorderLayout(6, 6));
        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT));
        JTextField pathField = new JTextField(32);
        JButton addBtn = new JButton(Messages.get("removals.add"));
        JTable table = new JTable(removalsModel);
        table.setSelectionMode(javax.swing.ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        table.setRowHeight(22);

        addBtn.addActionListener(e -> {
            String p = ManifestModel.normalizeRelPath(pathField.getText().trim());
            if (!p.isEmpty()) {
                currentStream().installs.remove(p);
                currentStream().removals.put(p, Messages.get("removals.source.manual"));
                pathField.setText("");
                refreshAllTables();
            }
        });
        JButton delBtn = new JButton(Messages.get("removals.delete"));
        delBtn.addActionListener(e -> {
            for (int r : table.getSelectedRows()) {
                currentStream().removals.remove(removalsModel.getPath(r));
            }
            refreshAllTables();
        });
        JTextField remFilterField = new JTextField(16);
        remFilterField.getDocument().addDocumentListener(simpleDocListener(() -> removalsModel.applyFilter(remFilterField.getText())));
        table.getInputMap(javax.swing.JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .put(javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_DELETE, 0), "deleteSelectedRemovals");
        table.getInputMap(javax.swing.JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .put(javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_BACK_SPACE, 0), "deleteSelectedRemovals");
        table.getActionMap().put("deleteSelectedRemovals", new javax.swing.AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                delBtn.doClick();
            }
        });
        top.add(new JLabel(Messages.get("removals.path")));
        top.add(pathField);
        top.add(addBtn);
        top.add(delBtn);
        top.add(new JLabel(Messages.get("prefs.filter")));
        top.add(remFilterField);

        panel.add(top, BorderLayout.NORTH);
        panel.add(new JScrollPane(table), BorderLayout.CENTER);
        return panel;
    }

    private JPanel buildBottomBar() {
        JPanel bar = new JPanel(new BorderLayout(8, 6));

        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 6));
        left.add(new JLabel(Messages.get("bottom.laf")));
        JComboBox<String> lafCombo = new JComboBox<>(availableLafs.keySet().toArray(new String[0]));
        String curLafClass = UIManager.getLookAndFeel() != null ? UIManager.getLookAndFeel().getClass().getName() : "";
        for (Map.Entry<String, String> e : availableLafs.entrySet()) {
            if (e.getValue().equals(curLafClass)) {
                lafCombo.setSelectedItem(e.getKey());
                break;
            }
        }
        lafCombo.addActionListener(e -> {
            Object sel = lafCombo.getSelectedItem();
            if (sel != null) {
                String cls = availableLafs.get(sel.toString());
                if (cls != null) {
                    try {
                        UIManager.setLookAndFeel(cls);
                        SwingUtilities.updateComponentTreeUI(this);
                        if (prefsTabPanel != null) {
                            SwingUtilities.updateComponentTreeUI(prefsTabPanel);
                        }
                        appPrefs.setProperty("laf", cls);
                        saveAppPrefs();
                    } catch (Exception ignored) {
                    }
                }
            }
        });
        left.add(lafCombo);

        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 6));
        JButton gitBtn = new JButton(Messages.get("btn.gitCommitPush"));
        gitBtn.addActionListener(e -> openGitCommitDialog());
        JButton syncBtn = new JButton(Messages.get("btn.syncRepo"));
        syncBtn.addActionListener(e -> syncToRepoFolder());
        JButton zipBtn = new JButton(Messages.get("btn.exportZip"));
        zipBtn.addActionListener(e -> exportAsZip());
        right.add(gitBtn);
        right.add(syncBtn);
        right.add(zipBtn);

        bar.add(left, BorderLayout.WEST);
        bar.add(right, BorderLayout.EAST);
        return bar;
    }

    private void chooseDirectory(JComboBox<String> combo, boolean isConfig) {
        String current = comboText(combo);
        JFileChooser fc = new JFileChooser(current.isBlank() ? null : Paths.get(current).toFile());
        fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            Path p = fc.getSelectedFile().toPath();
            if (isConfig) {
                configRoot = p;
                recordHistory(configHistory, configDirCombo, p.toString());
                onConfigScanned();
            } else {
                repoRoot = p;
                recordHistory(repoHistory, repoDirCombo, p.toString());
                if (Files.isRegularFile(repoRoot.resolve("manifest.ini"))) {
                    loadExistingManifest();
                }
            }
        }
    }

    private void onConfigScanned() {
        if (configRoot == null) return;
        Path delFile = configRoot.resolve("files_to_delete.txt");
        if (Files.isRegularFile(delFile)) {
            try {
                for (String raw : Files.readAllLines(delFile, StandardCharsets.UTF_8)) {
                    String line = raw.trim();
                    if (!line.isEmpty() && !line.startsWith("#")) {
                        String norm = ManifestModel.normalizeRelPath(line);
                        currentStream().removals.putIfAbsent(norm, Messages.get("removals.source.file"));
                    }
                }
            } catch (IOException ignored) {
            }
        }
        Path configManifest = configRoot.resolve("manifest.ini");
        if (loadedBaseline == null && Files.isRegularFile(configManifest)) {
            try {
                loadedBaseline = ManifestModel.parse(configManifest);
            } catch (IOException ignored) {
            }
        }
        loadPrefsFromConfig();
        refreshAllTables();
    }

    private void loadExistingManifest() {
        String repoText = comboText(repoDirCombo);
        if (repoText.isBlank()) {
            JOptionPane.showMessageDialog(this, Messages.get("msg.selectRepoFirst"));
            return;
        }
        repoRoot = Paths.get(repoText);
        recordHistory(repoHistory, repoDirCombo, repoText);
        Path mf = repoRoot.resolve("manifest.ini");
        if (!Files.isRegularFile(mf)) {
            JOptionPane.showMessageDialog(this, Messages.format("msg.manifestNotFound", repoRoot));
            return;
        }
        try {
            model = ManifestModel.parse(mf);
            loadedBaseline = ManifestModel.parse(mf);
            pinnedToRepo.clear();
            activeStreamName = model.streams.keySet().iterator().next();
            if (configRoot != null) onConfigScanned();
            else loadPrefsFromConfig();
            refreshStreamControls();
            refreshAllTables();
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, Messages.format("msg.loadError", ex.getMessage()),
                    Messages.get("msg.errorTitle"), JOptionPane.ERROR_MESSAGE);
        }
    }

    private void loadPrefsFromConfig() {
        try {
            Map<String, String> localPrefs = configRoot != null
                    ? PrefsXmlHelper.readPrefs(configRoot.resolve("omegat.prefs"))
                    : Collections.emptyMap();
            Map<String, String> repoPrefs = repoRoot != null
                    ? PrefsXmlHelper.readPrefs(repoRoot.resolve("omegat.prefs"))
                    : Collections.emptyMap();
            prefsTableModel.load(localPrefs, repoPrefs);
        } catch (IOException ignored) {
        }
    }

    private void syncPrefsSelectionToStream() {
        StreamData s = currentStream();
        Map<String, String> selected = prefsTableModel.getSelectedPrefs();
        if (!selected.isEmpty() && s.installs.containsKey("omegat.prefs")) {
            try {
                s.installs.get("omegat.prefs").sha256 = ManifestModel.sha256(PrefsXmlHelper.buildPrefsXml(selected));
            } catch (IOException ignored) {
            }
        }
        refreshAllTables();
    }

    private void createNewStream(boolean duplicate) {
        String name = JOptionPane.showInputDialog(this, Messages.get("msg.newStreamPrompt"));
        if (name == null || name.isBlank()) return;
        name = name.trim();
        if (model.streams.containsKey(name)) {
            JOptionPane.showMessageDialog(this, Messages.format("msg.streamExists", name));
            return;
        }
        StreamData created = duplicate ? currentStream().copyAs(name) : new StreamData(name);
        if (!duplicate) created.inherits = activeStreamName;
        model.streams.put(name, created);
        activeStreamName = name;
        refreshStreamControls();
        refreshAllTables();
    }

    private void deleteCurrentStream() {
        if (model.streams.size() <= 1) {
            JOptionPane.showMessageDialog(this, Messages.get("msg.cannotDeleteLast"));
            return;
        }
        if (JOptionPane.showConfirmDialog(this, Messages.format("msg.confirmDeleteStream", activeStreamName),
                Messages.get("msg.confirmTitle"), JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION) {
            model.streams.remove(activeStreamName);
            activeStreamName = model.streams.keySet().iterator().next();
            refreshStreamControls();
            refreshAllTables();
        }
    }

    private void refreshStreamControls() {
        updatingControls = true;
        streamCombo.removeAllItems();
        for (String s : model.streams.keySet()) streamCombo.addItem(s);
        streamCombo.setSelectedItem(activeStreamName);
        baseUrlField.setText(model.baseUrl == null ? "" : model.baseUrl);
        updatingControls = false;
        refreshStreamFields();
    }

    private void refreshStreamFields() {
        updatingControls = true;
        StreamData s = currentStream();
        versionField.setText(s.version == null ? "" : s.version);
        inheritsCombo.removeAllItems();
        inheritsCombo.addItem(Messages.get("top.none"));
        for (String name : model.streams.keySet()) {
            if (!name.equals(activeStreamName)) inheritsCombo.addItem(name);
        }
        inheritsCombo.setSelectedItem(s.inherits == null || s.inherits.isBlank() ? Messages.get("top.none") : s.inherits);
        updatingControls = false;
    }

    private void refreshAllTables() {
        StreamData stream = currentStream();
        Map<String, EntryData> inherited = model.resolveInheritedInstalls(activeStreamName);
        Map<String, Path> localFiles = scanConfigFiles();

        Set<String> mappedVariantPaths = new LinkedHashSet<>();
        for (EntryData ed : stream.installs.values()) {
            if (ed.osSpecific) {
                for (OsVariant v : ed.osVariants.values()) {
                    if (v.repoPath != null && !v.repoPath.equals(ed.targetPath)) mappedVariantPaths.add(v.repoPath);
                }
            }
        }

        Set<String> displayPaths = new LinkedHashSet<>();
        for (String p : localFiles.keySet()) if (!mappedVariantPaths.contains(p)) displayPaths.add(p);
        for (String p : stream.installs.keySet()) if (!mappedVariantPaths.contains(p)) displayPaths.add(p);
        for (String p : inherited.keySet()) if (!mappedVariantPaths.contains(p)) displayPaths.add(p);

        List<FileRow> plugins = new ArrayList<>();
        List<FileRow> coreRows = new ArrayList<>();
        List<FileRow> settings = new ArrayList<>();
        List<String> scriptPaths = new ArrayList<>();
        List<FileRow> others = new ArrayList<>();

        for (String rel : displayPaths) {
            if (rel.startsWith("scripts/")) {
                scriptPaths.add(rel);
                continue;
            }
            FileRow row = buildFileRow(rel, localFiles.get(rel), stream.installs.get(rel), inherited.get(rel));
            List<FileRow> bucket;
            if (CORE_JAR_REL.equals(rel)) {
                row.pluginMeta = ManifestModel.readPluginMeta(row.localFile != null ? row.localFile : (repoRoot != null ? repoRoot.resolve(rel) : null));
                bucket = coreRows;
            } else if (rel.startsWith("plugins/")) {
                row.pluginMeta = ManifestModel.readPluginMeta(row.localFile != null ? row.localFile : (repoRoot != null ? repoRoot.resolve(rel) : null));
                bucket = plugins;
            } else if (!rel.contains("/")) {
                bucket = settings;
            } else {
                bucket = others;
            }
            bucket.add(row);
            appendOsChildRows(bucket, stream.installs.get(rel));
        }

        List<FileRow> scripts = buildScriptRows(scriptPaths, localFiles, stream, inherited);

        pluginsModel.setRows(plugins, this::onFileRowToggled);
        coreModel.setRows(coreRows, this::onFileRowToggled);
        settingsModel.setRows(settings, this::onFileRowToggled);
        scriptsModel.setRows(scripts, this::onFileRowToggled);
        otherModel.setRows(others, this::onFileRowToggled);

        updatePrefsTabVisibility();
        refreshDiffTable(localFiles);
        removalsModel.setEntries(stream.removals);
        updatePreview();
    }

    private List<FileRow> buildScriptRows(List<String> scriptPaths, Map<String, Path> localFiles,
                                          StreamData stream, Map<String, EntryData> inherited) {
        Map<String, List<String>> folderGroups = new LinkedHashMap<>();
        List<String> topLevel = new ArrayList<>();
        scriptPaths.sort(String::compareToIgnoreCase);

        for (String rel : scriptPaths) {
            int lastSlash = rel.lastIndexOf('/');
            if (lastSlash > "scripts/".length() - 1) {
                String folder = rel.substring(0, lastSlash);
                folderGroups.computeIfAbsent(folder, k -> new ArrayList<>()).add(rel);
            } else {
                topLevel.add(rel);
            }
        }

        List<FileRow> out = new ArrayList<>();
        for (Map.Entry<String, List<String>> entry : folderGroups.entrySet()) {
            String folder = entry.getKey();
            boolean collapsed = collapsedScriptFolders.contains(folder);
            int folderDepth = countSlashes(folder) - 1;
            FileRow header = new FileRow();
            header.isFolderRow = true;
            header.relPath = folder;
            header.displayPath = "    ".repeat(Math.max(0, folderDepth)) + (collapsed ? "▸ " : "▾ ") + folder + "/";
            out.add(header);

            if (!collapsed) {
                for (String rel : entry.getValue()) {
                    FileRow row = buildFileRow(rel, localFiles.get(rel), stream.installs.get(rel), inherited.get(rel));
                    row.displayPath = "    ".repeat(folderDepth + 1) + rel.substring(folder.length() + 1);
                    out.add(row);
                    appendOsChildRows(out, stream.installs.get(rel));
                }
            }
        }
        for (String rel : topLevel) {
            FileRow row = buildFileRow(rel, localFiles.get(rel), stream.installs.get(rel), inherited.get(rel));
            out.add(row);
            appendOsChildRows(out, stream.installs.get(rel));
        }
        return out;
    }

    private FileRow buildFileRow(String rel, Path local, EntryData own, EntryData parent) {
        String localHash = effectiveLocalHash(rel, local);
        FileRow row = new FileRow();
        row.relPath = rel;
        row.displayPath = rel;
        row.localFile = local;
        row.included = own != null;
        row.mode = own != null ? own.mode : (parent != null ? parent.mode : ManifestModel.defaultModeFor(rel));
        row.osSpecific = own != null && own.osSpecific;

        if (currentStream().removals.containsKey(rel)) {
            row.included = false;
            row.status = RowStatus.REMOVAL;
        } else if (isPinnedToRepo(activeStreamName, rel)) {
            row.included = true;
            row.status = RowStatus.PINNED;
        } else if (own != null) {
            if (local == null && !own.osSpecific) row.status = RowStatus.MISSING;
            else if (!localHash.isEmpty() && !own.sha256.isEmpty() && !localHash.equalsIgnoreCase(own.sha256)) row.status = RowStatus.MODIFIED;
            else row.status = RowStatus.UNCHANGED;
        } else if (parent != null) {
            row.status = RowStatus.INHERITED;
        } else {
            row.status = RowStatus.NEW;
        }
        return row;
    }

    private void appendOsChildRows(List<FileRow> bucket, EntryData own) {
        if (own == null || !own.osSpecific) return;
        for (String osKey : new String[]{"w", "m", "l"}) {
            OsVariant v = own.osVariants.get(osKey);
            if (v != null) {
                FileRow child = new FileRow();
                child.isChildRow = true;
                child.relPath = "    " + osKey + " → " + v.repoPath;
                child.displayPath = child.relPath;
                child.mode = v.mode;
                child.status = RowStatus.UNCHANGED;
                bucket.add(child);
            }
        }
    }

    private String effectiveLocalHash(String rel, Path local) {
        if ("omegat.prefs".equals(rel) && !prefsTableModel.getSelectedPrefs().isEmpty()) {
            try {
                return ManifestModel.sha256(PrefsXmlHelper.buildPrefsXml(prefsTableModel.getSelectedPrefs()));
            } catch (IOException ignored) {
            }
        }
        return hashOrEmpty(local);
    }

    private void refreshDiffTable(Map<String, Path> localFiles) {
        List<DiffRow> diffs = new ArrayList<>();
        StreamData cur = currentStream();
        Map<String, EntryData> curResolved = new LinkedHashMap<>(model.resolveInheritedInstalls(activeStreamName));
        curResolved.putAll(cur.installs);

        Map<String, EntryData> baseResolved = new LinkedHashMap<>();
        Map<String, String> baseRemovals = Collections.emptyMap();
        if (loadedBaseline != null && loadedBaseline.streams.containsKey(activeStreamName)) {
            baseResolved.putAll(loadedBaseline.resolveInheritedInstalls(activeStreamName));
            StreamData baseStream = loadedBaseline.streams.get(activeStreamName);
            baseResolved.putAll(baseStream.installs);
            baseRemovals = baseStream.removals;
        }

        // Check entries in baseline: removed, missing from disk, or modified
        for (EntryData baseEd : baseResolved.values()) {
            String path = baseEd.targetPath;
            if (!curResolved.containsKey(path)) {
                diffs.add(new DiffRow(path, RowStatus.MISSING, Messages.get("diff.removed")));
                continue;
            }
            if (isPinnedToRepo(activeStreamName, path)) {
                diffs.add(new DiffRow(path, RowStatus.PINNED, Messages.get("diff.pinned")));
                continue;
            }
            Path local = localFiles.get(path);
            if (local == null) {
                diffs.add(new DiffRow(path, RowStatus.MISSING, Messages.get("diff.missingLocal")));
            } else if (!baseEd.osSpecific) {
                String lh = effectiveLocalHash(path, local);
                if (!lh.isEmpty() && !lh.equalsIgnoreCase(baseEd.sha256)) {
                    diffs.add(new DiffRow(path, RowStatus.MODIFIED, Messages.get("diff.modified")));
                }
            }
        }

        // Check newly included entries in current stream not in baseline
        for (EntryData curEd : curResolved.values()) {
            if (!baseResolved.containsKey(curEd.targetPath)) {
                diffs.add(new DiffRow(curEd.targetPath, RowStatus.NEW, Messages.get("diff.added")));
            }
        }

        // Check newly added removals not yet in baseline
        for (String remPath : cur.removals.keySet()) {
            if (!baseRemovals.containsKey(remPath)) {
                diffs.add(new DiffRow(remPath, RowStatus.MISSING, Messages.get("diff.markedRemoval")));
            }
        }

        diffModel.setRows(diffs);
    }

    private void onFileRowToggled(FileRow row) {
        if (row.isChildRow || row.isFolderRow) return;
        applyFileRowState(currentStream(), row);
        refreshAllTables();
    }

    private void applyFileRowState(StreamData stream, FileRow row) {
        if (row.included) {
            stream.removals.remove(row.relPath);
            EntryData ed = stream.installs.computeIfAbsent(row.relPath, EntryData::new);
            ed.mode = row.mode;
            ed.sha256 = effectiveLocalHash(row.relPath, row.localFile);
            if (row.localFile != null && Files.isRegularFile(row.localFile)) ed.localSourceFile = row.localFile;
        } else {
            stream.installs.remove(row.relPath);
        }
    }

    private void configureOsMapping(FileRow row) {
        StreamData stream = currentStream();
        EntryData existing = stream.installs.getOrDefault(row.relPath, new EntryData(row.relPath));
        OsMappingDialog dlg = new OsMappingDialog(this, existing, configRoot, model.allUsedRepoPaths());
        dlg.setVisible(true);
        if (dlg.isConfirmed()) {
            try {
                EntryData mapped = dlg.buildEntry();
                stream.removals.remove(mapped.targetPath);
                for (OsVariant v : mapped.osVariants.values()) {
                    if (!v.repoPath.equals(mapped.targetPath)) stream.installs.remove(v.repoPath);
                }
                stream.installs.put(mapped.targetPath, mapped);
                refreshAllTables();
            } catch (IOException ex) {
                JOptionPane.showMessageDialog(this, ex.getMessage(), Messages.get("msg.errorTitle"), JOptionPane.ERROR_MESSAGE);
            }
        }
    }

    private void configureOverride(FileRow row) {
        StreamData stream = currentStream();
        OverrideDialog dlg = new OverrideDialog(this, row.relPath, row.mode, configRoot, model.allUsedRepoPaths());
        dlg.setVisible(true);
        if (dlg.isConfirmed()) {
            try {
                OverrideResult res = dlg.buildResult();
                if (res.removeOldPath != null) {
                    stream.installs.remove(res.removeOldPath);
                    stream.removals.put(res.removeOldPath, Messages.get("removals.source.manual"));
                }
                stream.removals.remove(res.newEntry.targetPath);
                stream.installs.put(res.newEntry.targetPath, res.newEntry);
                refreshAllTables();
            } catch (IOException ex) {
                JOptionPane.showMessageDialog(this, ex.getMessage(), Messages.get("msg.errorTitle"), JOptionPane.ERROR_MESSAGE);
            }
        }
    }

    private Map<String, Path> scanConfigFiles() {
        Map<String, Path> map = new LinkedHashMap<>();
        if (configRoot == null || !Files.isDirectory(configRoot)) return map;
        try {
            Path realRoot = configRoot.toRealPath();
            try (Stream<Path> walk = Files.walk(realRoot, FileVisitOption.FOLLOW_LINKS)) {
                walk.filter(Files::isRegularFile).sorted().forEach(p -> {
                    String rel = ManifestModel.normalizeRelPath(realRoot.relativize(p).toString());
                    if (rel.equals("manifest.ini") || rel.equals("files_to_delete.txt")
                            || rel.startsWith("logs/") || rel.endsWith(".bak")) {
                        return;
                    }
                    if (rel.startsWith("capstan_customizer/") && !rel.equals(CORE_JAR_REL)) {
                        return;
                    }
                    map.put(rel, p);
                });
            }
        } catch (IOException ignored) {
        }
        return map;
    }

    private Map<String, byte[]> buildExportPayloads() throws IOException {
        Map<String, byte[]> files = new LinkedHashMap<>();
        for (StreamData s : model.streams.values()) {
            for (EntryData ed : s.installs.values()) {
                if (ed.osSpecific) {
                    for (OsVariant v : ed.osVariants.values()) {
                        Path src = v.localSourceFile != null ? v.localSourceFile
                                : (configRoot != null ? configRoot.resolve(v.repoPath) : null);
                        byte[] data = resolveBytes(src, v.repoPath);
                        if (data != null) {
                            v.sha256 = ManifestModel.sha256(data);
                            files.put(v.repoPath, data);
                        }
                    }
                } else if (isPinnedToRepo(s.name, ed.targetPath) && repoRoot != null) {
                    Path repoFile = repoRoot.resolve(ed.targetPath);
                    if (Files.isRegularFile(repoFile)) {
                        byte[] data = Files.readAllBytes(repoFile);
                        EntryData baseEd = findBaselineEntry(s.name, ed.targetPath);
                        ed.sha256 = (baseEd != null && !baseEd.sha256.isEmpty()) ? baseEd.sha256 : ManifestModel.sha256(data);
                        files.put(ed.targetPath, data);
                    }
                } else if ("omegat.prefs".equals(ed.targetPath) && !prefsTableModel.getSelectedPrefs().isEmpty()) {
                    byte[] data = PrefsXmlHelper.buildPrefsXml(prefsTableModel.getSelectedPrefs());
                    ed.sha256 = ManifestModel.sha256(data);
                    files.put(ed.targetPath, data);
                } else {
                    Path src = ed.localSourceFile != null ? ed.localSourceFile
                            : (configRoot != null ? configRoot.resolve(ed.targetPath) : null);
                    byte[] data = resolveBytes(src, ed.targetPath);
                    if (data != null) {
                        ed.sha256 = ManifestModel.sha256(data);
                        files.put(ed.targetPath, data);
                    }
                }
            }
        }
        files.put("manifest.ini", model.serialize().getBytes(StandardCharsets.UTF_8));
        return files;
    }

    private byte[] resolveBytes(Path primary, String repoRel) throws IOException {
        if (primary != null && Files.isRegularFile(primary)) return Files.readAllBytes(primary);
        if (repoRoot != null) {
            Path fallback = repoRoot.resolve(repoRel);
            if (Files.isRegularFile(fallback)) return Files.readAllBytes(fallback);
        }
        return null;
    }

    private void syncToRepoFolder() {
        String repoText = comboText(repoDirCombo);
        if (repoText.isBlank()) {
            JOptionPane.showMessageDialog(this, Messages.get("msg.selectRepoFirst"));
            return;
        }
        repoRoot = Paths.get(repoText);
        recordHistory(repoHistory, repoDirCombo, repoText);
        boolean isGitRepo = GitHelper.isGitWorkingTree(repoRoot);
        if (isGitRepo) {
            GitHelper.GitResult st = GitHelper.statusPorcelain(repoRoot);
            if (st.isSuccess() && !st.output.isEmpty()) {
                JTextArea area = new JTextArea(st.output, 10, 50);
                area.setEditable(false);
                area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
                JPanel panel = new JPanel(new BorderLayout(6, 6));
                panel.add(new JLabel(Messages.get("msg.gitDirtyWarning")), BorderLayout.NORTH);
                panel.add(new JScrollPane(area), BorderLayout.CENTER);
                if (JOptionPane.showConfirmDialog(this, panel, Messages.get("msg.gitTitle"),
                        JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.YES_OPTION) {
                    return;
                }
            }
        }
        try {
            Map<String, byte[]> payloads = buildExportPayloads();
            List<Path> toDelete = new ArrayList<>();
            if (Files.isDirectory(repoRoot)) {
                Path realRepo = repoRoot.toRealPath();
                try (Stream<Path> walk = Files.walk(realRepo, FileVisitOption.FOLLOW_LINKS)) {
                    walk.filter(Files::isRegularFile).forEach(p -> {
                        String rel = ManifestModel.normalizeRelPath(realRepo.relativize(p).toString());
                        if (rel.startsWith(".git/") || rel.equals(".gitignore") || rel.equals("README.md")
                                || rel.equals("customizer-core.jar") || rel.equals(CORE_JAR_REL)) {
                            return;
                        }
                        if (!payloads.containsKey(rel)) toDelete.add(p);
                    });
                }
            }
            if (JOptionPane.showConfirmDialog(this,
                    Messages.format("msg.syncConfirm", payloads.size(), repoRoot, toDelete.size()),
                    Messages.get("msg.syncTitle"), JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) {
                return;
            }
            for (Map.Entry<String, byte[]> e : payloads.entrySet()) {
                Path target = repoRoot.resolve(e.getKey());
                Files.createDirectories(target.getParent());
                Files.write(target, e.getValue());
            }
            for (Path del : toDelete) Files.deleteIfExists(del);
            loadedBaseline = ManifestModel.parse(repoRoot.resolve("manifest.ini"));
            refreshAllTables();
            if (isGitRepo) {
                if (JOptionPane.showConfirmDialog(this, Messages.get("msg.syncDoneGitPrompt"),
                        Messages.get("msg.gitTitle"), JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION) {
                    openGitCommitDialog();
                }
            } else {
                JOptionPane.showMessageDialog(this, Messages.get("msg.syncDone"));
            }
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, Messages.format("msg.syncError", ex.getMessage()),
                    Messages.get("msg.errorTitle"), JOptionPane.ERROR_MESSAGE);
        }
    }

    private void openGitCommitDialog() {
        String repoText = comboText(repoDirCombo);
        if (repoText.isBlank()) {
            JOptionPane.showMessageDialog(this, Messages.get("msg.selectRepoFirst"));
            return;
        }
        repoRoot = Paths.get(repoText);
        if (!GitHelper.isGitAvailable()) {
            JOptionPane.showMessageDialog(this, Messages.get("msg.gitNotFound"),
                    Messages.get("msg.errorTitle"), JOptionPane.ERROR_MESSAGE);
            return;
        }
        if (!GitHelper.isGitWorkingTree(repoRoot)) {
            JOptionPane.showMessageDialog(this, Messages.get("msg.gitNotRepo"),
                    Messages.get("msg.gitTitle"), JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        GitHelper.GitResult st = GitHelper.statusShort(repoRoot);
        if (!st.isSuccess()) {
            JOptionPane.showMessageDialog(this, Messages.format("msg.gitError", st.output),
                    Messages.get("msg.errorTitle"), JOptionPane.ERROR_MESSAGE);
            return;
        }
        if (st.output.isEmpty()) {
            JOptionPane.showMessageDialog(this, Messages.get("msg.gitClean"),
                    Messages.get("msg.gitTitle"), JOptionPane.INFORMATION_MESSAGE);
            return;
        }

        String branch = GitHelper.getCurrentBranch(repoRoot);
        boolean hasRemote = GitHelper.hasRemote(repoRoot);

        JTextArea statusArea = new JTextArea(st.output, 12, 56);
        statusArea.setEditable(false);
        statusArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));

        String defaultMsg = "Update customization (" + activeStreamName + " " + versionField.getText().trim() + ")";
        JTextField msgField = new JTextField(defaultMsg, 44);
        JCheckBox pushBox = new JCheckBox(Messages.get("dialog.git.pushAfterCommit"), hasRemote);
        pushBox.setEnabled(hasRemote);

        JPanel panel = new JPanel(new BorderLayout(8, 8));
        JLabel header = new JLabel(Messages.format("dialog.git.header", branch.isEmpty() ? "HEAD" : branch));
        panel.add(header, BorderLayout.NORTH);
        JScrollPane sp = new JScrollPane(statusArea);
        sp.setPreferredSize(new Dimension(520, 220));
        panel.add(sp, BorderLayout.CENTER);

        JPanel bottom = new JPanel(new BorderLayout(6, 6));
        JPanel msgRow = new JPanel(new BorderLayout(6, 0));
        msgRow.add(new JLabel(Messages.get("dialog.git.message")), BorderLayout.WEST);
        msgRow.add(msgField, BorderLayout.CENTER);
        bottom.add(msgRow, BorderLayout.NORTH);
        bottom.add(pushBox, BorderLayout.SOUTH);
        panel.add(bottom, BorderLayout.SOUTH);

        if (JOptionPane.showConfirmDialog(this, panel, Messages.get("dialog.git.title"),
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) {
            return;
        }

        String commitMsg = msgField.getText().trim();
        if (commitMsg.isEmpty()) {
            JOptionPane.showMessageDialog(this, Messages.get("msg.gitEmptyMessage"),
                    Messages.get("msg.errorTitle"), JOptionPane.ERROR_MESSAGE);
            return;
        }

        GitHelper.GitResult addRes = GitHelper.stageAll(repoRoot);
        if (!addRes.isSuccess()) {
            JOptionPane.showMessageDialog(this, Messages.format("msg.gitError", addRes.output),
                    Messages.get("msg.errorTitle"), JOptionPane.ERROR_MESSAGE);
            return;
        }

        GitHelper.GitResult commitRes = GitHelper.commit(repoRoot, commitMsg);
        if (!commitRes.isSuccess()) {
            JOptionPane.showMessageDialog(this, Messages.format("msg.gitError", commitRes.output),
                    Messages.get("msg.errorTitle"), JOptionPane.ERROR_MESSAGE);
            return;
        }

        if (pushBox.isSelected()) {
            GitHelper.GitResult pushRes = GitHelper.push(repoRoot);
            if (!pushRes.isSuccess()) {
                JOptionPane.showMessageDialog(this, Messages.format("msg.gitPushError", pushRes.output),
                        Messages.get("msg.errorTitle"), JOptionPane.ERROR_MESSAGE);
                return;
            }
            JOptionPane.showMessageDialog(this, Messages.get("msg.gitCommitPushDone"),
                    Messages.get("msg.gitTitle"), JOptionPane.INFORMATION_MESSAGE);
        } else {
            JOptionPane.showMessageDialog(this, Messages.get("msg.gitCommitDone"),
                    Messages.get("msg.gitTitle"), JOptionPane.INFORMATION_MESSAGE);
        }
    }

    private void exportAsZip() {
        JFileChooser fc = new JFileChooser();
        fc.setSelectedFile(Paths.get("customization-" + currentStream().version + ".zip").toFile());
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        Path zipPath = fc.getSelectedFile().toPath();
        try {
            Map<String, byte[]> payloads = buildExportPayloads();
            try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zipPath))) {
                for (Map.Entry<String, byte[]> e : payloads.entrySet()) {
                    zos.putNextEntry(new ZipEntry(e.getKey()));
                    zos.write(e.getValue());
                    zos.closeEntry();
                }
            }
            JOptionPane.showMessageDialog(this, Messages.format("msg.zipDone", zipPath));
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, Messages.format("msg.zipError", ex.getMessage()),
                    Messages.get("msg.errorTitle"), JOptionPane.ERROR_MESSAGE);
        }
    }

    private void discoverLafs() {
        for (UIManager.LookAndFeelInfo info : UIManager.getInstalledLookAndFeels()) {
            availableLafs.put(info.getName(), info.getClassName());
        }
        String[][] extraLafs = {
                {"FlatLaf Light", "com.formdev.flatlaf.FlatLightLaf"},
                {"FlatLaf Dark", "com.formdev.flatlaf.FlatDarkLaf"},
                {"FlatLaf IntelliJ", "com.formdev.flatlaf.FlatIntelliJLaf"},
                {"FlatLaf Darcula", "com.formdev.flatlaf.FlatDarculaLaf"}
        };
        for (String[] laf : extraLafs) {
            try {
                Class.forName(laf[1]);
                availableLafs.putIfAbsent(laf[0], laf[1]);
            } catch (ClassNotFoundException ignored) {
            }
        }
    }

    private void applySavedLaf() {
        String saved = appPrefs.getProperty("laf", "");
        try {
            if (!saved.isBlank()) UIManager.setLookAndFeel(saved);
            else UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {
        }
    }

    private Path getPrefsFile() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        Path base;
        if (os.contains("win")) {
            String appData = System.getenv("APPDATA");
            base = appData != null ? Paths.get(appData) : Paths.get(System.getProperty("user.home"), "AppData", "Roaming");
        } else if (os.contains("mac")) {
            base = Paths.get(System.getProperty("user.home"), "Library", "Application Support");
        } else {
            String xdg = System.getenv("XDG_CONFIG_HOME");
            base = (xdg != null && !xdg.isBlank()) ? Paths.get(xdg) : Paths.get(System.getProperty("user.home"), ".config");
        }
        return base.resolve("capstan-manifest-builder").resolve("prefs.properties");
    }

    private void loadAppPrefs() {
        Path f = getPrefsFile();
        if (Files.isRegularFile(f)) {
            try (InputStream in = Files.newInputStream(f)) {
                appPrefs.load(in);
            } catch (IOException ignored) {
            }
        }
        loadHistoryList("configHistory", configHistory);
        loadHistoryList("repoHistory", repoHistory);
    }

    private void saveAppPrefs() {
        appPrefs.setProperty("configHistory", String.join("\n", configHistory));
        appPrefs.setProperty("repoHistory", String.join("\n", repoHistory));
        Path f = getPrefsFile();
        try {
            Files.createDirectories(f.getParent());
            try (OutputStream out = Files.newOutputStream(f)) {
                appPrefs.store(out, "cApStAn Manifest Builder Preferences");
            }
        } catch (IOException ignored) {
        }
    }

    private void loadHistoryList(String key, List<String> target) {
        target.clear();
        String raw = appPrefs.getProperty(key, "");
        if (!raw.isBlank()) {
            for (String line : raw.split("\\R")) {
                String t = line.trim();
                if (!t.isEmpty() && !target.contains(t)) target.add(t);
            }
        }
    }

    private void recordHistory(List<String> list, JComboBox<String> combo, String value) {
        list.remove(value);
        list.add(0, value);
        while (list.size() > MAX_HISTORY) list.remove(list.size() - 1);
        populateHistoryCombo(combo, list);
        combo.setSelectedItem(value);
        saveAppPrefs();
    }

    private static void populateHistoryCombo(JComboBox<String> combo, List<String> items) {
        combo.removeAllItems();
        for (String s : items) combo.addItem(s);
        if (items.isEmpty()) combo.setSelectedItem("");
    }

    private static String comboText(JComboBox<String> combo) {
        Object item = combo.getEditor().getItem();
        return item == null ? "" : item.toString().trim();
    }

    private String pinKey(String streamName, String relPath) {
        return streamName + "\0" + relPath;
    }

    private boolean isPinnedToRepo(String streamName, String relPath) {
        return pinnedToRepo.contains(pinKey(streamName, relPath));
    }

    private void setPinnedToRepo(String streamName, String relPath, boolean pinned) {
        if (pinned) {
            pinnedToRepo.add(pinKey(streamName, relPath));
            EntryData baseEd = findBaselineEntry(streamName, relPath);
            if (baseEd != null) {
                StreamData s = model.streams.computeIfAbsent(streamName, StreamData::new);
                s.removals.remove(relPath);
                s.installs.computeIfAbsent(relPath, k -> {
                    EntryData copy = new EntryData(baseEd.targetPath);
                    copy.mode = baseEd.mode;
                    copy.sha256 = baseEd.sha256;
                    return copy;
                });
            }
        } else {
            pinnedToRepo.remove(pinKey(streamName, relPath));
        }
    }

    private EntryData findBaselineEntry(String streamName, String relPath) {
        if (loadedBaseline == null || !loadedBaseline.streams.containsKey(streamName)) return null;
        Map<String, EntryData> resolved = new LinkedHashMap<>(loadedBaseline.resolveInheritedInstalls(streamName));
        resolved.putAll(loadedBaseline.streams.get(streamName).installs);
        return resolved.get(relPath);
    }

    private boolean canPinToRepo(String streamName, String relPath) {
        if (repoRoot == null) return false;
        EntryData baseEd = findBaselineEntry(streamName, relPath);
        if (baseEd == null || baseEd.osSpecific) return false;
        return Files.isRegularFile(repoRoot.resolve(relPath));
    }

    private void updatePreview() {
        previewArea.setText(model.serialize());
        previewArea.setCaretPosition(0);
    }

    private StreamData currentStream() {
        return model.streams.computeIfAbsent(activeStreamName, StreamData::new);
    }

    private static int countSlashes(String s) {
        int count = 0;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) == '/') count++;
        return count;
    }

    private static String hashOrEmpty(Path p) {
        if (p == null || !Files.isRegularFile(p)) return "";
        try { return ManifestModel.sha256(p); } catch (IOException ex) { return ""; }
    }

    private static boolean isDarkTheme() {
        Color bg = UIManager.getColor("Table.background");
        if (bg == null) return false;
        double lum = 0.299 * bg.getRed() + 0.587 * bg.getGreen() + 0.114 * bg.getBlue();
        return lum < 128.0;
    }

    private static Color bgChild() {
        return isDarkTheme() ? BG_CHILD_DARK : BG_CHILD_LIGHT;
    }

    private static Color bgFolder() {
        return isDarkTheme() ? BG_FOLDER_DARK : BG_FOLDER_LIGHT;
    }

    private static Color colorForStatus(RowStatus status) {
        boolean dark = isDarkTheme();
        switch (status) {
            case MODIFIED: return dark ? BG_MODIFIED_DARK : BG_MODIFIED_LIGHT;
            case NEW: return dark ? BG_NEW_DARK : BG_NEW_LIGHT;
            case MISSING: return dark ? BG_MISSING_DARK : BG_MISSING_LIGHT;
            case INHERITED: return dark ? BG_INHERITED_DARK : BG_INHERITED_LIGHT;
            case REMOVAL: return dark ? BG_REMOVAL_DARK : BG_REMOVAL_LIGHT;
            case PINNED: return dark ? BG_PINNED_DARK : BG_PINNED_LIGHT;
            default:
                Color tableBg = UIManager.getColor("Table.background");
                return tableBg != null ? tableBg : BG_UNCHANGED_LIGHT;
        }
    }

    private static String statusLabel(RowStatus status) {
        switch (status) {
            case UNCHANGED: return Messages.get("status.unchanged");
            case MODIFIED: return Messages.get("status.modified");
            case NEW: return Messages.get("status.new");
            case MISSING: return Messages.get("status.missing");
            case INHERITED: return Messages.get("status.inherited");
            case REMOVAL: return Messages.get("status.removal");
            case PINNED: return Messages.get("status.pinned");
            default: return status.name();
        }
    }

    private static DocumentListener simpleDocListener(Runnable r) {
        return new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { r.run(); }
            @Override public void removeUpdate(DocumentEvent e) { r.run(); }
            @Override public void changedUpdate(DocumentEvent e) { r.run(); }
        };
    }

    private enum RowStatus { UNCHANGED, MODIFIED, NEW, MISSING, INHERITED, REMOVAL, PINNED }

    private static final class FileRow {
        boolean included;
        boolean isChildRow;
        boolean isFolderRow;
        String relPath;
        String displayPath;
        Path localFile;
        String mode = "tracked";
        boolean osSpecific;
        RowStatus status = RowStatus.NEW;
        PluginMeta pluginMeta;
    }

    private interface RowToggleListener { void onChanged(FileRow row); }

    private static final class FileTableModel extends AbstractTableModel {
        private final boolean pluginCols;
        private List<FileRow> allRows = new ArrayList<>();
        private List<FileRow> rows = new ArrayList<>();
        private String filterText = "";
        private boolean selectedOnly = false;
        private RowToggleListener listener;

        FileTableModel(boolean pluginCols) { this.pluginCols = pluginCols; }
        void setRows(List<FileRow> rows, RowToggleListener listener) {
            this.allRows = rows;
            this.listener = listener;
            rebuildFiltered();
        }
        void applyFilter(String text, boolean selOnly) {
            this.filterText = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
            this.selectedOnly = selOnly;
            rebuildFiltered();
        }
        private void rebuildFiltered() {
            rows = new ArrayList<>();
            for (FileRow r : allRows) {
                if (selectedOnly && !r.included && !r.isFolderRow) continue;
                if (!filterText.isEmpty()) {
                    String hay = ((r.relPath == null ? "" : r.relPath) + " "
                            + (r.pluginMeta != null && r.pluginMeta.name != null ? r.pluginMeta.name : "")).toLowerCase(Locale.ROOT);
                    if (!hay.contains(filterText)) continue;
                }
                rows.add(r);
            }
            fireTableDataChanged();
        }
        void setAllVisibleSelected(boolean sel) {
            for (FileRow r : rows) {
                if (!r.isFolderRow && !r.isChildRow && r.included != sel) {
                    r.included = sel;
                    if (listener != null) listener.onChanged(r);
                }
            }
            fireTableDataChanged();
        }
        void setRowsSelected(int[] indices, boolean sel) {
            for (int idx : indices) {
                if (idx >= 0 && idx < rows.size()) {
                    FileRow r = rows.get(idx);
                    if (!r.isFolderRow && !r.isChildRow && r.included != sel) {
                        r.included = sel;
                        if (listener != null) listener.onChanged(r);
                    }
                }
            }
            fireTableDataChanged();
        }
        FileRow getRow(int r) { return rows.get(r); }
        int modeColumnIndex() { return pluginCols ? 5 : 2; }
        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return pluginCols ? 8 : 5; }

        @Override public String getColumnName(int col) {
            if (pluginCols) {
                switch (col) {
                    case 0: return Messages.get("col.inc");
                    case 1: return Messages.get("col.path");
                    case 2: return Messages.get("col.pluginName");
                    case 3: return Messages.get("col.version");
                    case 4: return Messages.get("col.author");
                    case 5: return Messages.get("col.strategy");
                    case 6: return Messages.get("col.os");
                    case 7: return Messages.get("col.status");
                }
            } else {
                switch (col) {
                    case 0: return Messages.get("col.inc");
                    case 1: return Messages.get("col.path");
                    case 2: return Messages.get("col.strategy");
                    case 3: return Messages.get("col.os");
                    case 4: return Messages.get("col.status");
                }
            }
            return "";
        }

        @Override public Class<?> getColumnClass(int col) { return col == 0 ? Boolean.class : String.class; }
        @Override public boolean isCellEditable(int row, int col) {
            FileRow fr = rows.get(row);
            return !fr.isChildRow && !fr.isFolderRow && (col == 0 || col == modeColumnIndex());
        }

        @Override public Object getValueAt(int row, int col) {
            FileRow fr = rows.get(row);
            if (fr.isFolderRow) {
                return col == 0 ? Boolean.FALSE : (col == 1 ? fr.displayPath : "");
            }
            if (fr.isChildRow) {
                if (col == 0) return Boolean.FALSE;
                if (col == 1) return fr.displayPath;
                if (col == modeColumnIndex()) return fr.mode;
                return "";
            }
            if (pluginCols) {
                switch (col) {
                    case 0: return fr.included;
                    case 1: return fr.displayPath;
                    case 2: return fr.pluginMeta != null ? fr.pluginMeta.name : "";
                    case 3: return fr.pluginMeta != null ? fr.pluginMeta.version : "";
                    case 4: return fr.pluginMeta != null ? fr.pluginMeta.author : "";
                    case 5: return fr.mode;
                    case 6: return fr.osSpecific ? "@" : "";
                    case 7: return statusLabel(fr.status);
                }
            } else {
                switch (col) {
                    case 0: return fr.included;
                    case 1: return fr.displayPath;
                    case 2: return fr.mode;
                    case 3: return fr.osSpecific ? "@" : "";
                    case 4: return statusLabel(fr.status);
                }
            }
            return "";
        }

        @Override public void setValueAt(Object val, int row, int col) {
            FileRow fr = rows.get(row);
            if (fr.isChildRow || fr.isFolderRow) return;
            if (col == 0) fr.included = Boolean.TRUE.equals(val);
            else if (col == modeColumnIndex()) fr.mode = String.valueOf(val);
            if (listener != null) listener.onChanged(fr);
        }
    }

    private static final class DiffRow {
        final String path;
        final RowStatus status;
        final String details;
        DiffRow(String path, RowStatus status, String details) { this.path = path; this.status = status; this.details = details; }
    }

    private static final class DiffTableModel extends AbstractTableModel {
        private List<DiffRow> allRows = new ArrayList<>();
        private List<DiffRow> rows = new ArrayList<>();
        private String filterText = "";
        private boolean showPinned = false;
        void setRows(List<DiffRow> rows) { this.allRows = rows; rebuildFiltered(); }
        void applyFilter(String text, boolean showPinned) {
            this.filterText = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
            this.showPinned = showPinned;
            rebuildFiltered();
        }
        private void rebuildFiltered() {
            rows = new ArrayList<>();
            for (DiffRow r : allRows) {
                if (r.status == RowStatus.PINNED && !showPinned) continue;
                if (!filterText.isEmpty()) {
                    String hay = ((r.path == null ? "" : r.path) + " " + (r.details == null ? "" : r.details)).toLowerCase(Locale.ROOT);
                    if (!hay.contains(filterText)) continue;
                }
                rows.add(r);
            }
            fireTableDataChanged();
        }
        DiffRow getRow(int r) { return rows.get(r); }
        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return 3; }
        @Override public String getColumnName(int col) {
            switch (col) {
                case 0: return Messages.get("col.path");
                case 1: return Messages.get("col.diffStatus");
                default: return Messages.get("col.diffDetails");
            }
        }
        @Override public Object getValueAt(int row, int col) {
            DiffRow dr = rows.get(row);
            return col == 0 ? dr.path : (col == 1 ? statusLabel(dr.status) : dr.details);
        }
    }

    private static final class RemovalsTableModel extends AbstractTableModel {
        private final List<Map.Entry<String, String>> allRows = new ArrayList<>();
        private final List<Map.Entry<String, String>> rows = new ArrayList<>();
        private String filterText = "";
        void setEntries(Map<String, String> map) {
            allRows.clear();
            List<String> keys = new ArrayList<>(map.keySet());
            Collections.sort(keys);
            for (String k : keys) allRows.add(Map.entry(k, map.get(k)));
            rebuildFiltered();
        }
        void applyFilter(String text) {
            this.filterText = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
            rebuildFiltered();
        }
        private void rebuildFiltered() {
            rows.clear();
            for (Map.Entry<String, String> e : allRows) {
                if (!filterText.isEmpty()) {
                    String hay = (e.getKey() + " " + e.getValue()).toLowerCase(Locale.ROOT);
                    if (!hay.contains(filterText)) continue;
                }
                rows.add(e);
            }
            fireTableDataChanged();
        }
        String getPath(int r) { return rows.get(r).getKey(); }
        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return 2; }
        @Override public String getColumnName(int col) {
            return col == 0 ? Messages.get("col.removalPath") : Messages.get("col.removalSource");
        }
        @Override public Object getValueAt(int row, int col) {
            return col == 0 ? rows.get(row).getKey() : rows.get(row).getValue();
        }
    }

    private static final class PrefRow {
        boolean selected;
        final String key;
        String value;
        final String repoValue;
        PrefRow(boolean selected, String key, String value, String repoValue) {
            this.selected = selected; this.key = key; this.value = value; this.repoValue = repoValue;
        }
    }

    private static final class PrefsTableModel extends AbstractTableModel {
        private final List<PrefRow> all = new ArrayList<>();
        private final List<PrefRow> visible = new ArrayList<>();
        Runnable onChange;

        void load(Map<String, String> local, Map<String, String> repo) {
            all.clear();
            Set<String> keys = new LinkedHashSet<>();
            keys.addAll(local.keySet());
            keys.addAll(repo.keySet());
            List<String> sorted = new ArrayList<>(keys);
            sorted.sort(Comparator.naturalOrder());
            for (String k : sorted) {
                all.add(new PrefRow(repo.containsKey(k), k,
                        local.containsKey(k) ? local.get(k) : repo.get(k), repo.getOrDefault(k, "")));
            }
            applyFilter("", false, false);
        }

        void applyFilter(String text, boolean selectedOnly, boolean colorsOnly) {
            String q = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
            visible.clear();
            for (PrefRow r : all) {
                if (selectedOnly && !r.selected) continue;
                if (colorsOnly && !r.key.toLowerCase(Locale.ROOT).contains("color")) continue;
                if (!q.isEmpty() && !r.key.toLowerCase(Locale.ROOT).contains(q)
                        && !r.value.toLowerCase(Locale.ROOT).contains(q)) continue;
                visible.add(r);
            }
            fireTableDataChanged();
        }

        void setAllVisibleSelected(boolean sel) {
            for (PrefRow r : visible) r.selected = sel;
            fireTableDataChanged();
        }

        void setRowsSelected(int[] rowIndices, boolean sel) {
            for (int r : rowIndices) {
                if (r >= 0 && r < visible.size()) {
                    visible.get(r).selected = sel;
                }
            }
            fireTableDataChanged();
        }

        void toggleVisible() {
            boolean allSel = !visible.isEmpty() && visible.stream().allMatch(r -> r.selected);
            setAllVisibleSelected(!allSel);
        }

        Map<String, String> getSelectedPrefs() {
            Map<String, String> out = new LinkedHashMap<>();
            for (PrefRow r : all) if (r.selected) out.put(r.key, r.value);
            return out;
        }

        @Override public int getRowCount() { return visible.size(); }
        @Override public int getColumnCount() { return 4; }
        @Override public String getColumnName(int col) {
            switch (col) {
                case 0: return Messages.get("col.inc");
                case 1: return Messages.get("col.prefKey");
                case 2: return Messages.get("col.exportValue");
                default: return Messages.get("col.repoValue");
            }
        }
        @Override public Class<?> getColumnClass(int col) { return col == 0 ? Boolean.class : String.class; }
        @Override public boolean isCellEditable(int row, int col) { return col == 0 || col == 2; }
        @Override public Object getValueAt(int row, int col) {
            PrefRow r = visible.get(row);
            return col == 0 ? r.selected : (col == 1 ? r.key : (col == 2 ? r.value : r.repoValue));
        }
        @Override public void setValueAt(Object val, int row, int col) {
            PrefRow r = visible.get(row);
            if (col == 0) r.selected = Boolean.TRUE.equals(val);
            else if (col == 2) r.value = String.valueOf(val);
            if (onChange != null) onChange.run();
        }
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> new ManifestBuilderApp().setVisible(true));
    }
}
