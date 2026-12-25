import java.awt.*;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.swing.*;

public class LiveChartPanel extends JPanel {
    private final Map<String, MatrixAlgo.RunResult> latestResults = new LinkedHashMap<>();

    public LiveChartPanel() {
        setPreferredSize(new Dimension(Theme.px(340), Theme.px(380)));
        setOpaque(false);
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
        Graphics2D g2 = Widgets.smooth(g);
        int w = getWidth();
        int h = getHeight();
        int gap = Theme.px(14);
        int halfH = Math.max(80, (h - gap) / 2);

        drawBarChart(g2, 0, 0, Math.max(120, w), halfH, "Runtime", "median of the timed trials", true);
        drawBarChart(g2, 0, halfH + gap, Math.max(120, w), halfH, "Scratch memory", "against the declared budget S", false);
        g2.dispose();
    }

    private void drawBarChart(Graphics2D g2, int x, int y, int w, int h, String title, String subtitle, boolean isRuntime) {
        Font bold = Theme.font(0.95f, Font.BOLD), small = Theme.font(0.82f, Font.PLAIN), tiny = Theme.font(0.78f, Font.PLAIN);
        FontMetrics fb = g2.getFontMetrics(bold), fs = g2.getFontMetrics(small), ft = g2.getFontMetrics(tiny);

        g2.setColor(Theme.FIELD);
        g2.fillRoundRect(x, y, w, h, Theme.px(12), Theme.px(12));
        g2.setColor(Theme.LINE);
        g2.drawRoundRect(x, y, w - 1, h - 1, Theme.px(12), Theme.px(12));

        int pad = Theme.px(12);
        g2.setFont(bold);
        g2.setColor(Theme.INK);
        g2.drawString(title, x + pad, y + pad + fb.getAscent());
        g2.setFont(small);
        g2.setColor(Theme.MUTED);
        g2.drawString(subtitle, x + pad + fb.stringWidth(title) + Theme.px(8), y + pad + fb.getAscent());

        if (latestResults.isEmpty()) {
            g2.setFont(small.deriveFont(Font.ITALIC));
            g2.setColor(Theme.FAINT);
            String hint = "Run an algorithm, or Compare all 3, to plot.";
            g2.drawString(hint, x + (w - g2.getFontMetrics().stringWidth(hint)) / 2, y + h / 2 + Theme.px(8));
            return;
        }

        double maxVal = 1.0;
        long budget = 0;
        for (MatrixAlgo.RunResult r : latestResults.values()) {
            double val = isRuntime ? (r.runtimeNanos / 1_000.0) : r.scratchBytes;
            if (Double.isFinite(val) && val > maxVal) maxVal = val;
            budget = Math.max(budget, r.budgetBytes);
        }
        if (!isRuntime && budget > maxVal) maxVal = budget;
        // When one bar dwarfs the budget (Strassen's estimate), clip it so that S and the other bars stay readable.
        boolean clipped = !isRuntime && budget > 0 && maxVal > 3.2 * budget;
        if (clipped) maxVal = 2.2 * budget;

        int plotTop = y + pad + fb.getHeight() + fs.getHeight() + ft.getHeight() + Theme.px(8);
        int labelRows = isRuntime ? 1 : 2;
        int plotBottom = y + h - pad - ft.getHeight() * labelRows - Theme.px(4);
        int plotH = Math.max(20, plotBottom - plotTop);

        // light grid: three horizontal lines
        g2.setColor(Theme.LINE);
        for (int i = 0; i <= 3; i++) {
            int gy = plotBottom - plotH * i / 3;
            g2.drawLine(x + pad, gy, x + w - pad, gy);
        }

        int count = latestResults.size();
        int innerW = Math.max(40, w - 2 * pad);
        int slotW = innerW / Math.max(1, count);
        int barW = Math.max(18, Math.min(Theme.px(64), slotW - Theme.px(22)));

        int idx = 0;
        for (MatrixAlgo.RunResult r : latestResults.values()) {
            double rawVal = isRuntime ? (r.runtimeNanos / 1_000.0) : r.scratchBytes;
            double ratio = Math.max(0.0, Math.min(1.0, rawVal / maxVal));
            int barH = rawVal <= 0 ? 0 : Math.max(3, (int) Math.round(ratio * plotH));
            int bx = x + pad + idx * slotW + (slotW - barW) / 2;
            int by = plotBottom - barH;

            Color barCol = Theme.algorithmColor(r.algoName);
            if (barH > 0) {
                int arc = Math.min(Theme.px(8), barW / 2);
                g2.setColor(barCol);
                g2.fillRoundRect(bx, by, barW, barH + arc, arc, arc);              // rounded top ...
                g2.setColor(Theme.FIELD);
                g2.fillRect(bx - 1, plotBottom + 1, barW + 2, arc + 2);            // ... square bottom on the baseline
                g2.setColor(Theme.LINE);
                g2.drawLine(x + pad, plotBottom, x + w - pad, plotBottom);
                if (clipped && rawVal > maxVal) {                                   // break mark: the bar is cut
                    int my = by + Theme.px(14);
                    g2.setColor(Theme.FIELD);
                    g2.setStroke(new BasicStroke(Theme.px(4)));
                    g2.drawLine(bx - 3, my + Theme.px(5), bx + barW + 3, my - Theme.px(5));
                    g2.setStroke(new BasicStroke(1f));
                }
            }

            boolean over = !isRuntime && r.scratchBytes > r.budgetBytes;
            g2.setFont(tiny);
            g2.setColor(over ? Theme.WARN : Theme.INK);
            String valStr = isRuntime ? formatMicros(rawVal) : formatBytes((long) rawVal);
            g2.drawString(valStr, bx + (barW - ft.stringWidth(valStr)) / 2, by - Theme.px(4));

            String shortName = shortAlgoName(r.algoName);
            g2.setColor(Theme.MUTED);
            g2.drawString(shortName, bx + (barW - ft.stringWidth(shortName)) / 2, plotBottom + ft.getAscent() + Theme.px(4));

            if (!isRuntime) {
                String errStr = String.format("err %.0e", r.numericalError);
                g2.setColor(r.numericalError == 0.0 ? Theme.OK : Theme.BAD);
                g2.drawString(errStr, bx + (barW - ft.stringWidth(errStr)) / 2, plotBottom + 2 * ft.getAscent() + Theme.px(6));
            }
            idx++;
        }

        if (!isRuntime && budget > 0) {
            double ratio = Math.max(0.0, Math.min(1.0, (double) budget / maxVal));
            int budgetY = plotBottom - (int) Math.round(ratio * plotH);
            g2.setColor(Theme.SCRATCH);
            Stroke old = g2.getStroke();
            g2.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_BEVEL, 0, new float[]{5, 4}, 0));
            g2.drawLine(x + pad, budgetY, x + w - pad, budgetY);
            g2.setStroke(old);
            String bLabel = "S = " + formatBytes(budget);
            int bW = ft.stringWidth(bLabel) + Theme.px(12);
            int bH = ft.getHeight() + Theme.px(2);
            int bx = x + pad, byy = Math.max(plotTop, budgetY - bH - Theme.px(3));
            g2.setColor(new Color(0xFFEDD9));
            g2.fillRoundRect(bx, byy, bW, bH, bH, bH);
            g2.setColor(new Color(0xB84E00));
            g2.setFont(tiny);
            g2.drawString(bLabel, bx + Theme.px(6), byy + ft.getAscent() + 1);
        }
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

    /** Binary units: 1 KiB = 1024 B (the old "KB"/"MB" labels were 1024-based too). Same text as the storage panel. */
    private static String formatBytes(long bytes) {
        return StoragePanel.bytes(bytes);
    }
}
