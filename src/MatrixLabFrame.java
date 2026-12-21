import java.awt.*;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import javax.swing.*;
import javax.swing.border.TitledBorder;

public class MatrixLabFrame extends JFrame {
    private static final String[] ALGOS = {
        MatrixAlgo.ALGO_STANDARD,
        MatrixAlgo.ALGO_PACKING,
        MatrixAlgo.ALGO_STRASSEN
    };
    private static final String[] CACHE_LABELS = {"48 KiB (L1d)", "256 KiB", "2 MiB (L2)"};
    private static final long[] CACHE_BYTES = {48L << 10, 256L << 10, 2L << 20};
    private static final int MAX_DIM = 1024;

    // Matrix A is (aRows x aCols), B is (bRows x bCols); they can only be multiplied if aCols == bRows.
    private JSpinner spinAr, spinAc, spinBr, spinBc, spinSeed, spinTrials;
    private JComboBox<String> comboAlgo, comboCutoff, comboCache;
    private JSlider sliderBudget;
    private JLabel lblBudgetValue, lblMetrics, lblStepStatus, lblShape;

    private JPanel gridAWrapper, gridBWrapper, gridCWrapper;
    private JTextField[][] fieldsA, fieldsB, fieldsC;
    private JTextArea txtTrace;
    private LiveChartPanel chartPanel;

    private static final Color COL_HIGHLIGHT_A = new Color(255, 243, 205); // Vàng nhạt
    private static final Color COL_HIGHLIGHT_B = new Color(207, 226, 255); // Xanh dương nhạt
    private static final Color COL_HIGHLIGHT_C = new Color(209, 231, 221); // Xanh lá nhạt

    private static final int GRID_THRESHOLD = 15;
    private boolean isHeatmapMode = false;
    private MatrixHeatmapPanel heatmapA, heatmapB, heatmapC;
    private MatrixAlgo.DenseMatrix currentA, currentB, currentC;

    public MatrixLabFrame() {
        super("Interactive Matrix Multiplication Laboratory");
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        setSize(1320, 840);
        setLocationRelativeTo(null);
        setLayout(new BorderLayout(8, 8));

        add(buildControlBar(), BorderLayout.NORTH);
        add(buildCenterWorkspace(), BorderLayout.CENTER);
        add(buildBottomPanel(), BorderLayout.SOUTH);

        rebuildGrids(3, 4, 4, 3);
        fillRandomMatrices();
    }

    // ------------------------------------------------------------------ controls

