import java.awt.*;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.swing.*;

public class LiveChartPanel extends JPanel {
    private static final long serialVersionUID = 1L;
    private static final int CHART_RUNTIME = 0;
    private static final int CHART_SCRATCH = 1;
    private static final int CHART_TRAFFIC = 2;

    private final Map<String, MatrixAlgo.RunResult> latestResults = new LinkedHashMap<>();

    public LiveChartPanel() {
        setPreferredSize(UiScale.dim(380, 560));
        setBackground(Color.WHITE);
        setBorder(BorderFactory.createTitledBorder("Live Performance & Memory Charts"));
    }

    public void updateResult(MatrixAlgo.RunResult res) {
        if (res == null) return;
        latestResults.put(res.algoName, res);
        repaint();
    }

    public void clearResults() {
        latestResults.clear();
        repaint();
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        // Logical pixels scaled by the system font ratio (see UiScale).
        float scale = UiScale.factor();
        g2.scale(scale, scale);
        int w = Math.round(getWidth() / scale);
        int h = Math.round(getHeight() / scale);
        int padX = 16;
        int gap = 12;
        int chartH = Math.max(80, (h - 36 - 34 - 2 * gap) / 3);
        int chartW = Math.max(120, w - 2 * padX);

        drawBarChart(g2, padX, 24, chartW, chartH, "Runtime (median)", CHART_RUNTIME);
        drawBarChart(g2, padX, 24 + chartH + gap, chartW, chartH, "Scratch peak vs Budget", CHART_SCRATCH);
        drawBarChart(g2, padX, 24 + 2 * (chartH + gap), chartW, chartH, "Memory traffic estimate (model)", CHART_TRAFFIC);
        drawCaption(g2, padX, 24 + 3 * chartH + 2 * gap + 16);
        g2.dispose();
    }

    /** States the configuration behind the bars: bars from different budgets must not be compared by eye. */
    private void drawCaption(Graphics2D g2, int x, int y) {
        if (latestResults.isEmpty()) return;
        java.util.Set<Long> budgets = new java.util.TreeSet<>();
        for (MatrixAlgo.RunResult r : latestResults.values()) budgets.add(r.budgetBytes);
        g2.setFont(new Font("SansSerif", Font.PLAIN, 11));
        if (budgets.size() == 1) {
            g2.setColor(Color.DARK_GRAY);
            g2.drawString("Latest run of each algorithm, all with S = " + formatBytes(budgets.iterator().next()), x, y);
        } else {
            g2.setColor(new Color(176, 112, 0));
            g2.drawString("Bars use different budgets S: compare them in the experiment log", x, y);
        }
        for (MatrixAlgo.RunResult r : latestResults.values()) {
            if (isStrassenFallback(r)) {
                g2.setColor(new Color(176, 112, 0));
                g2.drawString(r.overBudgetNeedBytes > 0
                        ? "Over budget: Strassen needs " + formatBytes(r.overBudgetNeedBytes) + " > S, plain kernel ran"
                        : "Strassen L=0: this shape cannot be split, so the plain kernel ran",
                        x, y + 14);
                break;
            }
        }
    }

    /** Strassen that ran at depth 0 (plain i-k-j kernel): S too small, or the shape cannot be split. */
    private static boolean isStrassenFallback(MatrixAlgo.RunResult r) {
        return r.algoName != null && r.algoName.startsWith("Strassen") && r.plan != null && r.plan.startsWith("L=0");
    }

    /** "Strassen L=2": the recursion depth that was actually used, read from the plan text. */
    private static String strassenLabel(MatrixAlgo.RunResult r) {
        String p = r.plan == null ? "" : r.plan;
        int i = p.indexOf("L=");
        if (i < 0) return "Strassen";
        int j = i + 2;
        while (j < p.length() && Character.isDigit(p.charAt(j))) j++;
        return "Strassen L=" + p.substring(i + 2, j);
    }

    private static double valueOf(MatrixAlgo.RunResult r, int chart) {
        switch (chart) {
            case CHART_RUNTIME: return r.runtimeNanos / 1_000.0; // microseconds
            case CHART_SCRATCH: return r.scratchBytes;
            default: return r.trafficModelBytes;
        }
    }

