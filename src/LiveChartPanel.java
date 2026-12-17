import java.awt.*;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.swing.*;

public class LiveChartPanel extends JPanel {
    private final Map<String, MatrixAlgo.RunResult> latestResults = new LinkedHashMap<>();

    public LiveChartPanel() {
        setPreferredSize(new Dimension(360, 420));
        setBackground(Color.WHITE);
        setBorder(BorderFactory.createTitledBorder("Live Performance & Memory Charts"));
    }

    public void updateResult(MatrixAlgo.RunResult res) {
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
        Graphics2D g2 = (Graphics2D) g;
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        int w = getWidth();
        int h = getHeight();
        int halfH = (h - 40) / 2;

        drawBarChart(g2, 20, 25, w - 40, halfH - 15, "Runtime (microseconds)", true);
        drawBarChart(g2, 20, halfH + 25, w - 40, halfH - 15, "Scratch Memory (Bytes) vs Budget", false);
    }

    private void drawBarChart(Graphics2D g2, int x, int y, int w, int h, String title, boolean isRuntime) {
        g2.setColor(new Color(248, 249, 250));
        g2.fillRect(x, y, w, h);
        g2.setColor(Color.LIGHT_GRAY);
        g2.drawRect(x, y, w, h);

        g2.setColor(Color.DARK_GRAY);
        g2.setFont(new Font("SansSerif", Font.BOLD, 12));
        g2.drawString(title, x + 8, y + 16);

        if (latestResults.isEmpty()) {
            g2.setFont(new Font("SansSerif", Font.ITALIC, 11));
            g2.drawString("Click 'Run' or 'Compare All' to plot...", x + 15, y + h / 2);
            return;
        }

        double maxVal = 1.0;
        long currentBudget = 0;
        for (MatrixAlgo.RunResult r : latestResults.values()) {
            double val = isRuntime ? (r.runtimeNanos / 1000.0) : r.scratchBytes;
            if (val > maxVal) maxVal = val;
            currentBudget = r.budgetBytes;
        }
        if (!isRuntime && currentBudget > maxVal) maxVal = currentBudget;

        int plotTop = y + 28;
        int plotBottom = y + h - 32;
        int plotH = Math.max(20, plotBottom - plotTop);

        int count = latestResults.size();
        int slotW = (w - 30) / Math.max(1, count);
        int barW = Math.min(55, slotW - 16);
        Color[] colors = {new Color(108, 117, 125), new Color(13, 110, 253), new Color(25, 135, 84)};

        int idx = 0;
        for (MatrixAlgo.RunResult r : latestResults.values()) {
            double val = isRuntime ? (r.runtimeNanos / 1000.0) : r.scratchBytes;
            int barH = (int) ((val / maxVal) * plotH);
            int bx = x + 15 + idx * slotW + (slotW - barW) / 2;
            int by = plotBottom - barH;

            g2.setColor(colors[idx % colors.length]);
            g2.fillRect(bx, by, barW, barH);

            g2.setColor(Color.BLACK);
            g2.setFont(new Font("SansSerif", Font.PLAIN, 10));
            String valStr = isRuntime ? String.format("%.1f µs", val) : (r.scratchBytes + " B");
            g2.drawString(valStr, bx, by - 4);

            String shortName = r.algoName.split(" ")[0];
            g2.drawString(shortName, bx, plotBottom + 14);
            if (!isRuntime) {
                g2.setColor(new Color(180, 40, 40));
                g2.drawString(String.format("err:%.1e", r.numericalError), bx - 4, plotBottom + 26);
            }
            idx++;
        }

        // Vẽ đường vạch đỏ thể hiện Scratch Budget
        if (!isRuntime && currentBudget > 0) {
            int budgetY = plotBottom - (int) ((currentBudget / maxVal) * plotH);
            g2.setColor(Color.RED);
            Stroke old = g2.getStroke();
            g2.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_BEVEL, 0, new float[]{4}, 0));
            g2.drawLine(x + 8, budgetY, x + w - 8, budgetY);
            g2.setStroke(old);
            g2.drawString("Budget: " + currentBudget + "B", x + w - 95, Math.max(plotTop + 10, budgetY - 3));
        }
    }
}