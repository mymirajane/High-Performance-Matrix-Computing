import java.awt.*;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Hashtable;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import javax.swing.*;
import javax.swing.border.TitledBorder;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;

/**
 * Laboratory GUI organised like an experiment:
 * <ol>
 *   <li><b>Problem</b>: what is multiplied (shapes, seeded data, shape check).</li>
 *   <li><b>Strategy and resources</b>: the independent variables (algorithm, scratch budget S, cutoff),
 *       with the plan they imply shown before anything runs.</li>
 *   <li><b>Measurement protocol</b>: the controls (warm-up runs, trials, modelled cache).</li>
 *   <li><b>Run</b>, then <b>results</b>: correctness verdict, runtime, scratch peak, traffic estimate,
 *       kept in a history table that can be exported as CSV.</li>
 * </ol>
 */
public class MatrixLabFrame extends JFrame {
    private static final long serialVersionUID = 1L;

    private static final String[] ALGOS = {
        MatrixAlgo.ALGO_STANDARD,
        MatrixAlgo.ALGO_PACKING,
        MatrixAlgo.ALGO_STRASSEN
    };
    private static final String[] CACHE_LABELS = {"48 KiB (L1d)", "256 KiB", "2 MiB (L2)"};
    private static final long[] CACHE_BYTES = {48L << 10, 256L << 10, 2L << 20};
    private static final int MAX_DIM = 1024;
    private static final String[] COLUMNS = {
        "#", "Algorithm", "m×k×n", "Data", "Budget S", "Plan derived from S", "Correctness", "Max error",
        "Runtime (median)", "min – max", "Scratch peak", "Peak / S", "Traffic est.", "Model cache"
    };

    // ---- 1. Problem: A is (aRows x aCols), B is (bRows x bCols); multiplication needs aCols == bRows.
    private JSpinner spinAr, spinAc, spinBr, spinBc, spinSeed;
    private JLabel lblShape;
    // ---- 2. Strategy and resources (independent variables)
    private JComboBox<String> comboAlgo, comboCutoff;
    private JSlider sliderBudget;
    private JLabel lblBudgetValue, lblPlanPreview;
    private JButton btnFitStrassen;
    // ---- 3. Measurement protocol (controls)
    private JSpinner spinWarmups, spinTrials;
    private JComboBox<String> comboCache;

    private JLabel lblSummary, lblStepStatus;
    private JPanel gridAWrapper, gridBWrapper, gridCWrapper;
    private DataMovementPanel dataPanel;
    private JTextField[][] fieldsA, fieldsB, fieldsC;
    private JTextArea txtTrace;
    private LiveChartPanel chartPanel;
    private DefaultTableModel tableModel;
    private JTable table;

    private static final Color COL_HIGHLIGHT_A = new Color(255, 243, 205); // Vàng nhạt
    private static final Color COL_HIGHLIGHT_B = new Color(207, 226, 255); // Xanh dương nhạt
    private static final Color COL_HIGHLIGHT_C = new Color(209, 231, 221); // Xanh lá nhạt
    private static final Color OK_GREEN = new Color(25, 135, 84);
    private static final Color WARN_AMBER = new Color(176, 112, 0);
    private static final Color BAD_RED = new Color(180, 40, 40);

    /** Up to this many rows/columns the matrices are shown as small editable cells; larger ones as heatmaps. */
    private static final int GRID_THRESHOLD = 6;
    private boolean isHeatmapMode = false;
    private MatrixHeatmapPanel heatmapA, heatmapB, heatmapC;
    private MatrixAlgo.DenseMatrix currentA, currentB, currentC;
    /** Copies of the generated data, to tell "seed N" from "edited by hand" in the history. */
    private double[] seededA, seededB;
    private long seededWith;
    /** Where A and B came from when loaded from a file: the file name and a copy to detect later edits. */
    private String loadedNameA, loadedNameB;
    private double[] loadedCopyA, loadedCopyB;
    private File lastDir;
    private JLabel lblDataNote;

    /** One row of the experiment log. */
    private static final class Record {
        final int id;
        final MatrixAlgo.RunResult res;
        final int m, k, n;
        final String data;
        final int warmups;

        Record(int id, MatrixAlgo.RunResult res, int m, int k, int n, String data, int warmups) {
            this.id = id;
            this.res = res;
            this.m = m;
            this.k = k;
            this.n = n;
            this.data = data;
            this.warmups = warmups;
        }
    }

    private final List<Record> history = new ArrayList<>();

    public MatrixLabFrame() {
        super("Interactive Matrix Multiplication Laboratory");
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        Dimension screen = Toolkit.getDefaultToolkit().getScreenSize();
        setSize(Math.min(UiScale.px(1420), screen.width * 96 / 100), Math.min(UiScale.px(920), screen.height * 92 / 100));
        setLocationRelativeTo(null);
        setLayout(new BorderLayout(6, 6));

        add(buildSetupPanel(), BorderLayout.NORTH);
        add(buildWorkspace(), BorderLayout.CENTER);

        rebuildGrids(3, 4, 4, 3);
        fillRandomMatrices();
        updatePlanPreview();
    }

    // ------------------------------------------------------------ experiment setup

    private JPanel buildSetupPanel() {
        JPanel row = new JPanel(new GridLayout(1, 4, 6, 0));
        row.setBorder(BorderFactory.createEmptyBorder(4, 6, 0, 6));
        row.add(buildProblemGroup());
        row.add(buildStrategyGroup());
        row.add(buildProtocolGroup());
        row.add(buildRunGroup());
        return row;
    }

    private static JPanel group(String title) {
        JPanel p = new JPanel(new GridBagLayout());
        p.setBorder(new TitledBorder(title));
        return p;
    }

