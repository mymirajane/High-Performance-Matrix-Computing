import java.awt.*;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.swing.*;
import javax.swing.border.TitledBorder;

public class MatrixLabFrame extends JFrame {
    private JSpinner spinM, spinK, spinN;
    private JComboBox<String> comboAlgo;
    private JSlider sliderBudget;
    private JLabel lblBudgetValue, lblMetrics, lblStepStatus;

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
        setSize(1220, 760);
        setLocationRelativeTo(null);
        setLayout(new BorderLayout(8, 8));

        add(buildControlBar(), BorderLayout.NORTH);
        add(buildCenterWorkspace(), BorderLayout.CENTER);
        add(buildBottomPanel(), BorderLayout.SOUTH);

        rebuildGrids(3, 4, 3);
        fillRandomMatrices();
    }

    private JPanel buildControlBar() {
        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 6));
        top.setBorder(BorderFactory.createEtchedBorder());

        spinM = new JSpinner(new SpinnerNumberModel(3, 1, 10000, 1));
        spinK = new JSpinner(new SpinnerNumberModel(4, 1, 10000, 1));
        spinN = new JSpinner(new SpinnerNumberModel(3, 1, 10000, 1));

        JButton btnResize = new JButton("Set Dimensions");
        btnResize.addActionListener(e -> {
            rebuildGrids((int) spinM.getValue(), (int) spinK.getValue(), (int) spinN.getValue());
            fillRandomMatrices();
            chartPanel.clearResults();
        });

        JButton btnRandom = new JButton("Random Fill");
        btnRandom.addActionListener(e -> fillRandomMatrices());

        comboAlgo = new JComboBox<>(new String[]{
            "Standard Reference",
            "Column Packing (Exact)",
            "Strassen"
        });

        sliderBudget = new JSlider(8, 16384, 128);
        sliderBudget.setPreferredSize(new Dimension(150, 26));
        lblBudgetValue = new JLabel("128 B");
        sliderBudget.addChangeListener(e -> {
            lblBudgetValue.setText(sliderBudget.getValue() + " B");
            if (!sliderBudget.getValueIsAdjusting() && sliderBudget.isEnabled()) {
                runSingleExperiment(false);
            }
        });

        JButton btnRun = new JButton("Run");
        btnRun.setFont(btnRun.getFont().deriveFont(Font.BOLD));
        btnRun.addActionListener(e -> runSingleExperiment(false));

        JButton btnAnimate = new JButton("Animate Steps");
        btnAnimate.addActionListener(e -> runSingleExperiment(true));

        JButton btnCompareAll = new JButton("Compare All 3");
        btnCompareAll.addActionListener(e -> compareAllAlgorithms());

        top.add(new JLabel("m:")); top.add(spinM);
        top.add(new JLabel("k:")); top.add(spinK);
        top.add(new JLabel("n:")); top.add(spinN);
        top.add(btnResize);
        top.add(btnRandom);
        top.add(new JSeparator(SwingConstants.VERTICAL));
        top.add(new JLabel("Algorithm:")); top.add(comboAlgo);
        top.add(new JLabel("Scratch Budget:")); top.add(sliderBudget); top.add(lblBudgetValue);
        top.add(btnRun);
        top.add(btnAnimate);
        top.add(btnCompareAll);

        return top;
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
        split.setResizeWeight(0.68);
        return split;
    }

    private JPanel buildBottomPanel() {
        JPanel bottom = new JPanel(new BorderLayout(6, 6));
        bottom.setPreferredSize(new Dimension(1200, 195));
        bottom.setBorder(BorderFactory.createEmptyBorder(0, 8, 8, 8));

        lblMetrics = new JLabel("Measured Evidence — Runtime: - | Scratch Bytes: - | Numerical Error: -");
        lblMetrics.setFont(new Font("SansSerif", Font.BOLD, 13));
        bottom.add(lblMetrics, BorderLayout.NORTH);

        txtTrace = new JTextArea();
        txtTrace.setEditable(false);
        txtTrace.setFont(new Font("Monospaced", Font.PLAIN, 12));
        JScrollPane traceScroll = new JScrollPane(txtTrace);
        traceScroll.setBorder(new TitledBorder("Computation Trace"));
        bottom.add(traceScroll, BorderLayout.CENTER);

        return bottom;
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

    private void fillRandomMatrices() {
        Random rnd = new Random();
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

    private void runSingleExperiment(boolean animate) {
        try {
            syncInputsFromUI();
            final MatrixAlgo.DenseMatrix matA = currentA;
            final MatrixAlgo.DenseMatrix matB = currentB;
            final String algo = (String) comboAlgo.getSelectedItem();
            final long budget = sliderBudget.getValue();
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
                            algo, matA, matB, budget, 42L, recordTrace, listener);
                    return new ExperimentPayload(res, steps);
                }

                @Override
                protected void done() {
                    try {
                        ExperimentPayload payload = get();
                        MatrixAlgo.RunResult res = payload.result;

                        writeMatrixC(res.C);
                        txtTrace.setText(recordTrace
                                ? res.trace
                                : "[Trace suppressed for large matrix (" + ops + " ops) to preserve accurate runtime measurement]");
                        txtTrace.setCaretPosition(0);

                        lblMetrics.setText(String.format(
                                "Measured Evidence [%s] — Runtime: %,d ns | Scratch Bytes: %d / %d B | Numerical Error: %.3e",
                                res.algoName, res.runtimeNanos, res.scratchBytes, res.budgetBytes, res.numericalError));
                        chartPanel.updateResult(res);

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
            final String selectedAlgo = (String) comboAlgo.getSelectedItem();
            final long ops = (long) matA.rows * matA.cols * matB.cols;
            final boolean recordTrace = ops <= 5000;

            final String[] algos = {"Standard Reference", "Column Packing (Exact)", "Strassen"};

            setControlsEnabled(false);
            lblStepStatus.setText("Running all 3 algorithms in parallel...");

            new SwingWorker<Map<String, MatrixAlgo.RunResult>, Void>() {
                @Override
                protected Map<String, MatrixAlgo.RunResult> doInBackground() throws Exception {
                    ExecutorService pool = Executors.newFixedThreadPool(algos.length);
                    Map<String, Future<MatrixAlgo.RunResult>> futures = new LinkedHashMap<>();
                    try {
                        for (String algo : algos) {
                            Callable<MatrixAlgo.RunResult> task = () ->
                                    MatrixAlgo.runExperiment(algo, matA, matB, budget, 42L, recordTrace, null);
                            futures.put(algo, pool.submit(task));
                        }

                        Map<String, MatrixAlgo.RunResult> results = new LinkedHashMap<>();
                        for (Map.Entry<String, Future<MatrixAlgo.RunResult>> entry : futures.entrySet()) {
                            results.put(entry.getKey(), entry.getValue().get());
                        }
                        return results;
                    } catch (InterruptedException ex) {
                        pool.shutdownNow();
                        Thread.currentThread().interrupt();
                        throw ex;
                    } catch (Exception ex) {
                        pool.shutdownNow();
                        throw ex;
                    } finally {
                        pool.shutdown();
                    }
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

                            if (recordTrace) {
                                summaryTrace.append("=== ").append(algo).append(" ===\n")
                                        .append(res.trace).append("\n");
                            }

                            if (algo.equals(selectedAlgo)) {
                                writeMatrixC(res.C);
                                lblMetrics.setText(String.format(
                                        "Measured Evidence [%s] — Runtime: %,d ns | Scratch Bytes: %d / %d B | Numerical Error: %.3e",
                                        res.algoName, res.runtimeNanos, res.scratchBytes, res.budgetBytes, res.numericalError));
                            }
                        }

                        txtTrace.setText(recordTrace
                                ? summaryTrace.toString()
                                : "[Trace suppressed for large matrix (" + ops + " ops) to preserve accurate runtime measurement]");
                        txtTrace.setCaretPosition(0);
                        lblStepStatus.setText("Parallel comparison completed for all 3 algorithms.");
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
        spinM.setEnabled(enabled);
        spinK.setEnabled(enabled);
        spinN.setEnabled(enabled);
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
