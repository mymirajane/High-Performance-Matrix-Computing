import java.awt.*;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.text.ParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.swing.*;
import javax.swing.border.TitledBorder;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;

public class MatrixLabFrame extends JFrame {
    private JSpinner spinARows, spinACols, spinBRows, spinBCols, spinSeed, spinWarmups, spinTrials;
    private JComboBox<String> comboAlgo;
    private JSlider sliderBudget;
    private JLabel lblBudgetValue, lblSummary, lblStepStatus;
    private DefaultTableModel tableModel;
    private JTable table;
    private int runCounter = 0;

    private JPanel gridAWrapper, gridBWrapper, gridCWrapper;
    private JTextField[][] fieldsA, fieldsB, fieldsC;
    private JTextArea txtTrace;
    private LiveChartPanel chartPanel;
    private StoragePanel storagePanel;
    /** The matrices exactly as the seed produced them, to tell "seed 42" from "edited by hand". */
    private double[] seededA, seededB;
    private long seededWith;

    private static final Color COL_HIGHLIGHT_A = new Color(255, 243, 205); // Vàng nhạt
    private static final Color COL_HIGHLIGHT_B = new Color(207, 226, 255); // Xanh dương nhạt
    private static final Color COL_HIGHLIGHT_C = new Color(209, 231, 221); // Xanh lá nhạt

    private static final Color OK_GREEN = new Color(25, 135, 84);
    private static final Color WARN_AMBER = new Color(176, 112, 0);
    private static final Color BAD_RED = new Color(180, 40, 40);
    /** Documented tolerance for data that is not integer (cells edited by hand): max|error| <= 1e-9 * max(1, max|C|). */
    private static final double RELATIVE_TOLERANCE = 1e-9;
    private static final String[] COLUMNS = {
        "#", "Algorithm", "m×k×n", "Data", "Budget S", "Plan (what the algorithm does with S)", "Correctness", "Max error",
        "Runtime (median)", "min – max", "Scratch", "Scratch / S", "Reads", "Writes", "Copies", "Reads ÷ minimum"
    };

    private static final int GRID_THRESHOLD = 15;
    private boolean isHeatmapMode = false;
    private MatrixHeatmapPanel heatmapA, heatmapB, heatmapC;
    private MatrixAlgo.DenseMatrix currentA, currentB, currentC;

    public MatrixLabFrame() {
        super("Interactive Matrix Multiplication Laboratory");
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        setSize(1280, 940);
        setLocationRelativeTo(null);
        setLayout(new BorderLayout(8, 8));

        add(buildControlBar(), BorderLayout.NORTH);
        add(buildCenterWorkspace(), BorderLayout.CENTER);
        add(buildBottomPanel(), BorderLayout.SOUTH);

        rebuildGrids(3, 4, 3);
        fillRandomMatrices();
        refreshStorage();
    }