    private static void addRow(JPanel p, int y, String label, JComponent... comps) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = y;
        c.insets = new Insets(2, 4, 2, 4);
        c.anchor = GridBagConstraints.WEST;
        c.gridx = 0;
        p.add(new JLabel(label), c);
        boolean allButtons = comps.length > 1;
        for (JComponent comp : comps) allButtons &= comp instanceof JButton;
        JPanel cell = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        if (comps.length == 1 && comps[0].getLayout() instanceof BorderLayout) {
            cell = (JPanel) comps[0];                                     // a BorderLayout row fills the cell
        } else if (allButtons) {
            cell = new JPanel(new GridLayout(1, comps.length, 4, 0));     // buttons share the width instead of wrapping out of sight
            for (JComponent comp : comps) cell.add(comp);
        } else {
            for (JComponent comp : comps) cell.add(comp);
        }
        c.gridx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        p.add(cell, c);
    }

    private static void addWide(JPanel p, int y, JComponent comp) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = y;
        c.gridx = 0;
        c.gridwidth = 2;
        c.insets = new Insets(2, 6, 2, 4);
        c.anchor = GridBagConstraints.WEST;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        p.add(comp, c);
    }

    /** 1 · Problem: shapes, data and the compatibility check. */
    private JPanel buildProblemGroup() {
        JPanel p = group("1 · Problem  (C = A × B)");
        spinAr = new JSpinner(new SpinnerNumberModel(3, 1, MAX_DIM, 1));
        spinAc = new JSpinner(new SpinnerNumberModel(4, 1, MAX_DIM, 1));
        spinBr = new JSpinner(new SpinnerNumberModel(4, 1, MAX_DIM, 1));
        spinBc = new JSpinner(new SpinnerNumberModel(3, 1, MAX_DIM, 1));
        spinSeed = new JSpinner(new SpinnerNumberModel(42, 0, Integer.MAX_VALUE, 1));
        lblShape = new WrapLabel(" ");

        JButton btnResize = new JButton("Apply shapes");
        btnResize.setToolTipText("Builds A and B with these dimensions and fills them from the seed.");
        btnResize.addActionListener(e -> {
            rebuildGrids(intOf(spinAr), intOf(spinAc), intOf(spinBr), intOf(spinBc));
            fillRandomMatrices();
            updatePlanPreview();
        });
        JButton btnRandom = new JButton("Regenerate");
        btnRandom.setToolTipText("Fills A and B from the seed: the same seed always gives the same matrices.");
        btnRandom.addActionListener(e -> {
            fillRandomMatrices();
            updatePlanPreview();
        });

        addRow(p, 0, "A  rows × cols", spinAr, new JLabel("×"), spinAc);
        addRow(p, 1, "B  rows × cols", spinBr, new JLabel("×"), spinBc);
        addRow(p, 2, "Seed", spinSeed);
        JButton btnLoadA = new JButton("Load A…");
        btnLoadA.setToolTipText("Reads A from a CSV / TXT file: one row per line, values separated by comma, semicolon, tab or space.");
        btnLoadA.addActionListener(e -> loadMatrixFromFile(true));
        JButton btnLoadB = new JButton("Load B…");
        btnLoadB.setToolTipText("Reads B from a CSV / TXT file: one row per line, values separated by comma, semicolon, tab or space.");
        btnLoadB.addActionListener(e -> loadMatrixFromFile(false));
        lblDataNote = small(" ");

        addRow(p, 3, "", btnResize, btnRandom);
        addRow(p, 4, "From file", btnLoadA, btnLoadB);
        addWide(p, 5, lblShape);
        addWide(p, 6, lblDataNote);
        return p;
    }

    /** 2 · Strategy and resources: the independent variables. */
    private JPanel buildStrategyGroup() {
        JPanel p = group("2 · Strategy & scratch budget  (independent variables)");
        comboAlgo = new JComboBox<>(ALGOS);
        comboAlgo.addActionListener(e -> updatePlanPreview());
        comboCutoff = new JComboBox<>(new String[]{"16", "32", "64", "128"});
        comboCutoff.setSelectedItem(String.valueOf(MatrixAlgo.DEFAULT_STRASSEN_CUTOFF));
        comboCutoff.setToolTipText("Strassen stops recursing when a block would become smaller than this.");
        comboCutoff.addActionListener(e -> updatePlanPreview());

        // Budget on a log2 scale: 2^3 = 8 B ... 2^23 = 8 MiB.
        sliderBudget = new JSlider(3, 23, 21);      // starts at 2 MiB, the low end of the brief's 2-8 MB range
        Hashtable<Integer, JLabel> ticks = new Hashtable<>();
        int[] at = {3, 13, 23};                 // 8 B, 8 KiB, 8 MiB: far enough apart not to overlap on a narrow slider
        for (int e : at) ticks.put(e, new JLabel(formatBytes(1L << e)));
        sliderBudget.setLabelTable(ticks);
        sliderBudget.setPaintLabels(true);
        sliderBudget.setPaintTicks(true);
        sliderBudget.setMajorTickSpacing(4);
        sliderBudget.setMinorTickSpacing(1);
        // Width is scaled by hand; the height comes from the look-and-feel so tick labels always fit.
        sliderBudget.setPreferredSize(new Dimension(UiScale.px(250), sliderBudget.getPreferredSize().height));
        lblBudgetValue = new JLabel(formatBytes(budgetBytes()));
        lblBudgetValue.setFont(lblBudgetValue.getFont().deriveFont(Font.BOLD));
        sliderBudget.addChangeListener(e -> {
            lblBudgetValue.setText(formatBytes(budgetBytes()));
            updatePlanPreview();
        });
        lblPlanPreview = new WrapLabel(" ");
        btnFitStrassen = new JButton();
        btnFitStrassen.setVisible(false);
        btnFitStrassen.addActionListener(e -> {
            Object target = btnFitStrassen.getClientProperty("targetExponent");
            if (target instanceof Integer) sliderBudget.setValue((Integer) target);
        });

        addRow(p, 0, "Algorithm", comboAlgo);
        // The slider shrinks with its panel (a FlowLayout cell would clip its right-hand tick label instead).
        JPanel sliderRow = new JPanel(new BorderLayout(6, 0));
        sliderRow.add(sliderBudget, BorderLayout.CENTER);
        sliderRow.add(lblBudgetValue, BorderLayout.EAST);
        sliderBudget.setMinimumSize(new Dimension(UiScale.px(120), sliderBudget.getPreferredSize().height));
        addRow(p, 1, "Scratch budget S", sliderRow);
        addRow(p, 2, "Strassen cutoff", comboCutoff);
        addWide(p, 3, lblPlanPreview);
        addWide(p, 4, btnFitStrassen);
        addWide(p, 5, small("S counts scratch only: A, B and C are storage and are not counted."));
        return p;
    }

    /** 3 · Measurement protocol: the controlled parameters. */
    private JPanel buildProtocolGroup() {
        JPanel p = group("3 · Measurement protocol  (controls)");
        spinWarmups = new JSpinner(new SpinnerNumberModel(2, 0, 10, 1));
        spinWarmups.setToolTipText("Untimed runs before measuring, so the JIT compiler has warmed up.");
        spinTrials = new JSpinner(new SpinnerNumberModel(5, 1, 25, 1));
        spinTrials.setToolTipText("Timed runs; the median is reported together with min and max.");
        comboCache = new JComboBox<>(CACHE_LABELS);
        comboCache.setSelectedIndex(2);
        comboCache.setToolTipText("Cache capacity assumed by the analytic memory-traffic model.");

        addRow(p, 0, "Warm-up runs", spinWarmups);
        addRow(p, 1, "Timed trials (median)", spinTrials);
        addRow(p, 2, "Modelled cache", comboCache);
        addWide(p, 3, small("Algorithms run one after another on the same A and B."));
        addWide(p, 4, small("Timer covers the multiplication only (arena allocated before)."));
        return p;
    }

    /** 4 · Run and the experiment log. */
    private JPanel buildRunGroup() {
        JPanel p = group("4 · Run");
        JButton btnRun = new JButton("Run selected algorithm");
        btnRun.setFont(btnRun.getFont().deriveFont(Font.BOLD));
        btnRun.addActionListener(e -> runSingleExperiment(false));
        JButton btnAnimate = new JButton("Animate steps");
        btnAnimate.setToolTipText("Runs the selected algorithm and replays which part of C is being computed.");
        btnAnimate.addActionListener(e -> runSingleExperiment(true));
        JButton btnCompareAll = new JButton("Compare all 3");
        btnCompareAll.setToolTipText("Runs the three algorithms on the same A, B and budget.");
        btnCompareAll.addActionListener(e -> compareAllAlgorithms());
        JButton btnExport = new JButton("Export log (CSV)");
        btnExport.addActionListener(e -> exportCsv());
        JButton btnClear = new JButton("Clear log");
        btnClear.addActionListener(e -> {
            history.clear();
            tableModel.setRowCount(0);
            chartPanel.clearResults();
            lblSummary.setText("Log cleared.");
        });

        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(3, 6, 3, 6);
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        c.gridx = 0;
        c.gridy = 0; p.add(btnRun, c);
        c.gridy = 1; p.add(btnCompareAll, c);
        c.gridy = 2; p.add(btnAnimate, c);
        JPanel logButtons = new JPanel(new GridLayout(1, 2, 4, 0));
        logButtons.add(btnExport);
        logButtons.add(btnClear);
        c.gridy = 3; p.add(logButtons, c);
        return p;
    }

    private static JLabel small(String text) {
        JLabel l = new WrapLabel("<html>" + text + "</html>");
        l.setFont(l.getFont().deriveFont(Font.PLAIN, l.getFont().getSize2D() * 11f / 12f));
        l.setForeground(Color.DARK_GRAY);
        return l;
    }

    private static int intOf(JSpinner s) {
        return ((Number) s.getValue()).intValue();
    }

    private long budgetBytes() {
        return 1L << sliderBudget.getValue();
    }

    private MatrixAlgo.Settings currentSettings() {
        MatrixAlgo.Settings st = new MatrixAlgo.Settings();
        st.strassenCutoff = Integer.parseInt((String) comboCutoff.getSelectedItem());
        st.warmups = intOf(spinWarmups);
        st.trials = intOf(spinTrials);
        st.modelCacheBytes = CACHE_BYTES[comboCache.getSelectedIndex()];
        return st;
    }

    /** Shows what the chosen budget implies for the chosen algorithm, before anything runs. */
    private void updatePlanPreview() {
        if (lblPlanPreview == null || currentA == null) return;
        try {
            MatrixAlgo.validateShapes(currentA, currentB);
            MatrixAlgo.Plan plan = MatrixAlgo.plan((String) comboAlgo.getSelectedItem(),
                    currentA.rows, currentA.cols, currentB.cols, budgetBytes(),
                    Integer.parseInt((String) comboCutoff.getSelectedItem()));
            if (dataPanel != null) dataPanel.setPlan(plan, (String) comboAlgo.getSelectedItem());
            long over = MatrixAlgo.overBudgetNeed(plan);
            if (over > 0) {
                lblPlanPreview.setForeground(WARN_AMBER);
                lblPlanPreview.setText("<html><b>⚠ Over budget:</b> Strassen needs " + formatBytes(over) + " &gt; S = "
                        + formatBytes(budgetBytes()) + ", so it will <b>not</b> run as Strassen. The plain i-k-j kernel runs instead "
                        + "(measured scratch 0 B; this is not a result of Strassen).</html>");
            } else {
                lblPlanPreview.setForeground(Color.BLACK);
                lblPlanPreview.setText("<html><b>Plan:</b> " + plan.description + "<br><b>Scratch needed:</b> "
                        + formatBytes(plan.scratchBytes) + " ≤ S = " + formatBytes(budgetBytes()) + "</html>");
            }
            offerStrassenBudget(plan);
        } catch (IllegalArgumentException ex) {
            if (btnFitStrassen != null) btnFitStrassen.setVisible(false);
            if (dataPanel != null) dataPanel.setPlan(null, "");
            lblPlanPreview.setForeground(BAD_RED);
            lblPlanPreview.setText("<html>" + ex.getMessage() + "</html>");
        }
    }

    /**
     * When Strassen cannot recurse only because S is too small, offers a one-click jump to the smallest
     * slider position (a power of two, up to 8 MiB) that allows one level, so "Scratch 0 B" is never a dead end.
     */
    private void offerStrassenBudget(MatrixAlgo.Plan plan) {
        btnFitStrassen.setVisible(false);
        if (plan.kind != MatrixAlgo.Kind.STRASSEN || plan.levels != 0) return;
        int cutoff = Integer.parseInt((String) comboCutoff.getSelectedItem());
        if (MatrixAlgo.maxLevels(plan.m, plan.k, plan.n, cutoff) == 0) return;      // the shape, not S, is the limit
        long need = MatrixAlgo.scratchElems(plan.m, plan.k, plan.n, 1) * Double.BYTES;
        for (int e = sliderBudget.getMinimum(); e <= sliderBudget.getMaximum(); e++) {
            if ((1L << e) >= need) {
                btnFitStrassen.putClientProperty("targetExponent", e);
                btnFitStrassen.setText("Raise S to " + formatBytes(1L << e) + " so Strassen can recurse");
                btnFitStrassen.setVisible(true);
                return;
            }
        }
    }

    // --------------------------------------------------------------------- workspace

    private JSplitPane buildWorkspace() {
        JPanel matricesPanel = new JPanel(new GridLayout(1, 3, 8, 0));
        gridAWrapper = new JPanel(new BorderLayout());
        gridBWrapper = new JPanel(new BorderLayout());
        gridCWrapper = new JPanel(new BorderLayout());
        matricesPanel.add(new JScrollPane(gridAWrapper));
        matricesPanel.add(new JScrollPane(gridBWrapper));
        matricesPanel.add(new JScrollPane(gridCWrapper));

        // The matrices are a compact strip; the freed space shows how the data is stored and fetched.
        matricesPanel.setPreferredSize(UiScale.dim(100, 168));
        dataPanel = new DataMovementPanel();
        JPanel leftStack = new JPanel(new BorderLayout(4, 4));
        leftStack.add(matricesPanel, BorderLayout.NORTH);
        JPanel dataBox = new JPanel(new BorderLayout());
        dataBox.setBorder(new TitledBorder("Storage and data movement"));
        dataBox.add(dataPanel, BorderLayout.CENTER);
        leftStack.add(dataBox, BorderLayout.CENTER);

        JPanel leftContainer = new JPanel(new BorderLayout(4, 4));
        leftContainer.add(leftStack, BorderLayout.CENTER);
        lblStepStatus = new JLabel(" ");
        lblStepStatus.setBorder(BorderFactory.createEmptyBorder(2, 8, 2, 8));
        leftContainer.add(lblStepStatus, BorderLayout.SOUTH);

        chartPanel = new LiveChartPanel();
        JSplitPane top = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, leftContainer, chartPanel);
        top.setResizeWeight(0.64);

        JSplitPane all = new JSplitPane(JSplitPane.VERTICAL_SPLIT, top, buildResultsPanel());
        all.setResizeWeight(0.68);
        return all;
    }

    private JPanel buildResultsPanel() {
        JPanel p = new JPanel(new BorderLayout(4, 4));
        p.setBorder(BorderFactory.createEmptyBorder(0, 6, 6, 6));

        lblSummary = new JLabel("No run yet. Pick a strategy and a budget, then press Run.");
        lblSummary.setFont(UiScale.font("SansSerif", Font.BOLD, 13));
        p.add(lblSummary, BorderLayout.NORTH);

        tableModel = new DefaultTableModel(COLUMNS, 0) {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        table = new JTable(tableModel) {
            private static final long serialVersionUID = 1L;

            @Override
            public String getToolTipText(java.awt.event.MouseEvent e) {
                int r = rowAtPoint(e.getPoint()), c = columnAtPoint(e.getPoint());
                return (r < 0 || c < 0) ? null : String.valueOf(getValueAt(r, c));
            }
        };
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        table.setRowHeight(Math.max(20, table.getFontMetrics(table.getFont()).getHeight() + 6));
        int[] widths = {30, 220, 110, 70, 80, 430, 150, 80, 110, 150, 180, 70, 90, 90};
        for (int i = 0; i < widths.length; i++) table.getColumnModel().getColumn(i).setPreferredWidth(UiScale.px(widths[i]));
        table.getColumnModel().getColumn(6).setCellRenderer(new DefaultTableCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            public Component getTableCellRendererComponent(JTable t, Object v, boolean sel, boolean foc, int r, int c) {
                Component comp = super.getTableCellRendererComponent(t, v, sel, foc, r, c);
                String s = String.valueOf(v);
                if (!sel) comp.setForeground(s.startsWith("EXACT") ? OK_GREEN : s.startsWith("WITHIN") ? WARN_AMBER : BAD_RED);
                return comp;
            }
        });

        DefaultTableCellRenderer overBudgetRenderer = new DefaultTableCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            public Component getTableCellRendererComponent(JTable t, Object v, boolean sel, boolean foc, int r, int c) {
                Component comp = super.getTableCellRendererComponent(t, v, sel, foc, r, c);
                String s = String.valueOf(v);
                if (!sel) comp.setForeground(s.contains("over budget") || s.contains("needs ") ? WARN_AMBER : t.getForeground());
                return comp;
            }
        };
        table.getColumnModel().getColumn(1).setCellRenderer(overBudgetRenderer);
        table.getColumnModel().getColumn(10).setCellRenderer(overBudgetRenderer);

        txtTrace = new JTextArea();
        txtTrace.setEditable(false);
        txtTrace.setFont(UiScale.font("Monospaced", Font.PLAIN, 12));

        JTextArea txtMethod = new JTextArea(methodText());
        txtMethod.setEditable(false);
        txtMethod.setLineWrap(true);
        txtMethod.setWrapStyleWord(true);
        txtMethod.setFont(UiScale.font("Monospaced", Font.PLAIN, 12));

        JTabbedPane tabs = new JTabbedPane();
        // An explicit (non-resource) font keeps every tab, selected or not, at the same size under GTK.
        Font tabFont = UIManager.getFont("Label.font");
        if (tabFont != null) tabs.setFont(new Font(tabFont.getFamily(), Font.PLAIN, tabFont.getSize()));
        tabs.addTab("Experiment log", new JScrollPane(table));
        tabs.addTab("Plan and computation trace", new JScrollPane(txtTrace));
        tabs.addTab("Method and environment", new JScrollPane(txtMethod));
        p.add(tabs, BorderLayout.CENTER);
        return p;
    }

    private static String methodText() {
        Runtime rt = Runtime.getRuntime();
        return String.join("\n",
            "PROBLEM      C = A·B with A (m×k) and B (k×n), dense, row-major double[]. If the inner dimensions differ the run is rejected.",
            "DATA         Integers in [-9, 9] from java.util.Random(seed): the same seed gives the same A and B, and every algorithm",
            "             receives the very same A and B. Cells edited by hand are marked 'edited' in the log.",
            "VARIABLES    Independent: algorithm, scratch budget S, Strassen cutoff, shape.  Controlled: seed, warm-up, trials, one thread.",
            "SCRATCH      Every temporary buffer except A, B and C is taken from one arena of at most S bytes (8 bytes per double;",
            "             JVM object headers are not counted). 'Scratch peak' is the arena's measured high-water mark. Exceeding S is",
            "             impossible: the arena throws instead. Parameters (panel width, k-chunk, Strassen depth) are derived from S.",
            "CORRECTNESS  EXACT = identical to the reference. With integer data every partial sum is below 81·k < 2^53, so any summation",
            "             order is exact. For non-integer data the documented tolerance is max|error| <= "
                    + MatrixAlgo.RELATIVE_TOLERANCE + " · max(1, max|C_ref|) (WITHIN TOLERANCE).",
            "RUNTIME      System.nanoTime around the multiplication only (the arena is allocated beforehand). W warm-up runs, then T timed",
            "             runs; the median is reported with min and max. Algorithms are run sequentially, never in parallel.",
            "TRAFFIC      Analytic estimate of the bytes moved between memory and a cache of the chosen capacity (64-byte lines, LRU,",
            "             write-back, no set conflicts). TrafficSimulator replays the real access pattern for a trace-driven check.",
            "",
            "ENVIRONMENT  " + System.getProperty("java.vendor") + " " + System.getProperty("java.version") + ", "
                    + System.getProperty("os.name") + " " + System.getProperty("os.arch") + ", "
                    + rt.availableProcessors() + " logical CPUs, max heap " + (rt.maxMemory() >> 20) + " MiB");
    }

    // ---------------------------------------------------------------------- matrices

    private void rebuildGrids(int aRows, int aCols, int bRows, int bCols) {
        currentA = new MatrixAlgo.DenseMatrix(aRows, aCols);
        currentB = new MatrixAlgo.DenseMatrix(bRows, bCols);
        currentC = new MatrixAlgo.DenseMatrix(aRows, bCols);

        if (aCols == bRows) {
            lblShape.setForeground(OK_GREEN);
            lblShape.setText(String.format("<html>✓ compatible: %d×%d · %d×%d → C is %d×%d</html>",
                    aRows, aCols, bRows, bCols, aRows, bCols));
        } else {
            lblShape.setForeground(BAD_RED);
            lblShape.setText(String.format("<html>✗ incompatible: columns of A (%d) ≠ rows of B (%d). Run will reject this.</html>",
                    aCols, bRows));
        }

        gridAWrapper.removeAll();
        gridBWrapper.removeAll();
        gridCWrapper.removeAll();

        int maxDim = Math.max(Math.max(aRows, aCols), Math.max(bRows, bCols));
        isHeatmapMode = maxDim > GRID_THRESHOLD;
        String modeTag = isHeatmapMode ? " (heatmap)" : " (editable)";

        gridAWrapper.setBorder(new TitledBorder("A " + aRows + "×" + aCols + modeTag));
        gridBWrapper.setBorder(new TitledBorder("B " + bRows + "×" + bCols + modeTag));
        gridCWrapper.setBorder(new TitledBorder("C " + aRows + "×" + bCols + " = A·B" + (isHeatmapMode ? " (heatmap)" : "")));

        if (isHeatmapMode) {
            fieldsA = fieldsB = fieldsC = null;
            heatmapA = new MatrixHeatmapPanel();
            heatmapB = new MatrixHeatmapPanel();
            heatmapC = new MatrixHeatmapPanel();
            heatmapC.setCellClickListener((r, c, val) ->
                highlightRegion(r, r + 1, c, c + 1,
                    String.format("Inspecting C[%d][%d] = %.4f (Row %d of A • Col %d of B)", r, c, val, r, c))
            );
            gridAWrapper.add(heatmapA, BorderLayout.CENTER);
            gridBWrapper.add(heatmapB, BorderLayout.CENTER);
            gridCWrapper.add(heatmapC, BorderLayout.CENTER);
        } else {
            heatmapA = heatmapB = heatmapC = null;
            fieldsA = createGrid(gridAWrapper, aRows, aCols, true, false);
            fieldsB = createGrid(gridBWrapper, bRows, bCols, true, false);
            fieldsC = createGrid(gridCWrapper, aRows, bCols, false, true);
        }

        chartPanel.clearResults();
        lblStepStatus.setText("Tip: click a cell of C, or use 'Animate steps', to see which row of A and column of B it uses.");
        revalidate();
        repaint();
    }

    /** Fixed-size cells: a 3x4 matrix stays 3x4 small cells instead of being stretched over the whole panel. */
    private static int cellW() { return UiScale.px(44); }
    private static int cellH() { return UiScale.px(24); }
    private static int cellGap() { return UiScale.px(3); }

    private JTextField[][] createGrid(JPanel wrapper, int rows, int cols, boolean editable, boolean isResult) {
        Font cellFont = UiScale.font("Monospaced", Font.PLAIN, 11);

        JPanel p = new JPanel(new GridLayout(rows, cols, cellGap(), cellGap()));
        p.setPreferredSize(new Dimension(cols * cellW() + (cols - 1) * cellGap(), rows * cellH() + (rows - 1) * cellGap()));
        JTextField[][] arr = new JTextField[rows][cols];
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                JTextField tf = new JTextField("0");
                tf.setFont(cellFont);
                tf.setMargin(new Insets(1, 1, 1, 1));
                tf.setHorizontalAlignment(JTextField.CENTER);
                tf.setEditable(editable);
                tf.setBackground(editable ? Color.WHITE : new Color(245, 245, 245));
                if (isResult) {
                    final int fr = r, fc = c;
                    tf.addFocusListener(new FocusAdapter() {
                        @Override
                        public void focusGained(FocusEvent e) {
                            highlightRegion(fr, fr + 1, fc, fc + 1,
                                    "Inspecting C[" + fr + "][" + fc + "] = dot(Row " + fr + " of A, Col " + fc + " of B)");
                        }
                    });
                }
                arr[r][c] = tf;
                p.add(tf);
            }
        }
        // FlowLayout keeps the grid at its preferred size and centres it
        JPanel holder = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 8));
        holder.add(p);
        wrapper.add(holder, BorderLayout.CENTER);
        return arr;
    }

    /** Integers are shown without decimals ("-12"), other values with two ("0.25"). */
    private static String cellText(double v) {
        return v == Math.rint(v) && Math.abs(v) < 1e9 ? String.format(Locale.ROOT, "%.0f", v) : String.format(Locale.ROOT, "%.2f", v);
    }

    /** Bounded integers in [-9, 9] drawn from the seed: the same seed always yields the same A and B. */
    private void fillRandomMatrices() {
        seededWith = ((Number) spinSeed.getValue()).longValue();
        Random rnd = new Random(seededWith);
        MatrixAlgo.fillRandomInts(currentA, rnd);
        MatrixAlgo.fillRandomInts(currentB, rnd);
        for (int i = 0; i < currentC.data.length; i++) currentC.data[i] = 0.0;
        seededA = currentA.data.clone();
        seededB = currentB.data.clone();
        loadedNameA = loadedNameB = null;
        loadedCopyA = loadedCopyB = null;
        refreshMatrixViews();
        updateDataNote();
    }

    /** Pushes the current A, B and C into the heatmaps or the editable cells. */
    private void refreshMatrixViews() {
        if (isHeatmapMode) {
            heatmapA.setMatrix(currentA);
            heatmapB.setMatrix(currentB);
            heatmapC.setMatrix(currentC);
        } else {
            for (int r = 0; r < currentA.rows; r++)
                for (int c = 0; c < currentA.cols; c++) fieldsA[r][c].setText(cellText(currentA.get(r, c)));
            for (int r = 0; r < currentB.rows; r++)
                for (int c = 0; c < currentB.cols; c++) fieldsB[r][c].setText(cellText(currentB.get(r, c)));
            for (int r = 0; r < currentC.rows; r++)
                for (int c = 0; c < currentC.cols; c++) fieldsC[r][c].setText(cellText(currentC.get(r, c)));
        }
        clearHighlights();
        chartPanel.clearResults(); // the chart compares algorithms on the current A and B only
    }

    /** Loads A or B from a CSV / TXT file; the other matrix is kept as it is. */
    private void loadMatrixFromFile(boolean intoA) {
        String name = intoA ? "A" : "B";
        try {
            syncInputsFromUI(); // keep hand edits of the other matrix
        } catch (IllegalArgumentException ex) {
            JOptionPane.showMessageDialog(this, ex.getMessage(), "Cannot load " + name, JOptionPane.ERROR_MESSAGE);
            return;
        }
        JFileChooser fc = new JFileChooser(lastDir);
        fc.setDialogTitle("Load matrix " + name + " from a CSV / TXT file");
        fc.setFileFilter(new FileNameExtensionFilter("Matrix text files (*.csv, *.txt, *.tsv, *.dat)", "csv", "txt", "tsv", "dat"));
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        loadMatrixFile(intoA, fc.getSelectedFile());
    }

    /** Reads {@code file} into A or B (also used by tests and scripts); shows a dialog if the file is not a matrix. */
    void loadMatrixFile(boolean intoA, File file) {
        String name = intoA ? "A" : "B";
        lastDir = file.getParentFile();
        MatrixAlgo.DenseMatrix loaded;
        setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        try {
            loaded = MatrixIO.read(file.toPath(), MAX_DIM);
        } catch (MatrixIO.FormatException ex) {
            JOptionPane.showMessageDialog(this, file.getName() + ": " + ex.getMessage(),
                    "Not a valid matrix file", JOptionPane.ERROR_MESSAGE);
            return;
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, "Cannot read " + file.getName() + ": " + ex.getMessage(),
                    "Cannot load " + name, JOptionPane.ERROR_MESSAGE);
            return;
        } finally {
            setCursor(Cursor.getDefaultCursor());
        }

        double[] keep = (intoA ? currentB : currentA).data.clone();
        int ar = intoA ? loaded.rows : currentA.rows, ac = intoA ? loaded.cols : currentA.cols;
        int br = intoA ? currentB.rows : loaded.rows, bc = intoA ? currentB.cols : loaded.cols;
        spinAr.setValue(ar);
        spinAc.setValue(ac);
        spinBr.setValue(br);
        spinBc.setValue(bc);
        rebuildGrids(ar, ac, br, bc);
        System.arraycopy(loaded.data, 0, (intoA ? currentA : currentB).data, 0, loaded.data.length);
        System.arraycopy(keep, 0, (intoA ? currentB : currentA).data, 0, keep.length);
        if (intoA) {
            loadedNameA = file.getName();
            loadedCopyA = loaded.data.clone();
        } else {
            loadedNameB = file.getName();
            loadedCopyB = loaded.data.clone();
        }
        refreshMatrixViews();
        updateDataNote();
        updatePlanPreview();
        lblStepStatus.setText("Loaded " + name + " (" + loaded.rows + "×" + loaded.cols + ") from " + file.getName()
                + "; the other matrix was kept.");
    }

    private static String originOf(double[] now, double[] seeded, long seed, String fileName, double[] fileCopy) {
        if (Arrays.equals(now, seeded)) return "seed " + seed;
        if (fileName != null && Arrays.equals(now, fileCopy)) return fileName;
        return "edited";
    }

    /** "seed 42" when both come from the seed, otherwise where each matrix came from. */
    private String dataLabel() {
        String a = originOf(currentA.data, seededA, seededWith, loadedNameA, loadedCopyA);
        String b = originOf(currentB.data, seededB, seededWith, loadedNameB, loadedCopyB);
        return a.equals(b) ? a : "A: " + a + " · B: " + b;
    }

    /** States how the result will be checked, which depends on the data (see MatrixAlgo.exactRegime). */
    private void updateDataNote() {
        if (lblDataNote == null || currentA == null) return;
        String how = MatrixAlgo.exactRegime(currentA, currentB)
                ? "integer values in the exact range: results are compared with ==."
                : "non-integer or very large values: results are compared with a relative tolerance of 1e-9.";
        lblDataNote.setText("<html>Data " + dataLabel() + " — " + how + "</html>");
    }

    private void syncInputsFromUI() {
        if (isHeatmapMode) return;
        for (int i = 0; i < fieldsA.length; i++) {
            for (int j = 0; j < fieldsA[0].length; j++) {
                try {
                    currentA.set(i, j, Double.parseDouble(fieldsA[i][j].getText().trim()));
                } catch (NumberFormatException ex) {
                    throw new IllegalArgumentException("Invalid number in A[" + i + "][" + j + "]");
                }
            }
        }
        for (int i = 0; i < fieldsB.length; i++) {
            for (int j = 0; j < fieldsB[0].length; j++) {
                try {
                    currentB.set(i, j, Double.parseDouble(fieldsB[i][j].getText().trim()));
                } catch (NumberFormatException ex) {
                    throw new IllegalArgumentException("Invalid number in B[" + i + "][" + j + "]");
                }
            }
        }
    }

    private void writeMatrixC(MatrixAlgo.DenseMatrix C) {
        this.currentC = C;
        if (isHeatmapMode) {
            heatmapC.setMatrix(C);
        } else {
            for (int i = 0; i < C.rows; i++)
                for (int j = 0; j < C.cols; j++) fieldsC[i][j].setText(cellText(C.get(i, j)));
        }
    }

    private void clearHighlights() {
        if (dataPanel != null) dataPanel.clearStep();
        if (isHeatmapMode) {
            if (heatmapA != null) heatmapA.clearHighlight();
            if (heatmapB != null) heatmapB.clearHighlight();
            if (heatmapC != null) heatmapC.clearHighlight();
        } else if (fieldsA != null) {
            for (JTextField[] row : fieldsA) for (JTextField tf : row) tf.setBackground(Color.WHITE);
            for (JTextField[] row : fieldsB) for (JTextField tf : row) tf.setBackground(Color.WHITE);
            for (JTextField[] row : fieldsC) for (JTextField tf : row) tf.setBackground(new Color(245, 245, 245));
        }
    }

    private void highlightRegion(int r0, int r1, int c0, int c1, String statusText) {
        if (isHeatmapMode) {
            heatmapA.setHighlightRegion(r0, r1, 0, currentA.cols, new Color(255, 193, 7, 130));
            heatmapB.setHighlightRegion(0, currentB.rows, c0, c1, new Color(13, 110, 253, 130));
            heatmapC.setHighlightRegion(r0, r1, c0, c1, new Color(25, 135, 84, 150), statusText);
        } else {
            clearHighlights();
            for (int r = r0; r < r1 && r < fieldsA.length; r++)
                for (int t = 0; t < fieldsA[0].length; t++) fieldsA[r][t].setBackground(COL_HIGHLIGHT_A);
            for (int t = 0; t < fieldsB.length; t++)
                for (int c = c0; c < c1 && c < fieldsB[0].length; c++) fieldsB[t][c].setBackground(COL_HIGHLIGHT_B);
            for (int r = r0; r < r1 && r < fieldsC.length; r++)
                for (int c = c0; c < c1 && c < fieldsC[0].length; c++) fieldsC[r][c].setBackground(COL_HIGHLIGHT_C);
        }
        lblStepStatus.setText(statusText);
        if (dataPanel != null) dataPanel.setStep(r0, r1, c0, c1);
    }

    // ------------------------------------------------------------------------ running

    private static String formatNanos(long ns) {
        if (ns >= 1_000_000_000L) return String.format(Locale.ROOT, "%.2f s", ns / 1e9);
        if (ns >= 1_000_000L) return String.format(Locale.ROOT, "%.2f ms", ns / 1e6);
        return String.format(Locale.ROOT, "%.1f µs", ns / 1e3);
    }

    private static String formatBytes(long bytes) {
        return LiveChartPanel.formatBytes(bytes);
    }

    private static String verdictText(MatrixAlgo.RunResult r) {
        switch (r.verdict()) {
            case EXACT: return "EXACT ✓";
            case WITHIN_TOLERANCE: return "WITHIN TOLERANCE ✓";
            default: return "MISMATCH ✗";
        }
    }

    /** Rejects incompatible shapes with a clear message. Returns false if the run must not start. */
    private boolean checkShapes() {
        try {
            MatrixAlgo.validateShapes(currentA, currentB);
            return true;
        } catch (IllegalArgumentException ex) {
            JOptionPane.showMessageDialog(this, ex.getMessage(), "Incompatible shapes", JOptionPane.ERROR_MESSAGE);
            return false;
        }
    }

    private void record(MatrixAlgo.RunResult res, int m, int k, int n, String data, int warmups) {
        Record rec = new Record(history.size() + 1, res, m, k, n, data, warmups);
        history.add(rec);
        double ratio = res.budgetBytes > 0 ? 100.0 * res.scratchBytes / res.budgetBytes : 0.0;
        tableModel.addRow(new Object[]{
            rec.id, res.overBudgetNeedBytes > 0 ? res.algoName + " ⚠ over budget" : res.algoName,
            m + "×" + k + "×" + n, data, formatBytes(res.budgetBytes), res.plan,
            verdictText(res), String.format(Locale.ROOT, "%.3e", res.numericalError),
            formatNanos(res.runtimeNanos), formatNanos(res.runtimeMinNanos) + " – " + formatNanos(res.runtimeMaxNanos),
            res.overBudgetNeedBytes > 0 ? "0 B (needs " + formatBytes(res.overBudgetNeedBytes) + " > S)" : formatBytes(res.scratchBytes),
            String.format(Locale.ROOT, "%.1f%%", ratio),
            formatBytes(res.trafficModelBytes), formatBytes(res.modelCacheBytes)
        });
        table.scrollRectToVisible(table.getCellRect(tableModel.getRowCount() - 1, 0, true));
    }

    private String summaryOf(MatrixAlgo.RunResult res) {
        return String.format(Locale.ROOT,
            "[%s]  %s  ·  %s (median of %d)  ·  scratch peak %s of S = %s  ·  traffic est. %s",
            res.algoName, verdictText(res), formatNanos(res.runtimeNanos), res.trials,
            formatBytes(res.scratchBytes), formatBytes(res.budgetBytes), formatBytes(res.trafficModelBytes))
            + (res.overBudgetNeedBytes > 0
                ? "  ·  OVER BUDGET: Strassen needs " + formatBytes(res.overBudgetNeedBytes) + " > S, so the plain kernel ran"
                : "");
    }

    private void runSingleExperiment(boolean animate) {
        try {
            syncInputsFromUI();
            if (!checkShapes()) return;
            final MatrixAlgo.DenseMatrix matA = currentA;
            final MatrixAlgo.DenseMatrix matB = currentB;
            final String algo = (String) comboAlgo.getSelectedItem();
            final long budget = budgetBytes();
            final MatrixAlgo.Settings settings = currentSettings();
            final String data = dataLabel();
            final long ops = (long) matA.rows * matA.cols * matB.cols;
            final boolean recordTrace = ops <= 5000;

            setControlsEnabled(false);
            lblStepStatus.setText("Running " + algo + "...");

            new SwingWorker<ExperimentPayload, Void>() {
                @Override
                protected ExperimentPayload doInBackground() {
                    List<Object[]> steps = new ArrayList<>();
                    MatrixAlgo.ProgressListener listener = animate
                            ? (r0, r1, c0, c1, note) -> steps.add(new Object[]{r0, r1, c0, c1, note})
                            : null;

                    MatrixAlgo.RunResult res = MatrixAlgo.runExperiment(
                            algo, matA, matB, budget, settings, recordTrace, listener);
                    return new ExperimentPayload(res, steps);
                }

                @Override
                protected void done() {
                    try {
                        ExperimentPayload payload = get();
                        MatrixAlgo.RunResult res = payload.result;

                        writeMatrixC(res.C);
                        txtTrace.setText("Plan: " + res.plan + "\n\n" + (recordTrace
                                ? res.trace
                                : "[Trace suppressed for large matrix (" + ops + " ops) to preserve accurate runtime measurement]"));
                        txtTrace.setCaretPosition(0);

                        record(res, matA.rows, matA.cols, matB.cols, data, settings.warmups);
                        lblSummary.setText(summaryOf(res));
                        chartPanel.updateResult(res);

                        if (animate && !payload.steps.isEmpty()) {
                            playAnimation(payload.steps);
                        } else {
                            lblStepStatus.setText("Completed " + res.algoName + ".");
                        }
                    } catch (Exception ex) {
                        showExecutionError(ex);
                    } finally {
                        setControlsEnabled(true);
                    }
                }
            }.execute();
        } catch (Exception ex) {
            setControlsEnabled(true);
            JOptionPane.showMessageDialog(this, ex.getMessage(), "Input Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void showExecutionError(Exception ex) {
        Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
        JOptionPane.showMessageDialog(
                MatrixLabFrame.this, cause.getMessage(), "Execution Error", JOptionPane.ERROR_MESSAGE);
    }

    /** Runs the three algorithms one after another (not in parallel, so they do not disturb each other's timing). */
    private void compareAllAlgorithms() {
        try {
            syncInputsFromUI();
            if (!checkShapes()) return;
            final MatrixAlgo.DenseMatrix matA = currentA;
            final MatrixAlgo.DenseMatrix matB = currentB;
            final long budget = budgetBytes();
            final MatrixAlgo.Settings settings = currentSettings();
            final String selectedAlgo = (String) comboAlgo.getSelectedItem();
            final String data = dataLabel();
            final long ops = (long) matA.rows * matA.cols * matB.cols;
            final boolean recordTrace = ops <= 5000;

            setControlsEnabled(false);
            lblStepStatus.setText("Running the 3 algorithms one after another on the same A and B...");

            new SwingWorker<Map<String, MatrixAlgo.RunResult>, String>() {
                @Override
                protected Map<String, MatrixAlgo.RunResult> doInBackground() {
                    Map<String, MatrixAlgo.RunResult> results = new LinkedHashMap<>();
                    for (int i = 0; i < ALGOS.length; i++) {
                        publish("Running " + ALGOS[i] + " (" + (i + 1) + "/" + ALGOS.length + ")...");
                        results.put(ALGOS[i], MatrixAlgo.runExperiment(
                                ALGOS[i], matA, matB, budget, settings, recordTrace, null));
                    }
                    return results;
                }

                @Override
                protected void process(List<String> chunks) {
                    lblStepStatus.setText(chunks.get(chunks.size() - 1));
                }

                @Override
                protected void done() {
                    try {
                        Map<String, MatrixAlgo.RunResult> results = get();
                        StringBuilder summaryTrace = new StringBuilder();
                        MatrixAlgo.RunResult fastest = null;

                        chartPanel.clearResults(); // a comparison is only meaningful within one configuration
                        for (Map.Entry<String, MatrixAlgo.RunResult> entry : results.entrySet()) {
                            String algo = entry.getKey();
                            MatrixAlgo.RunResult res = entry.getValue();
                            chartPanel.updateResult(res);
                            record(res, matA.rows, matA.cols, matB.cols, data, settings.warmups);
                            if (fastest == null || res.runtimeNanos < fastest.runtimeNanos) fastest = res;

                            summaryTrace.append("=== ").append(algo).append(" ===\nPlan: ").append(res.plan).append('\n');
                            if (recordTrace) {
                                summaryTrace.append(res.trace);
                            }
                            summaryTrace.append('\n');

                            if (algo.equals(selectedAlgo)) {
                                writeMatrixC(res.C);
                            }
                        }

                        if (!recordTrace) {
                            summaryTrace.append("[Per-step trace suppressed for large matrix (")
                                    .append(ops).append(" ops) to preserve accurate runtime measurement]\n");
                        }
                        txtTrace.setText(summaryTrace.toString());
                        txtTrace.setCaretPosition(0);
                        lblSummary.setText(String.format(Locale.ROOT,
                            "Compared 3 algorithms on the same A, B and S = %s  ·  fastest: %s (%s)  ·  see the experiment log for correctness, scratch and traffic",
                            formatBytes(budget), fastest.algoName + (fastest.overBudgetNeedBytes > 0
                                    ? " ⚠ over budget, ran as the plain kernel" : ""), formatNanos(fastest.runtimeNanos)));
                        lblStepStatus.setText("Comparison completed for all 3 algorithms (same A and B).");
                    } catch (Exception ex) {
                        showExecutionError(ex);
                    } finally {
                        setControlsEnabled(true);
                    }
                }
            }.execute();
        } catch (Exception ex) {
            setControlsEnabled(true);
            JOptionPane.showMessageDialog(this, ex.getMessage(), "Input Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void exportCsv() {
        if (history.isEmpty()) {
            JOptionPane.showMessageDialog(this, "The experiment log is empty.", "Export", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        JFileChooser fc = new JFileChooser();
        fc.setSelectedFile(new File("matrix_lab_log.csv"));
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        StringBuilder sb = new StringBuilder();
        sb.append("id,algorithm,m,k,n,data,budget_bytes,plan,verdict,max_error,runtime_median_ns,runtime_min_ns,runtime_max_ns,")
          .append("trials,warmups,scratch_peak_bytes,traffic_model_bytes,model_cache_bytes\n");
        for (Record r : history) {
            MatrixAlgo.RunResult x = r.res;
            sb.append(r.id).append(',').append(csv(x.algoName)).append(',').append(r.m).append(',').append(r.k).append(',')
              .append(r.n).append(',').append(csv(r.data)).append(',').append(x.budgetBytes).append(',').append(csv(x.plan))
              .append(',').append(x.verdict()).append(',').append(String.format(Locale.ROOT, "%.6e", x.numericalError))
              .append(',').append(x.runtimeNanos).append(',').append(x.runtimeMinNanos).append(',').append(x.runtimeMaxNanos)
              .append(',').append(x.trials).append(',').append(r.warmups).append(',').append(x.scratchBytes)
              .append(',').append(x.trafficModelBytes).append(',').append(x.modelCacheBytes).append('\n');
        }
        try {
            Files.write(fc.getSelectedFile().toPath(), sb.toString().getBytes(StandardCharsets.UTF_8));
            lblSummary.setText("Exported " + history.size() + " rows to " + fc.getSelectedFile().getName());
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, ex.getMessage(), "Export failed", JOptionPane.ERROR_MESSAGE);
        }
    }

    private static String csv(String s) {
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }

    private void setControlsEnabled(boolean enabled) {
        setEnabledRecursive(getContentPane(), enabled);
    }

    /** Enables or disables inputs and buttons, but never the result views (table, trace, charts, matrices). */
    private void setEnabledRecursive(Container container, boolean enabled) {
        for (Component c : container.getComponents()) {
            if (c instanceof JButton || c instanceof JSpinner || c instanceof JComboBox || c instanceof JSlider) {
                c.setEnabled(enabled);
            } else if (c instanceof Container && !(c instanceof JTable) && !(c instanceof JTextField)) {
                setEnabledRecursive((Container) c, enabled);
            }
        }
    }

    private void playAnimation(List<Object[]> steps) {
        final int[] idx = {0};
        // Giới hạn tối đa 120 khung hình để animation không kéo dài quá lâu trên ma trận lớn
        int stride = Math.max(1, steps.size() / 120);
        Timer timer = new Timer(120, null);
        timer.addActionListener(e -> {
            if (idx[0] >= steps.size()) {
                timer.stop();
                lblStepStatus.setText("Animation complete.");
                return;
            }
            Object[] s = steps.get(idx[0]);
            idx[0] += stride;
            highlightRegion((int) s[0], (int) s[1], (int) s[2], (int) s[3], (String) s[4]);
        });
        timer.start();
    }

    private static final class ExperimentPayload {
        final MatrixAlgo.RunResult result;
        final List<Object[]> steps;

        ExperimentPayload(MatrixAlgo.RunResult result, List<Object[]> steps) {
            this.result = result;
            this.steps = steps;
        }
    }
}
