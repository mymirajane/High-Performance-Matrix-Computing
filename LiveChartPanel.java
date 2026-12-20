import java.awt.*;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.swing.*;

public class LiveChartPanel extends JPanel {

    private final Map<String, MatrixAlgo.RunResult> latestResults =
            new LinkedHashMap<>();

    public LiveChartPanel() {

        setPreferredSize(new Dimension(360, 420));

        setBackground(Color.WHITE);

        setBorder(
                BorderFactory.createTitledBorder(
                        "Live Performance & Memory Charts"
                )
        );
    }

    public void updateResult(MatrixAlgo.RunResult res) {

        if (res == null) {
            return;
        }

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

        g2.setRenderingHint(
                RenderingHints.KEY_ANTIALIASING,
                RenderingHints.VALUE_ANTIALIAS_ON
        );

        int w = getWidth();
        int h = getHeight();

        int padX = 16;
        int gap = 14;

        int halfH = Math.max(
                80,
                (h - 36 - gap) / 2
        );

        drawBarChart(
                g2,
                padX,
                24,
                Math.max(120, w - 2 * padX),
                halfH,
                "Runtime",
                true
        );

        drawBarChart(
                g2,
                padX,
                24 + halfH + gap,
                Math.max(120, w - 2 * padX),
                halfH,
                "Scratch Memory vs Budget",
                false
        );
    }

    private void drawBarChart(
            Graphics2D g2,
            int x,
            int y,
            int w,
            int h,
            String title,
            boolean isRuntime) {

        g2.setColor(new Color(248, 249, 250));
        g2.fillRect(x, y, w, h);

        g2.setColor(Color.LIGHT_GRAY);
        g2.drawRect(x, y, w, h);

        g2.setColor(Color.DARK_GRAY);

        g2.setFont(
                new Font("SansSerif", Font.BOLD, 12)
        );

        g2.drawString(title, x + 8, y + 16);

        if (latestResults.isEmpty()) {

            g2.setFont(
                    new Font("SansSerif", Font.ITALIC, 11)
            );

            g2.drawString(
                    "Click 'Run' or 'Compare All 3' to plot...",
                    x + 14,
                    y + h / 2
            );

            return;
        }

        double maxVal = 1.0;

        long budget = 0;

        for (MatrixAlgo.RunResult r : latestResults.values()) {

            double val = isRuntime
                    ? r.runtimeNanos / 1000.0
                    : r.scratchBytes;

            if (Double.isFinite(val) && val > maxVal) {

                maxVal = val;
            }

            budget = Math.max(
                    budget,
                    r.budgetBytes
            );
        }

        if (!isRuntime && budget > maxVal) {

            maxVal = budget;
        }

        int plotTop = y + 32;
        int plotBottom = y + h - 38;

        int plotH = Math.max(
                20,
                plotBottom - plotTop
        );

        int count = latestResults.size();

        int innerW = Math.max(40, w - 24);

        int slotW = innerW / Math.max(1, count);

        int barW = Math.max(
                18,
                Math.min(64, slotW - 18)
        );

        Color[] colors = {

                new Color(108, 117, 125),
                new Color(13, 110, 253),
                new Color(25, 135, 84)
        };

        FontMetrics fm = g2.getFontMetrics(
                new Font("SansSerif", Font.PLAIN, 10)
        );

        int idx = 0;

        for (MatrixAlgo.RunResult r : latestResults.values()) {

            double rawVal = isRuntime
                    ? r.runtimeNanos / 1000.0
                    : r.scratchBytes;

            double ratio = Math.max(
                    0.0,
                    Math.min(1.0, rawVal / maxVal)
            );

            int barH = (int) Math.round(ratio * plotH);

            int bx = x + 12
                    + idx * slotW
                    + (slotW - barW) / 2;

            int by = plotBottom - barH;

            Color barCol = colors[idx % colors.length];

            g2.setColor(barCol);

            g2.fillRect(bx, by, barW, barH);

            g2.setColor(barCol.darker());

            g2.drawRect(bx, by, barW, barH);

            g2.setColor(Color.BLACK);

            g2.setFont(
                    new Font("SansSerif", Font.PLAIN, 10)
            );

            String valStr = isRuntime
                    ? formatMicros(rawVal)
                    : formatBytes((long) rawVal);

            int valW = fm.stringWidth(valStr);

            g2.drawString(
                    valStr,
                    bx + (barW - valW) / 2,
                    Math.max(y + 26, by - 4)
            );

            String shortName = shortAlgoName(r.algoName);

            int nameW = fm.stringWidth(shortName);

            g2.drawString(
                    shortName,
                    bx + (barW - nameW) / 2,
                    plotBottom + 13
            );

            if (!isRuntime) {

                String errStr = String.format(
                        "err:%.1e",
                        r.numericalError
                );

                int errW = fm.stringWidth(errStr);

                g2.setColor(new Color(180, 40, 40));

                g2.drawString(
                        errStr,
                        bx + (barW - errW) / 2,
                        plotBottom + 26
                );
            }

            idx++;
        }

        if (!isRuntime && budget > 0) {

            double ratio = Math.max(
                    0.0,
                    Math.min(1.0, (double) budget / maxVal)
            );

            int budgetY = plotBottom
                    - (int) Math.round(ratio * plotH);

            g2.setColor(Color.RED);

            Stroke old = g2.getStroke();

            g2.setStroke(
                    new BasicStroke(
                            1.5f,
                            BasicStroke.CAP_BUTT,
                            BasicStroke.JOIN_BEVEL,
                            0,
                            new float[]{4},
                            0
                    )
            );

            g2.drawLine(
                    x + 8,
                    budgetY,
                    x + w - 8,
                    budgetY
            );

            g2.setStroke(old);

            String bLabel = "Budget: " + formatBytes(budget);

            int bW = fm.stringWidth(bLabel);

            g2.drawString(
                    bLabel,
                    x + w - bW - 10,
                    Math.max(plotTop + 10, budgetY - 3)
            );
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

        if (micros >= 1_000_000.0) {

            return String.format(
                    "%.2f s",
                    micros / 1_000_000.0
            );
        }

        if (micros >= 1000.0) {

            return String.format(
                    "%.1f ms",
                    micros / 1000.0
            );
        }

        return String.format("%.1f µs", micros);
    }

    private static String formatBytes(long bytes) {

        if (bytes >= 1024L * 1024L) {

            return String.format(
                    "%.1f MB",
                    bytes / (1024.0 * 1024.0)
            );
        }

        if (bytes >= 1024L) {

            return String.format(
                    "%.1f KB",
                    bytes / 1024.0
            );
        }

        return bytes + " B";
    }
}