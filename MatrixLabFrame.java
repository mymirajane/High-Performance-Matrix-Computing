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

    private JSpinner spinM, spinK, spinN;
    private JComboBox<String> comboAlgo;
    private JSlider sliderBudget;
    private JLabel lblBudgetValue, lblMetrics, lblStepStatus;

    private JPanel gridAWrapper, gridBWrapper, gridCWrapper;
    private JTextField[][] fieldsA, fieldsB, fieldsC;
    private JTextArea txtTrace;
    private LiveChartPanel chartPanel;

    private static final Color COL_HIGHLIGHT_A =
            new Color(255, 243, 205);

    private static final Color COL_HIGHLIGHT_B =
            new Color(207, 226, 255);

    private static final Color COL_HIGHLIGHT_C =
            new Color(209, 231, 221);

    private static final int GRID_THRESHOLD = 15;

    private boolean isHeatmapMode = false;

    private MatrixHeatmapPanel heatmapA, heatmapB, heatmapC;
    private MatrixAlgo.DenseMatrix currentA, currentB, currentC;

    // CONSTRUCTOR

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

    // CONTROL BAR

    private JPanel buildControlBar() {

        JPanel row1 = new JPanel(
                new FlowLayout(FlowLayout.LEFT, 10, 6)
        );

        JPanel row2 = new JPanel(
                new FlowLayout(FlowLayout.LEFT, 8, 4)
        );

        spinM = new JSpinner(
                new SpinnerNumberModel(3, 1, 10000, 1)
        );

        spinK = new JSpinner(
                new SpinnerNumberModel(4, 1, 10000, 1)
        );

        spinN = new JSpinner(
                new SpinnerNumberModel(3, 1, 10000, 1)
        );

        // Set Dimensions

        JButton btnResize = new JButton("Set Dimensions");

        btnResize.addActionListener(e -> {

            rebuildGrids(
                    (int) spinM.getValue(),
                    (int) spinK.getValue(),
                    (int) spinN.getValue()
            );

            fillRandomMatrices();
            chartPanel.clearResults();
        });

        // Random Fill

        JButton btnRandom = new JButton("Random Fill");

        btnRandom.addActionListener(e ->
                fillRandomMatrices()
        );

        // Algorithm selection

        comboAlgo = new JComboBox<>(new String[]{
                "Standard Reference",
                "Column Packing (Exact)",
                "Strassen"
        });

        // Scratch budget

        sliderBudget = new JSlider(8, 16384, 128);

        lblBudgetValue = new JLabel("128 B");

        sliderBudget.addChangeListener(e -> {

            lblBudgetValue.setText(
                    sliderBudget.getValue() + " B"
            );

            if (!sliderBudget.getValueIsAdjusting()
                    && sliderBudget.isEnabled()) {

                runSingleExperiment(false);
            }
        });

        // Decrease scratch budget

        JButton btnBudgetMinus = new JButton("-");

        btnBudgetMinus.addActionListener(e -> {

            int currentBudget = sliderBudget.getValue();

            int newBudget = Math.max(
                    sliderBudget.getMinimum(),
                    currentBudget / 2
            );

            sliderBudget.setValue(newBudget);
        });

        // Increase scratch budget

        JButton btnBudgetPlus = new JButton("+");

        btnBudgetPlus.addActionListener(e -> {

            int currentBudget = sliderBudget.getValue();

            int newBudget = Math.min(
                    sliderBudget.getMaximum(),
                    currentBudget * 2
            );

            sliderBudget.setValue(newBudget);
        });

        // Run

        JButton btnRun = new JButton("Run");

        btnRun.setFont(
                btnRun.getFont().deriveFont(Font.BOLD)
        );

        btnRun.addActionListener(e ->
                runSingleExperiment(false)
        );

        // Animate Steps

        JButton btnAnimate = new JButton("Animate Steps");

        btnAnimate.addActionListener(e ->
                runSingleExperiment(true)
        );

        // Compare All 3

        JButton btnCompareAll = new JButton("Compare All 3");

        btnCompareAll.addActionListener(e ->
                compareAllAlgorithms()
        );

        // First row

        row1.add(new JLabel("m:"));
        row1.add(spinM);

        row1.add(new JLabel("k:"));
        row1.add(spinK);

        row1.add(new JLabel("n:"));
        row1.add(spinN);

        row1.add(btnResize);
        row1.add(btnRandom);

        // Second row

        row2.add(new JLabel("Algorithm:"));
        row2.add(comboAlgo);

        row2.add(new JLabel("Scratch Budget:"));
        row2.add(btnBudgetMinus);
        row2.add(lblBudgetValue);
        row2.add(btnBudgetPlus);

        row2.add(btnRun);
        row2.add(btnAnimate);
        row2.add(btnCompareAll);

        JPanel container = new JPanel(
                new GridLayout(2, 1)
        );

        container.setBorder(
                BorderFactory.createEtchedBorder()
        );

        container.add(row1);
        container.add(row2);

        return container;
    }

    // CENTER WORKSPACE

    private JSplitPane buildCenterWorkspace() {

        JPanel matricesPanel = new JPanel(
                new GridLayout(1, 3, 10, 0)
        );

        gridAWrapper = new JPanel(new BorderLayout());
        gridBWrapper = new JPanel(new BorderLayout());
        gridCWrapper = new JPanel(new BorderLayout());

        matricesPanel.add(new JScrollPane(gridAWrapper));
        matricesPanel.add(new JScrollPane(gridBWrapper));
        matricesPanel.add(new JScrollPane(gridCWrapper));

        JPanel leftContainer = new JPanel(
                new BorderLayout(4, 4)
        );

        leftContainer.add(
                matricesPanel,
                BorderLayout.CENTER
        );

        lblStepStatus = new JLabel(
                "Tip: Click any cell in Matrix C or press Animate Steps."
        );

        lblStepStatus.setBorder(
                BorderFactory.createEmptyBorder(4, 8, 4, 8)
        );

        leftContainer.add(
                lblStepStatus,
                BorderLayout.SOUTH
        );

        chartPanel = new LiveChartPanel();

        JSplitPane split = new JSplitPane(
                JSplitPane.HORIZONTAL_SPLIT,
                leftContainer,
                chartPanel
        );

        split.setResizeWeight(0.68);

        return split;
    }

    // BOTTOM PANEL

    private JPanel buildBottomPanel() {

        JPanel bottom = new JPanel(
                new BorderLayout(6, 6)
        );

        bottom.setPreferredSize(
                new Dimension(1200, 195)
        );

        bottom.setBorder(
                BorderFactory.createEmptyBorder(0, 8, 8, 8)
        );

        lblMetrics = new JLabel(
                "Runtime: - | Scratch Memory: - | Numerical Error: -"
        );

        lblMetrics.setFont(
                new Font("SansSerif", Font.BOLD, 13)
        );

        bottom.add(lblMetrics, BorderLayout.NORTH);

        txtTrace = new JTextArea();
        txtTrace.setEditable(false);

        txtTrace.setFont(
                new Font("Monospaced", Font.PLAIN, 12)
        );

        JScrollPane traceScroll = new JScrollPane(txtTrace);

        traceScroll.setBorder(
                new TitledBorder("Computation Trace")
        );

        bottom.add(traceScroll, BorderLayout.CENTER);

        return bottom;
    }

    // REBUILD MATRICES

    private void rebuildGrids(int m, int k, int n) {

        currentA = new MatrixAlgo.DenseMatrix(m, k);
        currentB = new MatrixAlgo.DenseMatrix(k, n);
        currentC = new MatrixAlgo.DenseMatrix(m, n);

        gridAWrapper.removeAll();
        gridBWrapper.removeAll();
        gridCWrapper.removeAll();

        isHeatmapMode =
                m > GRID_THRESHOLD
                        || k > GRID_THRESHOLD
                        || n > GRID_THRESHOLD;

        String modeTag = isHeatmapMode
                ? " [Heatmap View]"
                : " [Editable Grid]";

        gridAWrapper.setBorder(
                new TitledBorder(
                        "Matrix A (" + m + "x" + k + ")" + modeTag
                )
        );

        gridBWrapper.setBorder(
                new TitledBorder(
                        "Matrix B (" + k + "x" + n + ")" + modeTag
                )
        );

        gridCWrapper.setBorder(
                new TitledBorder(
                        "Output C (" + m + "x" + n + ")" + modeTag
                )
        );

        if (isHeatmapMode) {

            fieldsA = fieldsB = fieldsC = null;

            heatmapA = new MatrixHeatmapPanel();
            heatmapB = new MatrixHeatmapPanel();
            heatmapC = new MatrixHeatmapPanel();

            heatmapC.setCellClickListener((r, c, val) ->

                    highlightRegion(
                            r,
                            r + 1,
                            c,
                            c + 1,
                            String.format(
                                    "Inspecting C[%d][%d] = %.4f "
                                            + "(Row %d of A, Col %d of B)",
                                    r, c, val, r, c
                            )
                    )
            );

            gridAWrapper.add(
                    heatmapA, BorderLayout.CENTER
            );

            gridBWrapper.add(
                    heatmapB, BorderLayout.CENTER
            );

            gridCWrapper.add(
                    heatmapC, BorderLayout.CENTER
            );

        } else {

            heatmapA = heatmapB = heatmapC = null;

            fieldsA = createGrid(
                    gridAWrapper, m, k, true, false
            );

            fieldsB = createGrid(
                    gridBWrapper, k, n, true, false
            );

            fieldsC = createGrid(
                    gridCWrapper, m, n, false, true
            );
        }

        revalidate();
        repaint();
    }

    // CREATE EDITABLE GRID

    private JTextField[][] createGrid(
            JPanel wrapper,
            int rows,
            int cols,
            boolean editable,
            boolean isResult) {

        int maxDim = Math.max(rows, cols);

        int gap = maxDim > 10 ? 1 : 4;

        int fontSize = maxDim > 12 ? 10 : 12;

        Font cellFont = new Font(
                "Monospaced", Font.PLAIN, fontSize
        );

        JPanel panel = new JPanel(
                new GridLayout(rows, cols, gap, gap)
        );

        panel.setBorder(
                BorderFactory.createEmptyBorder(4, 4, 4, 4)
        );

        JTextField[][] arr = new JTextField[rows][cols];

        for (int r = 0; r < rows; r++) {

            for (int c = 0; c < cols; c++) {

                JTextField tf = new JTextField("0", isResult ? 8 : 3);

                tf.setFont(cellFont);

                tf.setMargin(new Insets(1, 1, 1, 1));

                tf.setHorizontalAlignment(
                        JTextField.CENTER
                );

                tf.setEditable(editable);

                tf.setBackground(
                        editable
                                ? Color.WHITE
                                : new Color(245, 245, 245)
                );

                if (isResult) {

                    final int fr = r;
                    final int fc = c;

                    tf.addFocusListener(new FocusAdapter() {

                        @Override
                        public void focusGained(FocusEvent e) {

                            highlightRegion(
                                    fr,
                                    fr + 1,
                                    fc,
                                    fc + 1,
                                    "Inspecting C[" + fr + "][" + fc + "]"
                                            + " = dot(Row " + fr
                                            + " of A, Col " + fc + " of B)"
                            );
                        }
                    });
                }

                arr[r][c] = tf;

                panel.add(tf);
            }
        }

        wrapper.add(panel, BorderLayout.CENTER);

        return arr;
    }

    // RANDOM FILL

    private void fillRandomMatrices() {

        Random rnd = new Random();

        for (int i = 0; i < currentA.data.length; i++) {

            currentA.data[i] = rnd.nextInt(19) - 9;
        }

        for (int i = 0; i < currentB.data.length; i++) {

            currentB.data[i] = rnd.nextInt(19) - 9;
        }

        for (int i = 0; i < currentC.data.length; i++) {

            currentC.data[i] = 0.0;
        }

        if (isHeatmapMode) {

            heatmapA.setMatrix(currentA);
            heatmapB.setMatrix(currentB);
            heatmapC.setMatrix(currentC);

        } else {

            for (int r = 0; r < currentA.rows; r++) {

                for (int c = 0; c < currentA.cols; c++) {

                    fieldsA[r][c].setText(
                            String.format(
                                    "%.0f", currentA.get(r, c)
                            )
                    );
                }
            }

            for (int r = 0; r < currentB.rows; r++) {

                for (int c = 0; c < currentB.cols; c++) {

                    fieldsB[r][c].setText(
                            String.format(
                                    "%.0f", currentB.get(r, c)
                            )
                    );
                }
            }

            for (int r = 0; r < currentC.rows; r++) {

                for (int c = 0; c < currentC.cols; c++) {

                    fieldsC[r][c].setText("0.00");
                }
            }
        }

        clearHighlights();
    }

    // READ INPUT MATRICES

    private void syncInputsFromUI() {

        if (isHeatmapMode) {
            return;
        }

        for (int i = 0; i < fieldsA.length; i++) {

            for (int j = 0; j < fieldsA[0].length; j++) {

                try {

                    currentA.set(
                            i,
                            j,
                            Double.parseDouble(
                                    fieldsA[i][j].getText().trim()
                            )
                    );

                } catch (NumberFormatException ex) {

                    throw new IllegalArgumentException(
                            "Invalid number in A[" + i + "][" + j + "]"
                    );
                }
            }
        }

        for (int i = 0; i < fieldsB.length; i++) {

            for (int j = 0; j < fieldsB[0].length; j++) {

                try {

                    currentB.set(
                            i,
                            j,
                            Double.parseDouble(
                                    fieldsB[i][j].getText().trim()
                            )
                    );

                } catch (NumberFormatException ex) {

                    throw new IllegalArgumentException(
                            "Invalid number in B[" + i + "][" + j + "]"
                    );
                }
            }
        }
    }

    // DISPLAY OUTPUT MATRIX

    private void writeMatrixC(MatrixAlgo.DenseMatrix C) {

        this.currentC = C;

        if (isHeatmapMode) {

            heatmapC.setMatrix(C);

        } else {

            for (int i = 0; i < C.rows; i++) {

                for (int j = 0; j < C.cols; j++) {

                    fieldsC[i][j].setText(
                            String.format("%.2f", C.get(i, j))
                    );
                }
            }
        }
    }

    // CLEAR HIGHLIGHTS

    private void clearHighlights() {

        if (isHeatmapMode) {

            if (heatmapA != null) {
                heatmapA.clearHighlight();
            }

            if (heatmapB != null) {
                heatmapB.clearHighlight();
            }

            if (heatmapC != null) {
                heatmapC.clearHighlight();
            }

        } else if (fieldsA != null) {

            for (JTextField[] row : fieldsA) {

                for (JTextField tf : row) {
                    tf.setBackground(Color.WHITE);
                }
            }

            for (JTextField[] row : fieldsB) {

                for (JTextField tf : row) {
                    tf.setBackground(Color.WHITE);
                }
            }

            for (JTextField[] row : fieldsC) {

                for (JTextField tf : row) {

                    tf.setBackground(
                            new Color(245, 245, 245)
                    );
                }
            }
        }
    }

    // HIGHLIGHT REGION

    private void highlightRegion(
            int r0,
            int r1,
            int c0,
            int c1,
            String statusText) {

        if (isHeatmapMode) {

            heatmapA.setHighlightRegion(
                    r0,
                    r1,
                    0,
                    currentA.cols,
                    new Color(255, 193, 7, 130)
            );

            heatmapB.setHighlightRegion(
                    0,
                    currentB.rows,
                    c0,
                    c1,
                    new Color(13, 110, 253, 130)
            );

            heatmapC.setHighlightRegion(
                    r0,
                    r1,
                    c0,
                    c1,
                    new Color(25, 135, 84, 150),
                    statusText
            );

        } else {

            clearHighlights();

            for (int r = r0;
                 r < r1 && r < fieldsA.length;
                 r++) {

                for (int t = 0; t < fieldsA[0].length; t++) {

                    fieldsA[r][t].setBackground(
                            COL_HIGHLIGHT_A
                    );
                }
            }

            for (int t = 0; t < fieldsB.length; t++) {

                for (int c = c0;
                     c < c1 && c < fieldsB[0].length;
                     c++) {

                    fieldsB[t][c].setBackground(
                            COL_HIGHLIGHT_B
                    );
                }
            }

            for (int r = r0;
                 r < r1 && r < fieldsC.length;
                 r++) {

                for (int c = c0;
                     c < c1 && c < fieldsC[0].length;
                     c++) {

                    fieldsC[r][c].setBackground(
                            COL_HIGHLIGHT_C
                    );
                }
            }
        }

        lblStepStatus.setText(statusText);
    }

    // RUN SINGLE ALGORITHM

    private void runSingleExperiment(boolean animate) {

        try {

            syncInputsFromUI();

            final MatrixAlgo.DenseMatrix matA = currentA;
            final MatrixAlgo.DenseMatrix matB = currentB;

            final String algo =
                    (String) comboAlgo.getSelectedItem();

            final long budget = sliderBudget.getValue();

            final long ops =
                    (long) matA.rows * matA.cols * matB.cols;

            final boolean recordTrace = ops <= 5000;

            setControlsEnabled(false);

            lblStepStatus.setText(
                    "Running " + algo + "..."
            );

            new SwingWorker<ExperimentPayload, Void>() {

                @Override
                protected ExperimentPayload doInBackground() {

                    List<Object[]> steps = new ArrayList<>();

                    MatrixAlgo.ProgressListener listener = animate

                            ? (r0, r1, c0, c1, note) ->

                            steps.add(
                                    new Object[]{
                                            r0, r1, c0, c1, note
                                    }
                            )

                            : null;

                    MatrixAlgo.RunResult res =
                            MatrixAlgo.runExperiment(
                                    algo,
                                    matA,
                                    matB,
                                    budget,
                                    42L,
                                    recordTrace,
                                    listener
                            );

                    return new ExperimentPayload(
                            res,
                            steps
                    );
                }

                @Override
                protected void done() {

                    try {

                        ExperimentPayload payload = get();

                        MatrixAlgo.RunResult res = payload.result;

                        writeMatrixC(res.C);

                        txtTrace.setText(
                                recordTrace
                                        ? res.trace
                                        : "Trace suppressed for large matrix."
                        );

                        txtTrace.setCaretPosition(0);

                        lblMetrics.setText(
                                String.format(
                                        "Measured Evidence [%s]"
                                                + " | Runtime: %,d ns"
                                                + " | Scratch: %d / %d B"
                                                + " | Numerical Error: %.3e",
                                        res.algoName,
                                        res.runtimeNanos,
                                        res.scratchBytes,
                                        res.budgetBytes,
                                        res.numericalError
                                )
                        );

                        chartPanel.updateResult(res);

                        if (animate && !payload.steps.isEmpty()) {

                            playAnimation(payload.steps);

                        } else {

                            lblStepStatus.setText(
                                    "Completed " + res.algoName + "."
                            );
                        }

                    } catch (Exception ex) {

                        JOptionPane.showMessageDialog(
                                MatrixLabFrame.this,
                                ex.getMessage(),
                                "Execution Error",
                                JOptionPane.ERROR_MESSAGE
                        );

                    } finally {

                        setControlsEnabled(true);
                    }
                }

            }.execute();

        } catch (Exception ex) {

            setControlsEnabled(true);

            JOptionPane.showMessageDialog(
                    this,
                    ex.getMessage(),
                    "Input Error",
                    JOptionPane.ERROR_MESSAGE
            );
        }
    }

    // COMPARE ALL THREE ALGORITHMS

    private void compareAllAlgorithms() {

        try {

            syncInputsFromUI();

            final MatrixAlgo.DenseMatrix matA = currentA;
            final MatrixAlgo.DenseMatrix matB = currentB;

            final long budget = sliderBudget.getValue();

            final String selectedAlgo =
                    (String) comboAlgo.getSelectedItem();

            final long ops =
                    (long) matA.rows * matA.cols * matB.cols;

            final boolean recordTrace = ops <= 5000;

            final String[] algorithms = {

                    "Standard Reference",
                    "Column Packing (Exact)",
                    "Strassen"
            };

            setControlsEnabled(false);

            lblStepStatus.setText(
                    "Comparing all three algorithms..."
            );

            new SwingWorker<Map<String, MatrixAlgo.RunResult>, Void>() {

                @Override
                protected Map<String, MatrixAlgo.RunResult>
                doInBackground() {

                    Map<String, MatrixAlgo.RunResult> results =
                            new LinkedHashMap<>();

                    for (String algorithm : algorithms) {

                        MatrixAlgo.RunResult result =
                                MatrixAlgo.runExperiment(
                                        algorithm,
                                        matA,
                                        matB,
                                        budget,
                                        42L,
                                        recordTrace,
                                        null
                                );

                        results.put(algorithm, result);
                    }

                    return results;
                }

                @Override
                protected void done() {

                    try {

                        Map<String, MatrixAlgo.RunResult> results =
                                get();

                        chartPanel.clearResults();

                        StringBuilder summaryTrace =
                                new StringBuilder();

                        summaryTrace.append(
                                "ALGORITHM COMPARISON\n"
                        );

                        summaryTrace.append(
                                "============================================================\n"
                        );

                        summaryTrace.append(
                                String.format(
                                        "%-24s %14s %14s %14s%n",
                                        "Algorithm",
                                        "Runtime (ms)",
                                        "Scratch (B)",
                                        "Max Error"
                                )
                        );

                        summaryTrace.append(
                                "============================================================\n"
                        );

                        for (Map.Entry<String, MatrixAlgo.RunResult>
                                entry : results.entrySet()) {

                            String algo = entry.getKey();

                            MatrixAlgo.RunResult res =
                                    entry.getValue();

                            chartPanel.updateResult(res);

                            summaryTrace.append(
                                    String.format(
                                            "%-24s %14.6f %14d %14.3e%n",
                                            res.algoName,
                                            res.runtimeNanos / 1_000_000.0,
                                            res.scratchBytes,
                                            res.numericalError
                                    )
                            );

                            if (algo.equals(selectedAlgo)) {

                                writeMatrixC(res.C);

                                lblMetrics.setText(
                                        String.format(
                                                "Measured Evidence [%s]"
                                                        + " | Runtime: %,d ns"
                                                        + " | Scratch: %d / %d B"
                                                        + " | Numerical Error: %.3e",
                                                res.algoName,
                                                res.runtimeNanos,
                                                res.scratchBytes,
                                                res.budgetBytes,
                                                res.numericalError
                                        )
                                );
                            }
                        }

                        summaryTrace.append(
                                "============================================================\n"
                        );

                        if (recordTrace) {

                            for (MatrixAlgo.RunResult res
                                    : results.values()) {

                                summaryTrace.append("\n=== ")
                                        .append(res.algoName)
                                        .append(" ===\n")
                                        .append(res.trace)
                                        .append("\n");
                            }

                        } else {

                            summaryTrace.append(
                                    "\nTrace suppressed for large matrix."
                            );
                        }

                        txtTrace.setText(
                                summaryTrace.toString()
                        );

                        txtTrace.setCaretPosition(0);

                        lblStepStatus.setText(
                                "Comparison completed for all three algorithms."
                        );

                    } catch (Exception ex) {

                        JOptionPane.showMessageDialog(
                                MatrixLabFrame.this,
                                ex.getMessage(),
                                "Comparison Error",
                                JOptionPane.ERROR_MESSAGE
                        );

                    } finally {

                        setControlsEnabled(true);
                    }
                }

            }.execute();

        } catch (Exception ex) {

            setControlsEnabled(true);

            JOptionPane.showMessageDialog(
                    this,
                    ex.getMessage(),
                    "Input Error",
                    JOptionPane.ERROR_MESSAGE
            );
        }
    }

    // ENABLE OR DISABLE CONTROLS

    private void setControlsEnabled(boolean enabled) {

        spinM.setEnabled(enabled);
        spinK.setEnabled(enabled);
        spinN.setEnabled(enabled);

        comboAlgo.setEnabled(enabled);

        sliderBudget.setEnabled(enabled);

        setButtonsEnabledRecursive(
                getContentPane(),
                enabled
        );
    }

    private void setButtonsEnabledRecursive(
            Container container,
            boolean enabled) {

        for (Component component : container.getComponents()) {

            if (component instanceof JButton) {

                component.setEnabled(enabled);

            } else if (component instanceof Container) {

                setButtonsEnabledRecursive(
                        (Container) component,
                        enabled
                );
            }
        }
    }

    // ANIMATION

    private void playAnimation(List<Object[]> steps) {

        final int[] idx = {0};

        int stride = Math.max(
                1,
                steps.size() / 120
        );

        Timer timer = new Timer(120, null);

        timer.addActionListener(e -> {

            if (idx[0] >= steps.size()) {

                timer.stop();

                lblStepStatus.setText(
                        "Animation complete."
                );

                return;
            }

            Object[] step = steps.get(idx[0]);

            idx[0] += stride;

            highlightRegion(
                    (int) step[0],
                    (int) step[1],
                    (int) step[2],
                    (int) step[3],
                    (String) step[4]
            );
        });

        timer.start();
    }

    // EXPERIMENT PAYLOAD

    private static final class ExperimentPayload {

        final MatrixAlgo.RunResult result;

        final List<Object[]> steps;

        ExperimentPayload(
                MatrixAlgo.RunResult result,
                List<Object[]> steps) {

            this.result = result;
            this.steps = steps;
        }
    }
}