    private void drawBarChart(Graphics2D g2, int x, int y, int w, int h, String title, int chart) {
        g2.setColor(new Color(248, 249, 250));
        g2.fillRect(x, y, w, h);
        g2.setColor(Color.LIGHT_GRAY);
        g2.drawRect(x, y, w, h);

        g2.setColor(Color.DARK_GRAY);
        g2.setFont(new Font("SansSerif", Font.BOLD, 12));
        g2.drawString(title, x + 8, y + 16);

        if (latestResults.isEmpty()) {
            g2.setFont(new Font("SansSerif", Font.ITALIC, 11));
            g2.drawString("Click 'Run' or 'Compare All 3' to plot...", x + 14, y + h / 2);
            return;
        }

        double maxVal = 1.0;
        long budget = 0;
        for (MatrixAlgo.RunResult r : latestResults.values()) {
            double val = valueOf(r, chart);
            if (Double.isFinite(val) && val > maxVal) maxVal = val;
            budget = Math.max(budget, r.budgetBytes);
        }
        if (chart == CHART_SCRATCH && budget > maxVal) maxVal = budget;

        int plotTop = y + 32;
        int plotBottom = y + h - 30;
        int plotH = Math.max(20, plotBottom - plotTop);

        int count = latestResults.size();
        int innerW = Math.max(40, w - 24);
        int slotW = innerW / Math.max(1, count);
        int barW = Math.max(18, Math.min(64, slotW - 18));

        FontMetrics fm = g2.getFontMetrics(new Font("SansSerif", Font.PLAIN, 10));
        int idx = 0;
        for (MatrixAlgo.RunResult r : latestResults.values()) {
            double rawVal = valueOf(r, chart);
            double ratio = Math.max(0.0, Math.min(1.0, rawVal / maxVal));
            int barH = (int) Math.round(ratio * plotH);
            int bx = x + 12 + idx * slotW + (slotW - barW) / 2;
            int by = plotBottom - barH;

            Color barCol = colorFor(r.algoName);
            g2.setColor(barCol);
            g2.fillRect(bx, by, barW, barH);
            g2.setColor(barCol.darker());
            g2.drawRect(bx, by, barW, barH);

            g2.setColor(Color.BLACK);
            g2.setFont(new Font("SansSerif", Font.PLAIN, 10));
            String valStr = chart == CHART_RUNTIME ? formatMicros(rawVal) : formatBytes((long) rawVal);
            if (chart == CHART_SCRATCH && r.overBudgetNeedBytes > 0) {
                String withNeed = valStr + " (needs " + formatBytes(r.overBudgetNeedBytes) + ")";
                if (fm.stringWidth(withNeed) <= slotW - 4) { valStr = withNeed; g2.setColor(new Color(176, 112, 0)); }
            }
            int valW = fm.stringWidth(valStr);
            g2.drawString(valStr, bx + (barW - valW) / 2, Math.max(y + 26, by - 4));

            boolean strassen = r.algoName != null && r.algoName.startsWith("Strassen");
            String shortName = strassen ? strassenLabel(r) : shortAlgoName(r.algoName);
            int nameW = fm.stringWidth(shortName);
            g2.setColor(isStrassenFallback(r) ? new Color(176, 112, 0) : Color.BLACK);
            g2.drawString(shortName, bx + (barW - nameW) / 2, plotBottom + 13);
            g2.setColor(Color.BLACK);

            if (chart == CHART_SCRATCH) {
                String errStr = String.format("err:%.1e", r.numericalError);
                int errW = fm.stringWidth(errStr);
                g2.setColor(new Color(180, 40, 40));
                g2.drawString(errStr, bx + (barW - errW) / 2, plotBottom + 25);
            }
            idx++;
        }

        if (chart == CHART_SCRATCH && budget > 0) {
            double ratio = Math.max(0.0, Math.min(1.0, (double) budget / maxVal));
            int budgetY = plotBottom - (int) Math.round(ratio * plotH);
            g2.setColor(Color.RED);
            Stroke old = g2.getStroke();
            g2.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_BEVEL, 0, new float[]{4}, 0));
            g2.drawLine(x + 8, budgetY, x + w - 8, budgetY);
            g2.setStroke(old);
            String bLabel = "Budget: " + formatBytes(budget);
            int bW = fm.stringWidth(bLabel);
            g2.drawString(bLabel, x + 12, Math.max(plotTop + 10, budgetY - 3));   // left side: the right-hand bar is often the one near the line
        }
    }

    private static Color colorFor(String name) {
        if (name != null && name.startsWith("Column")) return new Color(13, 110, 253);  // Packing
        if (name != null && name.startsWith("Strassen")) return new Color(25, 135, 84);  // Strassen
        return new Color(108, 117, 125);                                                 // Standard
    }

    private static String shortAlgoName(String name) {
        if (name == null) return "";
        if (name.startsWith("Standard")) return "Standard";
        if (name.startsWith("Column")) return "Packing";
        if (name.startsWith("Strassen")) return "Strassen";
        return name.split(" ")[0];
    }

    private static String formatMicros(double micros) {
        if (micros >= 1_000_000.0) return String.format("%.2f s", micros / 1_000_000.0);
        if (micros >= 1_000.0) return String.format("%.1f ms", micros / 1_000.0);
        return String.format("%.1f µs", micros);
    }

    /** Binary units (KiB = 1024 B), the convention used throughout the report. */
    static String formatBytes(long bytes) {
        if (bytes >= 1024L * 1024L * 1024L) return trim(bytes / (1024.0 * 1024.0 * 1024.0)) + " GiB";
        if (bytes >= 1024L * 1024L) return trim(bytes / (1024.0 * 1024.0)) + " MiB";
        if (bytes >= 1024L) return trim(bytes / 1024.0) + " KiB";
        return bytes + " B";
    }

    private static String trim(double v) {
        String s = String.format(java.util.Locale.ROOT, "%.2f", v);
        return s.indexOf('.') < 0 ? s : s.replaceAll("0+$", "").replaceAll("\\.$", "");
    }
}