    private JPanel buildControlBar() {
        JPanel bar = new JPanel();
        bar.setLayout(new BoxLayout(bar, BoxLayout.Y_AXIS));
        bar.setBorder(BorderFactory.createEtchedBorder());

        JPanel row1 = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
        JPanel row2 = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
        JPanel row3 = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));

        spinAr = new JSpinner(new SpinnerNumberModel(3, 1, MAX_DIM, 1));
        spinAc = new JSpinner(new SpinnerNumberModel(4, 1, MAX_DIM, 1));
        spinBr = new JSpinner(new SpinnerNumberModel(4, 1, MAX_DIM, 1));
        spinBc = new JSpinner(new SpinnerNumberModel(3, 1, MAX_DIM, 1));
        spinSeed = new JSpinner(new SpinnerNumberModel(42, 0, Integer.MAX_VALUE, 1));
        spinTrials = new JSpinner(new SpinnerNumberModel(5, 1, 25, 1));

        lblShape = new JLabel(" ");

        JButton btnResize = new JButton("Set Dimensions");
        btnResize.addActionListener(e -> {
            rebuildGrids(intOf(spinAr), intOf(spinAc), intOf(spinBr), intOf(spinBc));
            fillRandomMatrices();
        });

        JButton btnRandom = new JButton("Random Fill (seed)");
        btnRandom.setToolTipText("Fills A and B from the seed: the same seed always gives the same matrices.");
        btnRandom.addActionListener(e -> fillRandomMatrices());

        comboAlgo = new JComboBox<>(ALGOS);
        comboCutoff = new JComboBox<>(new String[]{"16", "32", "64", "128"});
        comboCutoff.setSelectedItem(String.valueOf(MatrixAlgo.DEFAULT_STRASSEN_CUTOFF));
        comboCutoff.setToolTipText("Strassen stops recursing when a block would become smaller than this.");
        comboCache = new JComboBox<>(CACHE_LABELS);
        comboCache.setSelectedIndex(2);
        comboCache.setToolTipText("Cache capacity assumed by the analytic memory-traffic model.");

        // Budget on a log2 scale: 2^3 = 8 B ... 2^23 = 8 MiB.
        sliderBudget = new JSlider(3, 23, 14);
        sliderBudget.setPreferredSize(new Dimension(200, 26));
        lblBudgetValue = new JLabel(formatBytes(budgetBytes()));
        lblBudgetValue.setPreferredSize(new Dimension(70, 18));
        sliderBudget.addChangeListener(e -> {
            lblBudgetValue.setText(formatBytes(budgetBytes()));
            if (!sliderBudget.getValueIsAdjusting() && sliderBudget.isEnabled()) {
                runSingleExperiment(false, true);
            }
        });

        JButton btnRun = new JButton("Run");
        btnRun.setFont(btnRun.getFont().deriveFont(Font.BOLD));
        btnRun.addActionListener(e -> runSingleExperiment(false, false));

        JButton btnAnimate = new JButton("Animate Steps");
        btnAnimate.addActionListener(e -> runSingleExperiment(true, false));

        JButton btnCompareAll = new JButton("Compare All 3");
        btnCompareAll.setToolTipText("Runs the three algorithms one after another on the same A and B.");
        btnCompareAll.addActionListener(e -> compareAllAlgorithms());

        row1.add(new JLabel("A rows:")); row1.add(spinAr);
        row1.add(new JLabel("A cols:")); row1.add(spinAc);
        row1.add(new JLabel("B rows:")); row1.add(spinBr);
        row1.add(new JLabel("B cols:")); row1.add(spinBc);
        row1.add(btnResize);
        row1.add(new JLabel("Seed:")); row1.add(spinSeed);
        row1.add(btnRandom);

        row2.add(new JLabel("Algorithm:")); row2.add(comboAlgo);
        row2.add(new JLabel("Scratch budget S:")); row2.add(sliderBudget); row2.add(lblBudgetValue);
        row2.add(new JLabel("Strassen cutoff:")); row2.add(comboCutoff);
        row2.add(new JLabel("Trials:")); row2.add(spinTrials);
        row2.add(new JLabel("Model cache:")); row2.add(comboCache);

        row3.add(btnRun);
        row3.add(btnAnimate);
        row3.add(btnCompareAll);
        row3.add(lblShape);

        bar.add(row1);
        bar.add(row2);
        bar.add(row3);
        return bar;
    }

    private static int intOf(JSpinner s) {
        return ((Number) s.getValue()).intValue();
    }

    private long budgetBytes() {
        return 1L << sliderBudget.getValue();
    }

    private long modelCacheBytes() {
        return CACHE_BYTES[comboCache.getSelectedIndex()];
    }

    private MatrixAlgo.Settings currentSettings() {
        MatrixAlgo.Settings st = new MatrixAlgo.Settings();
        st.strassenCutoff = Integer.parseInt((String) comboCutoff.getSelectedItem());
        st.warmups = 2;
        st.trials = intOf(spinTrials);
        st.modelCacheBytes = modelCacheBytes();
        return st;
    }

    private JSplitPane buildCenterWorkspace() {
        JPanel matricesPanel = new JPanel(new GridLayout(1, 3, 10, 0));
        gridAWrapper = new JPanel(new BorderLayout());
        gridBWrapper = new JPanel(new BorderLayout());
        gridCWrapper = new JPanel(new BorderLayout());

        matricesPanel.add(new JScrollPane(gridAWrapper));
        matricesPanel.add(new JScrollPane(gridBWrapper));
        matricesPanel.add(new JScrollPane(gridCWrapper));

        JPanel leftContainer = new JPanel(new BorderLayout(4, 4));
        leftContainer.add(matricesPanel, BorderLayout.CENTER);
        lblStepStatus = new JLabel("Tip: Click any cell in Matrix C or press 'Animate Steps' to highlight active calculation region.");
        lblStepStatus.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        leftContainer.add(lblStepStatus, BorderLayout.SOUTH);

        chartPanel = new LiveChartPanel();

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, leftContainer, chartPanel);
        split.setResizeWeight(0.66);
        return split;
    }

    private JPanel buildBottomPanel() {
        JPanel bottom = new JPanel(new BorderLayout(6, 6));
        bottom.setPreferredSize(new Dimension(1200, 230));
        bottom.setBorder(BorderFactory.createEmptyBorder(0, 8, 8, 8));

        lblMetrics = new JLabel("<html>Measured Evidence — Runtime: - | Scratch peak: - | Traffic estimate: - | Numerical Error: -</html>");
        lblMetrics.setFont(new Font("SansSerif", Font.BOLD, 12));
        lblMetrics.setPreferredSize(new Dimension(1200, 52));
        bottom.add(lblMetrics, BorderLayout.NORTH);

        txtTrace = new JTextArea();
        txtTrace.setEditable(false);
        txtTrace.setFont(new Font("Monospaced", Font.PLAIN, 12));
        JScrollPane traceScroll = new JScrollPane(txtTrace);
        traceScroll.setBorder(new TitledBorder("Plan and Computation Trace"));
        bottom.add(traceScroll, BorderLayout.CENTER);

        return bottom;
    }

    // ------------------------------------------------------------------ matrices

    private void rebuildGrids(int aRows, int aCols, int bRows, int bCols) {
        currentA = new MatrixAlgo.DenseMatrix(aRows, aCols);
        currentB = new MatrixAlgo.DenseMatrix(bRows, bCols);
        currentC = new MatrixAlgo.DenseMatrix(aRows, bCols);

        boolean compatible = aCols == bRows;
        if (compatible) {
            lblShape.setForeground(new Color(25, 135, 84));
            lblShape.setText(String.format("A %dx%d · B %dx%d → C %dx%d  ✓", aRows, aCols, bRows, bCols, aRows, bCols));
        } else {
            lblShape.setForeground(new Color(180, 40, 40));
            lblShape.setText(String.format("A %dx%d · B %dx%d  ✗ cols of A (%d) ≠ rows of B (%d): Run will reject this", aRows, aCols, bRows, bCols, aCols, bRows));
        }

        gridAWrapper.removeAll();
        gridBWrapper.removeAll();
        gridCWrapper.removeAll();

        int maxDim = Math.max(Math.max(aRows, aCols), Math.max(bRows, bCols));
        isHeatmapMode = maxDim > GRID_THRESHOLD;
        String modeTag = isHeatmapMode ? " [Heatmap View]" : " [Editable Grid]";

        gridAWrapper.setBorder(new TitledBorder("Matrix A (" + aRows + "x" + aCols + ")" + modeTag));
        gridBWrapper.setBorder(new TitledBorder("Matrix B (" + bRows + "x" + bCols + ")" + modeTag));
        gridCWrapper.setBorder(new TitledBorder("Output C (" + aRows + "x" + bCols + ")" + modeTag));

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

        resetOutputs();
        revalidate();
        repaint();
    }

    /** Results belong to the matrices they were computed from, so they are cleared when A or B change. */
    private void resetOutputs() {
        chartPanel.clearResults();
        lblMetrics.setText("<html>Measured Evidence — Runtime: - | Scratch peak: - | Traffic estimate: - | Numerical Error: -</html>");
        txtTrace.setText("");
        lblStepStatus.setText("Tip: Click any cell in Matrix C or press 'Animate Steps' to highlight active calculation region.");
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

    /** Bounded integers in [-9, 9] drawn from the seed: the same seed always yields the same A and B. */
    private void fillRandomMatrices() {
        Random rnd = new Random(((Number) spinSeed.getValue()).longValue());
        for (int i = 0; i < currentA.data.length; i++) currentA.data[i] = rnd.nextInt(19) - 9;
        for (int i = 0; i < currentB.data.length; i++) currentB.data[i] = rnd.nextInt(19) - 9;
        for (int i = 0; i < currentC.data.length; i++) currentC.data[i] = 0.0;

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
        resetOutputs();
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

    // ----------------------------------------------------------------- running

    private String metricsText(MatrixAlgo.RunResult res) {
        return String.format(
            "<html>Measured Evidence [%s] — Runtime: %s (median of %d, min %s, max %s) | Scratch peak: %s / budget %s | "
                + "Traffic est.: %s (model cache %s) | Max error vs reference: %.3e<br/>Plan: %s</html>",
            res.algoName, formatNanos(res.runtimeNanos), res.trials,
            formatNanos(res.runtimeMinNanos), formatNanos(res.runtimeMaxNanos),
            formatBytes(res.scratchBytes), formatBytes(res.budgetBytes),
            formatBytes(res.trafficModelBytes), formatBytes(res.modelCacheBytes),
            res.numericalError, res.plan);
    }

    private static String formatNanos(long ns) {
        if (ns >= 1_000_000_000L) return String.format("%.2f s", ns / 1e9);
        if (ns >= 1_000_000L) return String.format("%.2f ms", ns / 1e6);
        return String.format("%.1f µs", ns / 1e3);
    }

    private static String formatBytes(long bytes) {
        return LiveChartPanel.formatBytes(bytes);
    }

    /** Rejects incompatible shapes with a clear message. Returns false if the run must not start. */
    private boolean checkShapes(boolean quiet) {
        try {
            MatrixAlgo.validateShapes(currentA, currentB);
            return true;
        } catch (IllegalArgumentException ex) {
            if (quiet) {
                lblStepStatus.setText("Rejected: " + ex.getMessage());
            } else {
                JOptionPane.showMessageDialog(this, ex.getMessage(), "Incompatible shapes", JOptionPane.ERROR_MESSAGE);
            }
            return false;
        }
    }

    private void runSingleExperiment(boolean animate, boolean fromSlider) {
        try {
            syncInputsFromUI();
            if (!checkShapes(fromSlider)) return;
            final MatrixAlgo.DenseMatrix matA = currentA;
            final MatrixAlgo.DenseMatrix matB = currentB;
            final String algo = (String) comboAlgo.getSelectedItem();
            final long budget = budgetBytes();
            final MatrixAlgo.Settings settings = currentSettings();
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

                        lblMetrics.setText(metricsText(res));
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
            if (!checkShapes(false)) return;
            final MatrixAlgo.DenseMatrix matA = currentA;
            final MatrixAlgo.DenseMatrix matB = currentB;
            final long budget = budgetBytes();
            final MatrixAlgo.Settings settings = currentSettings();
            final String selectedAlgo = (String) comboAlgo.getSelectedItem();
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

                        for (Map.Entry<String, MatrixAlgo.RunResult> entry : results.entrySet()) {
                            String algo = entry.getKey();
                            MatrixAlgo.RunResult res = entry.getValue();
                            chartPanel.updateResult(res);

                            summaryTrace.append("=== ").append(algo).append(" ===\nPlan: ").append(res.plan).append('\n');
                            if (recordTrace) {
                                summaryTrace.append(res.trace);
                            }
                            summaryTrace.append('\n');

                            if (algo.equals(selectedAlgo)) {
                                writeMatrixC(res.C);
                                lblMetrics.setText(metricsText(res));
                            }
                        }

                        if (!recordTrace) {
                            summaryTrace.append("[Per-step trace suppressed for large matrix (")
                                    .append(ops).append(" ops) to preserve accurate runtime measurement]\n");
                        }
                        txtTrace.setText(summaryTrace.toString());
                        txtTrace.setCaretPosition(0);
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

    private void setControlsEnabled(boolean enabled) {
        spinAr.setEnabled(enabled);
        spinAc.setEnabled(enabled);
        spinBr.setEnabled(enabled);
        spinBc.setEnabled(enabled);
        spinSeed.setEnabled(enabled);
        spinTrials.setEnabled(enabled);
        comboAlgo.setEnabled(enabled);
        comboCutoff.setEnabled(enabled);
        comboCache.setEnabled(enabled);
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
