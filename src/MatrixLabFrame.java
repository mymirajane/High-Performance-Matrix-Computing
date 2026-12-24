import java.awt.*;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.text.ParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.swing.*;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;

public class MatrixLabFrame extends JFrame {
    private JSpinner spinARows, spinACols, spinBRows, spinBCols, spinSeed, spinWarmups, spinTrials;
    private Widgets.Segmented comboAlgo;
    private JSlider sliderBudget;
    private JLabel lblBudgetValue, lblStepStatus;
    private JTextArea lblSummary;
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

    private static int px(int v) {
        return Theme.px(v);
    }

    private Widgets.Chip chipA, chipB, chipC, chipSeed, chipS;
    private JSplitPane splitTop, splitAll, splitLeft;
    private Widgets.Card storageCardRef;
    private Widgets.Card cardA, cardB, cardC;

    public MatrixLabFrame() {
        super("Matrix Lab — B20 High-Performance Matrix Computing");
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        Dimension screen = Toolkit.getDefaultToolkit().getScreenSize();
        setSize(Math.min(px(1400), screen.width - 40), Math.min(px(990), screen.height - 60));
        setLocationRelativeTo(null);
        if (screen.height < 900) setExtendedState(MAXIMIZED_BOTH);   // small screens: use all of it
        getContentPane().setBackground(Theme.BG);
        setLayout(new BorderLayout());

        JPanel north = Widgets.transparent(new BorderLayout());
        north.add(buildHeader(), BorderLayout.NORTH);
        north.add(buildControlBar(), BorderLayout.CENTER);
        add(north, BorderLayout.NORTH);
        add(buildWorkspace(), BorderLayout.CENTER);
        add(buildStatusBar(), BorderLayout.SOUTH);

        rebuildGrids(3, 4, 3);
        fillRandomMatrices();
        refreshStorage();

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowOpened(WindowEvent e) {
                SwingUtilities.invokeLater(() -> {
                    splitAll.setDividerLocation(0.67);
                    splitTop.setDividerLocation(0.64);
                    int storageWanted = storageCardRef.getPreferredSize().height + splitLeft.getDividerSize();
                    splitLeft.setDividerLocation(Math.max(px(190), splitLeft.getHeight() - storageWanted));
                });
            }
        });
    }

    private static final class Logo extends JComponent {
        private static final long serialVersionUID = 1L;

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(px(36), px(36));
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = Widgets.smooth(g0);
            int gap = px(3), s = (px(36) - gap) / 2, arc = px(8);
            Color[] cols = {Theme.A, Theme.B, Theme.C, Theme.ACCENT};
            for (int i = 0; i < 4; i++) {
                g.setColor(cols[i]);
                g.fillRoundRect((i % 2) * (s + gap), (i / 2) * (s + gap), s, s, arc, arc);
            }
            g.dispose();
        }
    }

    private JComponent buildHeader() {
        JPanel p = Widgets.transparent(new BorderLayout(px(12), 0));
        p.setBorder(BorderFactory.createEmptyBorder(px(12), px(18), px(4), px(18)));

        JPanel left = Widgets.transparent(new FlowLayout(FlowLayout.LEFT, px(12), 0));
        left.add(new Logo());
        JPanel titles = Widgets.transparent(new GridLayout(2, 1, 0, 0));
        titles.add(Widgets.label("Matrix Lab", 1.55f, Font.BOLD, Theme.INK));
        titles.add(Widgets.label("B20 · dense matrix multiplication under a scratch budget", 0.92f, Font.PLAIN, Theme.MUTED));
        left.add(titles);
        p.add(left, BorderLayout.WEST);

        JPanel chips = Widgets.transparent(new FlowLayout(FlowLayout.RIGHT, px(8), px(8)));
        chipA = new Widgets.Chip("A", new Color(0x8A5A00), Theme.A_TINT);
        chipB = new Widgets.Chip("B", new Color(0x1B5FB5), Theme.B_TINT);
        chipC = new Widgets.Chip("C", new Color(0x5A3FC0), Theme.C_TINT);
        chipSeed = new Widgets.Chip("seed", Theme.ACCENT, Theme.ACCENT_SOFT);
        chipS = new Widgets.Chip("S", new Color(0xB84E00), new Color(0xFFEDD9));
        for (Widgets.Chip c : new Widgets.Chip[]{chipA, chipB, chipC, chipSeed, chipS}) chips.add(c);
        p.add(chips, BorderLayout.EAST);
        return p;
    }

    private static GridBagConstraints gb(int x, int y) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = x;
        c.gridy = y;
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(px(3), px(4), px(3), px(4));
        return c;
    }

    private static JLabel caption(String text) {
        return Widgets.label(text, 0.88f, Font.PLAIN, Theme.MUTED);
    }

    private JComponent buildControlBar() {
        spinARows = new Widgets.Spinner(new SpinnerNumberModel(3, 1, 10000, 1), 4);
        spinACols = new Widgets.Spinner(new SpinnerNumberModel(4, 1, 10000, 1), 4);
        spinBRows = new Widgets.Spinner(new SpinnerNumberModel(4, 1, 10000, 1), 4);
        spinBCols = new Widgets.Spinner(new SpinnerNumberModel(3, 1, 10000, 1), 4);
        spinARows.setName("aRows");
        spinACols.setName("aCols");
        spinBRows.setName("bRows");
        spinBCols.setName("bCols");
        spinARows.setToolTipText("Rows of A (m).");
        spinACols.setToolTipText("Columns of A (k).");
        spinBRows.setToolTipText("Rows of B (k'). Must equal the columns of A, otherwise A x B is not defined and the shapes are rejected.");
        spinBCols.setToolTipText("Columns of B (n).");

        spinSeed = new Widgets.Spinner(new SpinnerNumberModel(42, 0, Integer.MAX_VALUE, 1), 6);
        spinSeed.setName("seed");
        spinSeed.setToolTipText("A and B are drawn from two independent streams of this seed (integers in [-9, 9]). "
                + "The same seed and shapes always give the same matrices; changing it regenerates them.");
        spinSeed.addChangeListener(e -> {
            fillRandomMatrices();
            chartPanel.clearResults();
            storagePanel.clearResults();
            refreshStorage();
        });

        Widgets.FlatButton btnResize = new Widgets.FlatButton("Set dimensions", Widgets.FlatButton.Kind.SECONDARY);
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

        Widgets.FlatButton btnRandom = new Widgets.FlatButton("Regenerate", Widgets.FlatButton.Kind.SECONDARY);
        btnRandom.setToolTipText("Refills A and B from the seed (discards manual edits).");
        btnRandom.addActionListener(e -> {
            fillRandomMatrices();
            chartPanel.clearResults();
            storagePanel.clearResults();
            refreshStorage();
        });

        comboAlgo = new Widgets.Segmented(
                new String[]{"Standard Reference", "Column Packing (Exact)", "Strassen"},
                new String[]{"Standard", "Packing", "Strassen"},
                new String[]{"triple loop", "panels in S", "7 products"});
        comboAlgo.setName("algorithm");
        comboAlgo.addActionListener(e -> refreshStorage());

        sliderBudget = new JSlider(8, 16384, 128);
        sliderBudget.setName("budget");
        Widgets.styleSlider(sliderBudget);
        sliderBudget.setPreferredSize(new Dimension(px(190), px(28)));
        lblBudgetValue = new Widgets.Chip(StoragePanel.bytes(128), new Color(0xB84E00), new Color(0xFFEDD9));
        sliderBudget.addChangeListener(e -> {
            lblBudgetValue.setText(StoragePanel.bytes(sliderBudget.getValue()));
            refreshStorage();
            if (!sliderBudget.getValueIsAdjusting() && sliderBudget.isEnabled()) {
                runSingleExperiment(false);
            }
        });

        spinWarmups = new Widgets.Spinner(new SpinnerNumberModel(2, 0, 20, 1), 3);
        spinWarmups.setName("warmups");
        spinWarmups.setToolTipText("Untimed runs before measuring, so the JIT compiler has compiled the hot loops.");
        spinTrials = new Widgets.Spinner(new SpinnerNumberModel(5, 1, 99, 1), 3);
        spinTrials.setName("trials");
        spinTrials.setToolTipText("Timed runs; the runtime shown is their median (min and max are shown next to it).");

        Widgets.FlatButton btnRun = new Widgets.FlatButton("Run", Widgets.FlatButton.Kind.PRIMARY);
        btnRun.setName("run");
        btnRun.addActionListener(e -> runSingleExperiment(false));
        Widgets.FlatButton btnAnimate = new Widgets.FlatButton("Animate steps", Widgets.FlatButton.Kind.SECONDARY);
        btnAnimate.setName("animate");
        btnAnimate.addActionListener(e -> runSingleExperiment(true));
        Widgets.FlatButton btnCompareAll = new Widgets.FlatButton("Compare all 3", Widgets.FlatButton.Kind.SECONDARY);
        btnCompareAll.setName("compare");
        btnCompareAll.setToolTipText("Runs the three algorithms one after another (never in parallel) on the same A and B.");
        btnCompareAll.addActionListener(e -> compareAllAlgorithms());

        // ---- Problem: the shapes
        Widgets.Card problem = new Widgets.Card("Problem", Theme.ACCENT);
        problem.setSubtitle("A is m×k, B is k'×n");
        JPanel pg = Widgets.transparent(new GridBagLayout());
        GridBagConstraints c = gb(1, 0);
        pg.add(caption("rows"), c);
        c = gb(3, 0);
        pg.add(caption("columns"), c);
        pg.add(Widgets.label("A", 1.1f, Font.BOLD, new Color(0x8A5A00)), gb(0, 1));
        pg.add(spinARows, gb(1, 1));
        pg.add(Widgets.label("×", 1.1f, Font.PLAIN, Theme.FAINT), gb(2, 1));
        pg.add(spinACols, gb(3, 1));
        pg.add(Widgets.label("B", 1.1f, Font.BOLD, new Color(0x1B5FB5)), gb(0, 2));
        pg.add(spinBRows, gb(1, 2));
        pg.add(Widgets.label("×", 1.1f, Font.PLAIN, Theme.FAINT), gb(2, 2));
        pg.add(spinBCols, gb(3, 2));
        c = gb(4, 1);
        c.gridheight = 2;
        c.insets = new Insets(px(3), px(14), px(3), px(2));
        pg.add(btnResize, c);
        problem.body.add(pg, BorderLayout.CENTER);

        // ---- Data and timing
        Widgets.Card data = new Widgets.Card("Data and timing", Theme.B);
        data.setSubtitle("same seed, same matrices");
        JPanel dg = Widgets.transparent(new GridBagLayout());
        dg.add(caption("Seed"), gb(0, 0));
        dg.add(spinSeed, gb(1, 0));
        c = gb(2, 0);
        c.gridwidth = 2;
        c.fill = GridBagConstraints.HORIZONTAL;
        dg.add(btnRandom, c);
        dg.add(caption("Warm-up"), gb(0, 1));
        dg.add(spinWarmups, gb(1, 1));
        dg.add(caption("Trials"), gb(2, 1));
        dg.add(spinTrials, gb(3, 1));
        data.body.add(dg, BorderLayout.CENTER);

        // ---- Strategy
        Widgets.Card strategy = new Widgets.Card("Strategy", Theme.STRASSEN);
        strategy.setSubtitle("algorithm and scratch budget");
        JPanel sg = Widgets.transparent(new GridBagLayout());
        c = gb(0, 0);
        c.gridwidth = 3;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        sg.add(comboAlgo, c);
        sg.add(caption("Scratch budget S"), gb(0, 1));
        c = gb(1, 1);
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        sg.add(sliderBudget, c);
        sg.add(lblBudgetValue, gb(2, 1));
        strategy.body.add(sg, BorderLayout.CENTER);

        // ---- Run
        Widgets.Card run = new Widgets.Card("Run", Theme.SCRATCH);
        JPanel rg = Widgets.transparent(new GridLayout(0, 1, 0, px(6)));
        rg.add(btnRun);
        rg.add(btnAnimate);
        rg.add(btnCompareAll);
        run.body.add(rg, BorderLayout.CENTER);

        JPanel row = Widgets.transparent(new GridBagLayout());
        row.setBorder(BorderFactory.createEmptyBorder(px(6), px(12), px(2), px(12)));
        Widgets.Card[] cards = {problem, data, strategy, run};
        for (int i = 0; i < cards.length; i++) {
            GridBagConstraints cc = new GridBagConstraints();
            cc.gridx = i;
            cc.fill = GridBagConstraints.BOTH;
            cc.weightx = i == 2 ? 1 : 0;
            cc.weighty = 1;
            cc.insets = new Insets(0, px(i == 0 ? 0 : 5), 0, px(i == cards.length - 1 ? 0 : 5));
            row.add(cards[i], cc);
        }
        return row;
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

    private JComponent buildWorkspace() {
        gridAWrapper = Widgets.transparent(new BorderLayout());
        gridBWrapper = Widgets.transparent(new BorderLayout());
        gridCWrapper = Widgets.transparent(new BorderLayout());
        cardA = new Widgets.Card("Matrix A", Theme.A);
        cardB = new Widgets.Card("Matrix B", Theme.B);
        cardC = new Widgets.Card("Result C", Theme.C);
        cardA.body.add(Widgets.scroll(gridAWrapper), BorderLayout.CENTER);
        cardB.body.add(Widgets.scroll(gridBWrapper), BorderLayout.CENTER);
        cardC.body.add(Widgets.scroll(gridCWrapper), BorderLayout.CENTER);

        JPanel matrices = Widgets.transparent(new GridBagLayout());
        Component[] parts = {cardA, operator("×"), cardB, operator("="), cardC};
        for (int i = 0; i < parts.length; i++) {
            GridBagConstraints cc = new GridBagConstraints();
            cc.gridx = i;
            cc.fill = GridBagConstraints.BOTH;
            cc.weighty = 1;
            cc.weightx = i % 2 == 0 ? 1 : 0;
            matrices.add(parts[i], cc);
        }

        storagePanel = new StoragePanel();
        Widgets.Card storageCard = new Widgets.Card("Storage and data movement", Theme.SCRATCH);
        storageCardRef = storageCard;
        storageCard.body.add(Widgets.scroll(storagePanel), BorderLayout.CENTER);
        matrices.setMinimumSize(new Dimension(px(300), px(170)));
        storageCard.setMinimumSize(new Dimension(px(300), px(110)));

        splitLeft = new JSplitPane(JSplitPane.VERTICAL_SPLIT, matrices, storageCard);
        splitLeft.setResizeWeight(1.0);
        Widgets.styleSplit(splitLeft);
        splitLeft.setDividerSize(px(8));
        JComponent left = splitLeft;
        left.setMinimumSize(new Dimension(px(420), px(300)));

        chartPanel = new LiveChartPanel();
        Widgets.Card chartCard = new Widgets.Card("Live performance and memory", Theme.ACCENT);
        chartCard.body.add(chartPanel, BorderLayout.CENTER);
        chartCard.setMinimumSize(new Dimension(px(280), px(200)));

        splitTop = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, chartCard);
        splitTop.setResizeWeight(0.64);
        Widgets.styleSplit(splitTop);

        Widgets.Card results = buildResultsCard();
        results.setMinimumSize(new Dimension(px(300), px(150)));
        splitAll = new JSplitPane(JSplitPane.VERTICAL_SPLIT, splitTop, results);
        splitAll.setResizeWeight(0.66);
        Widgets.styleSplit(splitAll);
        splitAll.setBorder(BorderFactory.createEmptyBorder(px(6), px(12), 0, px(12)));
        return splitAll;
    }

    private static JLabel operator(String symbol) {
        JLabel l = Widgets.label(symbol, 1.9f, Font.PLAIN, Theme.FAINT);
        l.setHorizontalAlignment(SwingConstants.CENTER);
        l.setBorder(BorderFactory.createEmptyBorder(0, px(8), 0, px(8)));
        return l;
    }

    private JComponent buildStatusBar() {
        lblStepStatus = Widgets.label("Tip: click a cell of C, or press Animate steps, to see which row of A and which column of B produce it.",
                0.92f, Font.PLAIN, Theme.MUTED);
        lblStepStatus.setBorder(BorderFactory.createEmptyBorder(px(6), px(20), px(8), px(20)));
        return lblStepStatus;
    }

    private Widgets.Card buildResultsCard() {
        Widgets.Card card = new Widgets.Card("Results", Theme.STRASSEN);

        lblSummary = new JTextArea("No run yet. Pick a strategy and a budget, then press Run.");
        lblSummary.setEditable(false);
        lblSummary.setOpaque(false);
        lblSummary.setLineWrap(true);
        lblSummary.setWrapStyleWord(true);
        lblSummary.setRows(2);
        lblSummary.setBorder(null);
        lblSummary.setFont(Theme.font(0.98f, Font.BOLD));
        lblSummary.setForeground(Theme.INK);
        card.body.add(lblSummary, BorderLayout.NORTH);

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
        Widgets.styleTable(table);
        int[] widths = {34, 190, 110, 110, 80, 360, 130, 90, 120, 160, 180, 100, 90, 90, 90, 120};
        for (int i = 0; i < widths.length; i++) table.getColumnModel().getColumn(i).setPreferredWidth(px(widths[i]));
        table.getColumnModel().getColumn(6).setCellRenderer(new Widgets.PillRenderer());
        Widgets.CellRenderer exceedsRenderer = new Widgets.CellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            public Component getTableCellRendererComponent(JTable t, Object v, boolean sel, boolean foc, int r, int c) {
                Component comp = super.getTableCellRendererComponent(t, v, sel, foc, r, c);
                String text = String.valueOf(v);
                if (text.contains("exceeds S") || text.contains("> S")) comp.setForeground(Theme.WARN);
                return comp;
            }
        };
        table.getColumnModel().getColumn(1).setCellRenderer(exceedsRenderer);
        table.getColumnModel().getColumn(10).setCellRenderer(exceedsRenderer);

        txtTrace = textView("");
        JTextArea txtMethod = textView(methodText());

        JScrollPane logScroll = Widgets.scroll(table);
        logScroll.setBorder(BorderFactory.createLineBorder(Theme.LINE));
        logScroll.getViewport().setBackground(Theme.CARD);
        logScroll.getViewport().setOpaque(true);
        JScrollPane traceScroll = Widgets.scroll(txtTrace);
        traceScroll.setBorder(BorderFactory.createLineBorder(Theme.LINE));
        JScrollPane methodScroll = Widgets.scroll(txtMethod);
        methodScroll.setBorder(BorderFactory.createLineBorder(Theme.LINE));

        CardLayout views = new CardLayout();
        JPanel content = Widgets.transparent(views);
        content.add(logScroll, "log");
        content.add(traceScroll, "trace");
        content.add(methodScroll, "method");
        card.body.add(content, BorderLayout.CENTER);

        Widgets.Segmented tabs = new Widgets.Segmented(
                new String[]{"log", "trace", "method"},
                new String[]{"Experiment log", "Plan and trace", "Method"}, null);
        tabs.setName("tabs");
        tabs.addActionListener(e -> views.show(content, (String) tabs.getSelectedItem()));
        card.addAction(tabs);
        return card;
    }

    private static JTextArea textView(String text) {
        JTextArea t = new JTextArea(text);
        t.setEditable(false);
        t.setLineWrap(true);
        t.setWrapStyleWord(true);
        t.setFont(Theme.mono(0.92f));
        t.setForeground(Theme.INK);
        t.setBackground(Theme.CARD);
        t.setBorder(BorderFactory.createEmptyBorder(px(8), px(12), px(8), px(12)));
        return t;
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
        String modeTag = isHeatmapMode ? " · heatmap" : " · editable";

        cardA.setSubtitle(m + "×" + k + modeTag);
        cardB.setSubtitle(k + "×" + n + modeTag);
        cardC.setSubtitle(m + "×" + n + (isHeatmapMode ? " · heatmap" : " · result"));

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
        int gap = px(maxDim > 10 ? 2 : 5);
        Font cellFont = Theme.mono(maxDim > 12 ? 0.78f : 0.95f);
        Color tint = tintOf(wrapper);

        JPanel p = Widgets.transparent(new GridLayout(rows, cols, gap, gap));
        p.setBorder(BorderFactory.createEmptyBorder(px(2), px(2), px(2), px(2)));
        JTextField[][] arr = new JTextField[rows][cols];
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                JTextField tf = new Widgets.CellField("0", cellFont);
                tf.setEditable(editable);
                tf.setBackground(tint);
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
        chipA.setText("A " + currentA.rows + "×" + currentA.cols);
        chipB.setText("B " + currentB.rows + "×" + currentB.cols);
        chipC.setText("C " + currentA.rows + "×" + currentB.cols);
        chipSeed.setText("seed " + ((Number) spinSeed.getValue()).longValue());
        chipS.setText("S " + StoragePanel.bytes(sliderBudget.getValue()));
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

    private Color tintOf(JPanel wrapper) {
        return wrapper == gridAWrapper ? Theme.A_TINT : wrapper == gridBWrapper ? Theme.B_TINT : Theme.C_TINT;
    }

    private static Color alpha(Color c, int a) {
        return new Color(c.getRed(), c.getGreen(), c.getBlue(), a);
    }

    private void clearHighlights() {
        if (isHeatmapMode) {
            if (heatmapA != null) heatmapA.clearHighlight();
            if (heatmapB != null) heatmapB.clearHighlight();
            if (heatmapC != null) heatmapC.clearHighlight();
        } else if (fieldsA != null) {
            for (JTextField[] row : fieldsA) for (JTextField tf : row) tf.setBackground(Theme.A_TINT);
            for (JTextField[] row : fieldsB) for (JTextField tf : row) tf.setBackground(Theme.B_TINT);
            for (JTextField[] row : fieldsC) for (JTextField tf : row) tf.setBackground(Theme.C_TINT);
        }
    }

    private void highlightRegion(int r0, int r1, int c0, int c1, String statusText) {
        if (isHeatmapMode) {
            heatmapA.setHighlightRegion(r0, r1, 0, currentA.cols, alpha(Theme.A, 120));
            heatmapB.setHighlightRegion(0, currentB.rows, c0, c1, alpha(Theme.B, 120));
            heatmapC.setHighlightRegion(r0, r1, c0, c1, alpha(Theme.C, 130), statusText);
        } else {
            clearHighlights();
            for (int r = r0; r < r1 && r < fieldsA.length; r++)
                for (int t = 0; t < fieldsA[0].length; t++) fieldsA[r][t].setBackground(Theme.A_HI);
            for (int t = 0; t < fieldsB.length; t++)
                for (int c = c0; c < c1 && c < fieldsB[0].length; c++) fieldsB[t][c].setBackground(Theme.B_HI);
            for (int r = r0; r < r1 && r < fieldsC.length; r++)
                for (int c = c0; c < c1 && c < fieldsC[0].length; c++) fieldsC[r][c].setBackground(Theme.C_HI);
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