    private JPanel buildControlBar() {
        // Row 1: the shapes of A and B.  Row 2: the data (seed) and the timing protocol.  Row 3: the strategy and the runs.
        JPanel row1 = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 4));
        JPanel row2 = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 4));
        JPanel row3 = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 4));

        spinARows = new JSpinner(new SpinnerNumberModel(3, 1, 10000, 1));
        spinACols = new JSpinner(new SpinnerNumberModel(4, 1, 10000, 1));
        spinBRows = new JSpinner(new SpinnerNumberModel(4, 1, 10000, 1));
        spinBCols = new JSpinner(new SpinnerNumberModel(3, 1, 10000, 1));
        spinBRows.setToolTipText("Must equal the columns of A (k = k'), otherwise A x B is not defined and the shapes are rejected.");

        spinSeed = new JSpinner(new SpinnerNumberModel(42, 0, Integer.MAX_VALUE, 1));
        spinSeed.setToolTipText("A and B are drawn from two independent streams of this seed (integers in [-9, 9]). "
                + "The same seed and shapes always give the same matrices; changing it regenerates them.");
        spinSeed.addChangeListener(e -> {
            fillRandomMatrices();
            chartPanel.clearResults();
            storagePanel.clearResults();
            refreshStorage();
        });

        JButton btnResize = new JButton("Set Dimensions");
        btnResize.addActionListener(e -> {
            try {
                validateDimensionInputs();
                rebuildGrids((int) spinARows.getValue(), (int) spinACols.getValue(), (int) spinBCols.getValue());
                fillRandomMatrices();
                chartPanel.clearResults();
                storagePanel.clearResults();
                refreshStorage();
            } catch (IllegalArgumentException ex) {
                JOptionPane.showMessageDialog(this, ex.getMessage(), "Input Error", JOptionPane.ERROR_MESSAGE);
            }
        });

        JButton btnRandom = new JButton("Regenerate");
        btnRandom.setToolTipText("Refills A and B from the seed (discards manual edits).");
        btnRandom.addActionListener(e -> {
            fillRandomMatrices();
            chartPanel.clearResults();
            storagePanel.clearResults();
            refreshStorage();
        });

        comboAlgo = new JComboBox<>(new String[]{
            "Standard Reference",
            "Column Packing (Exact)",
            "Strassen"
        });
        comboAlgo.addActionListener(e -> refreshStorage());

        sliderBudget = new JSlider(8, 16384, 128);
        sliderBudget.setPreferredSize(new Dimension(150, 26));
        lblBudgetValue = new JLabel("128 B");
        sliderBudget.addChangeListener(e -> {
            lblBudgetValue.setText(sliderBudget.getValue() + " B");
            refreshStorage();
            if (!sliderBudget.getValueIsAdjusting() && sliderBudget.isEnabled()) {
                runSingleExperiment(false);
            }
        });

        spinWarmups = new JSpinner(new SpinnerNumberModel(2, 0, 20, 1));
        spinWarmups.setToolTipText("Untimed runs before measuring, so the JIT compiler has compiled the hot loops.");
        spinTrials = new JSpinner(new SpinnerNumberModel(5, 1, 99, 1));
        spinTrials.setToolTipText("Timed runs; the runtime shown is their median (min and max are shown next to it).");

        JButton btnRun = new JButton("Run");
        btnRun.setFont(btnRun.getFont().deriveFont(Font.BOLD));
        btnRun.addActionListener(e -> runSingleExperiment(false));

        JButton btnAnimate = new JButton("Animate Steps");
        btnAnimate.addActionListener(e -> runSingleExperiment(true));

        JButton btnCompareAll = new JButton("Compare All 3");
        btnCompareAll.setToolTipText("Runs the three algorithms one after another (never in parallel) on the same A and B.");
        btnCompareAll.addActionListener(e -> compareAllAlgorithms());

        row1.add(new JLabel("Shapes:"));
        row1.add(new JLabel("A rows (m):")); row1.add(spinARows);
        row1.add(new JLabel("A columns (k):")); row1.add(spinACols);
        row1.add(new JLabel("B rows (k'):")); row1.add(spinBRows);
        row1.add(new JLabel("B columns (n):")); row1.add(spinBCols);
        row1.add(btnResize);

        row2.add(new JLabel("Data:"));
        row2.add(new JLabel("Seed")); row2.add(spinSeed);
        row2.add(btnRandom);
        row2.add(new JSeparator(SwingConstants.VERTICAL));
        row2.add(new JLabel("Timing:"));
        row2.add(new JLabel("warm-up")); row2.add(spinWarmups);
        row2.add(new JLabel("trials")); row2.add(spinTrials);

        row3.add(new JLabel("Strategy:"));
        row3.add(new JLabel("Algorithm")); row3.add(comboAlgo);
        row3.add(new JLabel("Scratch budget S")); row3.add(sliderBudget); row3.add(lblBudgetValue);
        row3.add(new JSeparator(SwingConstants.VERTICAL));
        row3.add(btnRun);
        row3.add(btnAnimate);
        row3.add(btnCompareAll);

        JPanel top = new JPanel();
        top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
        top.setBorder(BorderFactory.createEtchedBorder());
        top.add(row1);
        top.add(row2);
        top.add(row3);
        return top;
    }

    /** Commits what is typed in the four shape spinners and rejects shapes for which A x B is not defined (k != k'). */
    private void validateDimensionInputs() {
        try {
            spinARows.commitEdit();
            spinACols.commitEdit();
            spinBRows.commitEdit();
            spinBCols.commitEdit();
        } catch (ParseException ex) {
            throw new IllegalArgumentException("Enter whole-number dimensions between 1 and 10000.", ex);
        }

        int aCols = (int) spinACols.getValue();
        int bRows = (int) spinBRows.getValue();
        if (aCols != bRows) {
            throw new IllegalArgumentException(String.format(
                    "Cannot multiply these matrices: A has %d columns, but B has %d rows. "
                            + "A's columns (k) must equal B's rows (k').", aCols, bRows));
        }
    }

    private JSplitPane buildCenterWorkspace() {
        JPanel matricesPanel = new JPanel(new GridLayout(1, 3, 10, 0));
        gridAWrapper = new JPanel(new BorderLayout());
        gridBWrapper = new JPanel(new BorderLayout());
        gridCWrapper = new JPanel(new BorderLayout());

        matricesPanel.add(new JScrollPane(gridAWrapper));
        matricesPanel.add(new JScrollPane(gridBWrapper));
        matricesPanel.add(new JScrollPane(gridCWrapper));

        storagePanel = new StoragePanel();

        JPanel leftContainer = new JPanel(new BorderLayout(4, 4));
        leftContainer.add(matricesPanel, BorderLayout.CENTER);
        lblStepStatus = new JLabel("Tip: Click any cell in Matrix C or press 'Animate Steps' to highlight active calculation region.");
        lblStepStatus.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        JPanel leftSouth = new JPanel(new BorderLayout());
        leftSouth.add(storagePanel, BorderLayout.CENTER);
        leftSouth.add(lblStepStatus, BorderLayout.SOUTH);
        leftContainer.add(leftSouth, BorderLayout.SOUTH);

        chartPanel = new LiveChartPanel();

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, leftContainer, chartPanel);
        split.setResizeWeight(0.68);
        return split;
    }

    private JPanel buildBottomPanel() {
        JPanel bottom = new JPanel(new BorderLayout(4, 4));
        bottom.setBorder(BorderFactory.createEmptyBorder(0, 8, 8, 8));

        lblSummary = new JLabel("No run yet. Pick a strategy and a budget, then press Run.");
        lblSummary.setFont(lblSummary.getFont().deriveFont(Font.BOLD));
        bottom.add(lblSummary, BorderLayout.NORTH);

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
        FontMetrics fm = table.getFontMetrics(table.getFont());
        table.setRowHeight(Math.max(20, fm.getHeight() + 6));
        double scale = Math.max(1.0, table.getFont().getSize2D() / 12.0);
        int[] widths = {30, 180, 100, 100, 70, 330, 130, 80, 110, 150, 170, 90, 80, 80, 80, 110};
        for (int i = 0; i < widths.length; i++) table.getColumnModel().getColumn(i).setPreferredWidth((int) Math.round(widths[i] * scale));

        table.getColumnModel().getColumn(6).setCellRenderer(new DefaultTableCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            public Component getTableCellRendererComponent(JTable t, Object v, boolean sel, boolean foc, int r, int c) {
                Component comp = super.getTableCellRendererComponent(t, v, sel, foc, r, c);
                String text = String.valueOf(v);
                if (!sel) comp.setForeground(text.startsWith("EXACT") ? OK_GREEN : text.startsWith("WITHIN") ? WARN_AMBER : BAD_RED);
                return comp;
            }
        });
        DefaultTableCellRenderer exceedsRenderer = new DefaultTableCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            public Component getTableCellRendererComponent(JTable t, Object v, boolean sel, boolean foc, int r, int c) {
                Component comp = super.getTableCellRendererComponent(t, v, sel, foc, r, c);
                String text = String.valueOf(v);
                if (!sel) comp.setForeground(text.contains("exceeds S") || text.contains("> S") ? WARN_AMBER : t.getForeground());
                return comp;
            }
        };
        table.getColumnModel().getColumn(1).setCellRenderer(exceedsRenderer);
        table.getColumnModel().getColumn(10).setCellRenderer(exceedsRenderer);

        txtTrace = new JTextArea();
        txtTrace.setEditable(false);
        txtTrace.setLineWrap(true);
        txtTrace.setWrapStyleWord(true);
        txtTrace.setFont(new Font("Monospaced", Font.PLAIN, 12));

        JTextArea txtMethod = new JTextArea(methodText());
        txtMethod.setEditable(false);
        txtMethod.setLineWrap(true);
        txtMethod.setWrapStyleWord(true);
        txtMethod.setFont(new Font("Monospaced", Font.PLAIN, 12));

        JTabbedPane tabs = new JTabbedPane();
        // An explicit (non-resource) font keeps every tab, selected or not, at the same size under GTK.
        Font tabFont = UIManager.getFont("Label.font");
        if (tabFont != null) tabs.setFont(new Font(tabFont.getFamily(), Font.PLAIN, tabFont.getSize()));
        tabs.addTab("Experiment log", new JScrollPane(table));
        tabs.addTab("Plan and computation trace", new JScrollPane(txtTrace));
        tabs.addTab("Method and environment", new JScrollPane(txtMethod));
        bottom.add(tabs, BorderLayout.CENTER);

        bottom.setPreferredSize(new Dimension(1200, fm.getHeight() * 14 + 24));
        return bottom;
    }

    private static String methodText() {
        Runtime rt = Runtime.getRuntime();
        return String.join("\n",
            "PROBLEM      C = A·B with A (m×k) and B (k'×n), dense, row-major double[]. If k differs from k' the run is rejected.",
            "DATA         Integers in [-9, 9]. A and B come from two independent streams (SplitMix64) of the seed, so the same seed and",
            "             shapes always give the same A and B, and every algorithm receives the very same A and B. Cells edited by",
            "             hand are marked 'edited by hand' in the log.",
            "VARIABLES    Independent: algorithm, scratch budget S, shape.  Controlled: seed, warm-up, trials, one thread.",
            "SCRATCH      Packing: the panel (w columns of B, w·k·8 B) is chosen so that it fits in S; if even one column does not fit,",
            "             B is copied in k-chunks. Standard needs none. Strassen is NOT limited by S: it pads to a power of two and",
            "             allocates new matrices at every level. Its 'Scratch' is the estimate 2·pad²·8 + m·n·8 B and the log marks",
            "             it 'exceeds S' when that estimate is larger than S (temporaries come on top of the estimate).",
            "CORRECTNESS  EXACT = identical to the standard triple loop. With integer data every partial sum is below 81·k < 2^53, so",
            "             any summation order is exact. For non-integer data (hand-edited cells) the tolerance is max|error| <=",
            "             1e-9 · max(1, max|C|) (WITHIN TOLERANCE).",
            "RUNTIME      System.nanoTime around the multiplication only. W untimed warm-up runs, then T timed runs with no trace, no",
            "             listener and no counting; the median is reported with min and max. Algorithms run one after another.",
            "DATA MOVE    Element reads, writes and copies counted by the algorithm itself in one extra untimed run (one element =",
            "             one double). 'Reads ÷ minimum' compares the reads with reading A and B once (m·k + k·n). The cache is not",
            "             modelled, so these are accesses, not memory traffic.",
            "",
            "ENVIRONMENT  " + System.getProperty("java.vendor") + " " + System.getProperty("java.version") + ", "
                    + System.getProperty("os.name") + " " + System.getProperty("os.arch") + ", "
                    + rt.availableProcessors() + " logical CPUs, max heap " + (rt.maxMemory() >> 20) + " MiB");
    }

    private void rebuildGrids(int m, int k, int n) {
        currentA = new MatrixAlgo.DenseMatrix(m, k);
        currentB = new MatrixAlgo.DenseMatrix(k, n);
        currentC = new MatrixAlgo.DenseMatrix(m, n);

        gridAWrapper.removeAll();
        gridBWrapper.removeAll();
        gridCWrapper.removeAll();

        isHeatmapMode = (m > GRID_THRESHOLD || k > GRID_THRESHOLD || n > GRID_THRESHOLD);
        String modeTag = isHeatmapMode ? " [Heatmap View]" : " [Editable Grid]";

        gridAWrapper.setBorder(new TitledBorder("Matrix A (" + m + "x" + k + ")" + modeTag));
        gridBWrapper.setBorder(new TitledBorder("Matrix B (" + k + "x" + n + ")" + modeTag));
        gridCWrapper.setBorder(new TitledBorder("Output C (" + m + "x" + n + ")" + modeTag));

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
            fieldsA = createGrid(gridAWrapper, m, k, true, false);
            fieldsB = createGrid(gridBWrapper, k, n, true, false);
            fieldsC = createGrid(gridCWrapper, m, n, false, true);
        }

        revalidate();
        repaint();
    }

    private JTextField[][] createGrid(JPanel wrapper, int rows, int cols, boolean editable, boolean isResult) {
        int maxDim = Math.max(rows, cols);
        int gap = maxDim > 10 ? 1 : 4;
        int fontSize = maxDim > 12 ? 10 : 12;
        Font cellFont = new Font("Monospaced", Font.PLAIN, fontSize);

        JPanel p = new JPanel(new GridLayout(rows, cols, gap, gap));
        p.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        JTextField[][] arr = new JTextField[rows][cols];
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                JTextField tf = new JTextField("0", 3);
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
        wrapper.add(p, BorderLayout.CENTER);
        return arr;
    }

    /** Fills A and B from the seed (A: stream 0, B: stream 1) and clears C. The same seed always gives the same matrices. */
    private void fillRandomMatrices() {
        seededWith = ((Number) spinSeed.getValue()).longValue();
        MatrixAlgo.fillSeeded(currentA, seededWith, 0);
        MatrixAlgo.fillSeeded(currentB, seededWith, 1);
        for (int i = 0; i < currentC.data.length; i++) currentC.data[i] = 0.0;
        seededA = currentA.data.clone();
        seededB = currentB.data.clone();

        if (isHeatmapMode) {
            heatmapA.setMatrix(currentA);
            heatmapB.setMatrix(currentB);
            heatmapC.setMatrix(currentC);
        } else {
            for (int r = 0; r < currentA.rows; r++)
                for (int c = 0; c < currentA.cols; c++) fieldsA[r][c].setText(String.format("%.0f", currentA.get(r, c)));
            for (int r = 0; r < currentB.rows; r++)
                for (int c = 0; c < currentB.cols; c++) fieldsB[r][c].setText(String.format("%.0f", currentB.get(r, c)));
            for (int r = 0; r < currentC.rows; r++)
                for (int c = 0; c < currentC.cols; c++) fieldsC[r][c].setText("0.00");
        }
        clearHighlights();
    }

    /** "seed 42", or "edited by hand" once any cell differs from what the seed produced (call after syncInputsFromUI). */
    private String dataLabel() {
        boolean same = Arrays.equals(currentA.data, seededA) && Arrays.equals(currentB.data, seededB);
        return same ? "seed " + seededWith : "edited by hand (seed " + seededWith + " no longer describes the data)";
    }

    private void refreshStorage() {
        if (storagePanel == null || currentA == null) return;
        storagePanel.setProblem(currentA.rows, currentA.cols, currentB.cols,
                (String) comboAlgo.getSelectedItem(), sliderBudget.getValue());
    }

    private static String verdictText(MatrixAlgo.RunResult r) {
        if (r.numericalError == 0.0) return "EXACT ✓";
        double maxAbs = 1.0;
        for (double v : r.C.data) maxAbs = Math.max(maxAbs, Math.abs(v));
        return r.numericalError <= RELATIVE_TOLERANCE * maxAbs ? "WITHIN TOLERANCE ✓" : "MISMATCH ✗";
    }

    /** True when the scratch the algorithm needs is larger than the declared budget (only Strassen can do this). */
    private static boolean exceedsBudget(MatrixAlgo.RunResult r) {
        return r.scratchBytes > r.budgetBytes;
    }

    private static String ratioText(MatrixAlgo.RunResult r) {
        if (r.budgetBytes <= 0) return "-";
        double ratio = r.scratchBytes / (double) r.budgetBytes;
        return ratio <= 1.0 ? String.format(Locale.ROOT, "%.1f%%", 100.0 * ratio) : String.format(Locale.ROOT, "×%.1f", ratio);
    }

    /** Appends one row to the experiment log. */
    private void record(MatrixAlgo.RunResult res, int m, int k, int n, String data) {
        long minReads = (long) m * k + (long) k * n;
        boolean over = exceedsBudget(res);
        tableModel.addRow(new Object[]{
            ++runCounter, over ? res.algoName + " ⚠ exceeds S" : res.algoName,
            m + "×" + k + "×" + n, data.startsWith("edited") ? "edited by hand" : data, StoragePanel.bytes(res.budgetBytes),
            StoragePanel.planText(res.algoName, m, k, n, res.budgetBytes),
            verdictText(res), String.format(Locale.ROOT, "%.3e", res.numericalError),
            StoragePanel.nanos(res.runtimeNanos),
            StoragePanel.nanos(res.runtimeMinNanos) + " – " + StoragePanel.nanos(res.runtimeMaxNanos),
            over ? StoragePanel.bytes(res.scratchBytes) + " (estimate > S)" : StoragePanel.bytes(res.scratchBytes),
            ratioText(res),
            StoragePanel.count(res.movement.reads), StoragePanel.count(res.movement.writes), StoragePanel.count(res.movement.copies),
            String.format(Locale.ROOT, "%.1f×", res.movement.reads / (double) minReads)
        });
        table.scrollRectToVisible(table.getCellRect(tableModel.getRowCount() - 1, 0, true));
    }

    private String summaryOf(MatrixAlgo.RunResult res, String data) {
        return String.format(Locale.ROOT,
            "[%s]  %s  ·  %s (median of %d after %d warm-up; min %s, max %s)  ·  scratch %s of S = %s%s  ·  data: %s",
            res.algoName, verdictText(res), StoragePanel.nanos(res.runtimeNanos), res.trials, res.warmups,
            StoragePanel.nanos(res.runtimeMinNanos), StoragePanel.nanos(res.runtimeMaxNanos),
            StoragePanel.bytes(res.scratchBytes), StoragePanel.bytes(res.budgetBytes),
            exceedsBudget(res) ? " ⚠ exceeds S" : "", data);
    }

    private void syncInputsFromUI() {
        validateDimensionInputs();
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
                for (int j = 0; j < C.cols; j++) fieldsC[i][j].setText(String.format("%.2f", C.get(i, j)));
        }
    }

    private void clearHighlights() {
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
    }

    private void runSingleExperiment(boolean animate) {
        try {
            syncInputsFromUI();
            final MatrixAlgo.DenseMatrix matA = currentA;
            final MatrixAlgo.DenseMatrix matB = currentB;
            final String algo = (String) comboAlgo.getSelectedItem();
            final long budget = sliderBudget.getValue();
            final int warmups = (int) spinWarmups.getValue();
            final int trials = (int) spinTrials.getValue();
            final String data = dataLabel();
            final long ops = (long) matA.rows * matA.cols * matB.cols;
            final boolean recordTrace = ops <= 5000;

            setControlsEnabled(false);
            lblStepStatus.setText("Running " + algo + " (" + warmups + " warm-up, " + trials + " timed trials)...");

            new SwingWorker<ExperimentPayload, Void>() {
                @Override
                protected ExperimentPayload doInBackground() {
                    List<Object[]> steps = new ArrayList<>();
                    MatrixAlgo.ProgressListener listener = animate
                            ? (r0, r1, c0, c1, note) -> steps.add(new Object[]{r0, r1, c0, c1, note})
                            : null;

                    MatrixAlgo.RunResult res = MatrixAlgo.runExperiment(
                            algo, matA, matB, budget, warmups, trials, recordTrace, listener);
                    return new ExperimentPayload(res, steps);
                }

                @Override
                protected void done() {
                    try {
                        ExperimentPayload payload = get();
                        MatrixAlgo.RunResult res = payload.result;

                        writeMatrixC(res.C);
                        String plan = "PLAN  " + StoragePanel.planText(res.algoName, matA.rows, matA.cols, matB.cols, budget) + "\n\n";
                        txtTrace.setText(plan + (recordTrace
                                ? res.trace
                                : "[Trace suppressed for large matrix (" + ops + " multiply-adds): it would hold one line per output element]"));
                        txtTrace.setCaretPosition(0);

                        record(res, matA.rows, matA.cols, matB.cols, data);
                        lblSummary.setText(summaryOf(res, data));
                        chartPanel.updateResult(res);
                        storagePanel.updateResult(res);

                        if (animate && !payload.steps.isEmpty()) {
                            playAnimation(payload.steps);
                        } else {
                            lblStepStatus.setText("Completed " + res.algoName + ".");
                        }
                    } catch (Exception ex) {
                        JOptionPane.showMessageDialog(
                                MatrixLabFrame.this, ex.getMessage(), "Execution Error", JOptionPane.ERROR_MESSAGE);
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

    private void compareAllAlgorithms() {
        try {
            syncInputsFromUI();
            final MatrixAlgo.DenseMatrix matA = currentA;
            final MatrixAlgo.DenseMatrix matB = currentB;
            final long budget = sliderBudget.getValue();
            final int warmups = (int) spinWarmups.getValue();
            final int trials = (int) spinTrials.getValue();
            final String data = dataLabel();
            final String selectedAlgo = (String) comboAlgo.getSelectedItem();
            final long ops = (long) matA.rows * matA.cols * matB.cols;
            final boolean recordTrace = ops <= 5000;

            final String[] algos = {"Standard Reference", "Column Packing (Exact)", "Strassen"};

            setControlsEnabled(false);
            lblStepStatus.setText("Running the 3 algorithms one after another (" + warmups + " warm-up, " + trials + " timed trials each)...");

            new SwingWorker<Map<String, MatrixAlgo.RunResult>, Void>() {
                @Override
                protected Map<String, MatrixAlgo.RunResult> doInBackground() {
                    // One thread, one algorithm at a time: concurrent runs would compete for CPU and cache and spoil the timings.
                    Map<String, MatrixAlgo.RunResult> results = new LinkedHashMap<>();
                    for (String algo : algos) {
                        results.put(algo, MatrixAlgo.runExperiment(algo, matA, matB, budget, warmups, trials, recordTrace, null));
                    }
                    return results;
                }

                @Override
                protected void done() {
                    try {
                        Map<String, MatrixAlgo.RunResult> results = get();
                        StringBuilder summaryTrace = new StringBuilder();
                        MatrixAlgo.RunResult fastest = null;

                        for (Map.Entry<String, MatrixAlgo.RunResult> entry : results.entrySet()) {
                            String algo = entry.getKey();
                            MatrixAlgo.RunResult res = entry.getValue();
                            chartPanel.updateResult(res);
                            storagePanel.updateResult(res);
                            record(res, matA.rows, matA.cols, matB.cols, data);
                            if (fastest == null || res.runtimeNanos < fastest.runtimeNanos) fastest = res;

                            summaryTrace.append("=== ").append(algo).append(" ===\nPLAN  ")
                                    .append(StoragePanel.planText(algo, matA.rows, matA.cols, matB.cols, budget)).append('\n');
                            if (recordTrace) summaryTrace.append(res.trace);
                            summaryTrace.append('\n');

                            if (algo.equals(selectedAlgo)) writeMatrixC(res.C);
                        }

                        if (!recordTrace) {
                            summaryTrace.append("[Trace suppressed for large matrix (").append(ops)
                                    .append(" multiply-adds): it would hold one line per output element]\n");
                        }
                        txtTrace.setText(summaryTrace.toString());
                        txtTrace.setCaretPosition(0);
                        lblSummary.setText(String.format(Locale.ROOT,
                                "Compared 3 algorithms on the same A, B (%s) and S = %s  ·  fastest: %s (%s)  ·  see the experiment log for correctness, scratch and data movement",
                                data, StoragePanel.bytes(budget),
                                fastest.algoName + (exceedsBudget(fastest) ? " ⚠ exceeds S" : ""), StoragePanel.nanos(fastest.runtimeNanos)));
                        lblStepStatus.setText("Comparison completed: 3 algorithms, same A and B (" + data + "), run one after another, median of "
                                + trials + " trials.");
                    } catch (Exception ex) {
                        JOptionPane.showMessageDialog(
                                MatrixLabFrame.this, ex.getMessage(), "Execution Error", JOptionPane.ERROR_MESSAGE);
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

    private void setControlsEnabled(boolean enabled) {
        spinARows.setEnabled(enabled);
        spinACols.setEnabled(enabled);
        spinBRows.setEnabled(enabled);
        spinBCols.setEnabled(enabled);
        comboAlgo.setEnabled(enabled);
        sliderBudget.setEnabled(enabled);
        setButtonsEnabledRecursive(getContentPane(), enabled);
    }

    private void setButtonsEnabledRecursive(Container container, boolean enabled) {
        for (Component c : container.getComponents()) {
            if (c instanceof JButton) {
                c.setEnabled(enabled);
            } else if (c instanceof Container) {
                setButtonsEnabledRecursive((Container) c, enabled);
            }
        }
    }

    private void playAnimation(List<Object[]> steps) {
        final int[] idx = {0};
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
