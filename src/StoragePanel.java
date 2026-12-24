import java.awt.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.swing.JPanel;
import javax.swing.Scrollable;

/**
 * "Storage and data movement".
 *
 * Left: where the bytes live. A, B and C are row-major double[] arrays (8 B per element), drawn on one common
 * scale, and the scratch the chosen algorithm needs is compared with the declared budget S.
 *
 * Right: how the data move. Each algorithm that has run on the current matrices shows its element accesses
 * (reads, writes, and the part of them that are pure copies) as counted by the algorithm itself, next to the
 * compulsory minimum (A and B read once). These are accesses, not cache traffic: the cache is not modelled here.
 *
 * Everything is laid out from the font metrics of the look-and-feel, so it scales with the system font size.
 */
public class StoragePanel extends JPanel implements Scrollable {
    private static final Color COL_A = Theme.A;
    private static final Color COL_B = Theme.B;
    private static final Color COL_C = Theme.C;
    private static final Color COL_SCRATCH = Theme.SCRATCH;
    private static final Color OK_GREEN = Theme.OK;
    private static final Color BAD_RED = Theme.BAD;
    private static final Color GRID = Theme.LINE;

    private int m = 1, k = 1, n = 1;
    private String algo = "Standard Reference";
    private long budget = 0;
    private final Map<String, MatrixAlgo.RunResult> results = new LinkedHashMap<>();

    public StoragePanel() {
        setOpaque(false);
        setFont(Theme.font(0.95f, Font.PLAIN));
    }

    /** The problem and the selected strategy. Results are dropped when the shapes change (they describe other data). */
    public void setProblem(int m, int k, int n, String selectedAlgo, long budgetBytes) {
        if (m != this.m || k != this.k || n != this.n) results.clear();
        this.m = m; this.k = k; this.n = n;
        this.algo = selectedAlgo;
        this.budget = budgetBytes;
        revalidate();
        repaint();
    }

    public void updateResult(MatrixAlgo.RunResult r) {
        if (r != null) results.put(r.algoName, r);
        repaint();
    }

    public void clearResults() {
        results.clear();
        repaint();
    }

    @Override
    public Dimension getPreferredSize() {
        FontMetrics fm = getFontMetrics(getFont());
        return new Dimension(600, fm.getHeight() * 13 + 40);
    }

    @Override
    public Dimension getMinimumSize() {
        FontMetrics fm = getFontMetrics(getFont());
        return new Dimension(300, fm.getHeight() * 8);
    }

    // ------------------------------------------------------------------------------------ formatting

    static String bytes(long b) {
        if (b >= 1L << 30) return trim(b / (double) (1L << 30)) + " GiB";
        if (b >= 1L << 20) return trim(b / (double) (1L << 20)) + " MiB";
        if (b >= 1L << 10) return trim(b / 1024.0) + " KiB";
        return b + " B";
    }

    static String count(long c) {
        if (c >= 1_000_000_000L) return trim(c / 1e9) + " G";
        if (c >= 1_000_000L) return trim(c / 1e6) + " M";
        if (c >= 10_000L) return trim(c / 1e3) + " K";
        return Long.toString(c);
    }

    static String nanos(long ns) {
        if (ns >= 1_000_000_000L) return String.format(java.util.Locale.ROOT, "%.2f s", ns / 1e9);
        if (ns >= 1_000_000L) return String.format(java.util.Locale.ROOT, "%.2f ms", ns / 1e6);
        if (ns >= 1_000L) return String.format(java.util.Locale.ROOT, "%.1f µs", ns / 1e3);
        return ns + " ns";
    }

    private static String trim(double v) {
        String s = String.format(java.util.Locale.ROOT, "%.2f", v);
        return s.indexOf('.') < 0 ? s : s.replaceAll("0+$", "").replaceAll("\\.$", "");
    }

    private static String shortName(String name) {
        if (name.startsWith("Standard")) return "Standard";
        if (name.startsWith("Column")) return "Packing";
        if (name.startsWith("Strassen")) return "Strassen";
        return name;
    }

    private static List<String> wrap(String text, FontMetrics fm, int width) {
        List<String> lines = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String word : text.split(" ")) {
            String trial = cur.length() == 0 ? word : cur + " " + word;
            if (cur.length() > 0 && fm.stringWidth(trial) > width) {
                lines.add(cur.toString());
                cur = new StringBuilder(word);
            } else {
                cur = new StringBuilder(trial);
            }
        }
        if (cur.length() > 0) lines.add(cur.toString());
        return lines;
    }

    private String describe() {
        return planText(algo, m, k, n, budget);
    }

    /** What the algorithm does with the bytes and with S, in the terms of the code that runs (A is m x k, B is k x n). */
    static String planText(String algo, int m, int k, int n, long budget) {
        if (algo.startsWith("Standard")) {
            return "C[i][j] = sum over t of A[i][t] * B[t][j]. A is read along a row (contiguous); B is read down a column, "
                    + "n = " + n + " elements = " + (n * 8L) + " B apart for every step. No scratch.";
        }
        if (algo.startsWith("Column")) {
            long colBytes = (long) k * Double.BYTES;
            if (budget >= colBytes) {
                int w = (int) Math.min(n, budget / colBytes);
                int panels = (n + w - 1) / w;
                return "w = min(n, S / (8k)) = " + w + " columns of B are copied into one contiguous scratch panel (" + bytes((long) w * colBytes)
                        + "), then every row of A is multiplied with the packed columns in stride 1. " + panels + " panel" + (panels == 1 ? "" : "s") + ".";
            }
            int bk = (int) Math.max(1, budget / Double.BYTES);
            return "S is smaller than one column of B (" + bytes(colBytes) + "): B is copied in chunks of " + bk
                    + " elements and C is accumulated (+=) once per chunk.";
        }
        int padded = 1;
        while (padded < Math.max(m, Math.max(k, n))) padded <<= 1;
        return "A and B are zero-padded to " + padded + "x" + padded + " (next power of two), split into quadrants and multiplied with 7 products per level "
                + "(leaf <= 64: plain triple loop). Every level allocates new matrices: this is not limited by S.";
    }

    // ----------------------------------------------------------------------------------------- paint

    @Override
    protected void paintComponent(Graphics g0) {
        Graphics2D g = Widgets.smooth(g0);
        Insets in = getInsets();
        int x0 = in.left, y0 = in.top;
        int w = getWidth() - in.left - in.right;
        int split = x0 + (int) (w * 0.42);
        drawStorage(g, x0, y0, split - x0 - 12);
        g.setColor(GRID);
        g.drawLine(split, y0 + 2, split, getHeight() - in.bottom - 4);
        drawMovement(g, split + 12, y0, x0 + w - split - 12);
        g.dispose();
    }

    private void drawStorage(Graphics2D g, int x, int y, int w) {
        Font plain = getFont(), bold = plain.deriveFont(Font.BOLD), small = plain.deriveFont(plain.getSize2D() * 0.9f);
        FontMetrics fm = g.getFontMetrics(plain), fmS = g.getFontMetrics(small);
        int lh = fm.getHeight() + 4;
        int ty = y + fm.getAscent() + 2;

        g.setFont(bold); g.setColor(Theme.INK);
        g.drawString("Storage", x, ty);
        ty += lh - 2;
        g.setFont(small); g.setColor(Theme.MUTED);
        g.drawString("row-major double[] · 8 B per element", x, ty);
        ty += lh;

        long[] sizes = {(long) m * k * 8, (long) k * n * 8, (long) m * n * 8};
        String[] labels = {"A " + m + "x" + k, "B " + k + "x" + n, "C " + m + "x" + n};
        Color[] cols = {COL_A, COL_B, COL_C};
        g.setFont(plain);
        int labelW = 0, valueW = 0;
        for (int i = 0; i < 3; i++) {
            labelW = Math.max(labelW, fm.stringWidth(labels[i]));
            valueW = Math.max(valueW, fm.stringWidth(bytes(sizes[i])));
        }
        labelW = Math.max(labelW, fm.stringWidth("scratch")) + 8;
        int barMax = Math.max(40, w - labelW - valueW - 10);
        long maxSize = Math.max(sizes[0], Math.max(sizes[1], sizes[2]));
        for (int i = 0; i < 3; i++) {
            g.setColor(Theme.INK);
            g.drawString(labels[i], x, ty);
            int bw = Math.max(2, (int) Math.round(barMax * (sizes[i] / (double) maxSize)));
            g.setColor(cols[i]);
            g.fillRoundRect(x + labelW, ty - fm.getAscent() + 2, bw, fm.getAscent() - 1, 6, 6);
            g.setColor(Theme.INK);
            g.drawString(bytes(sizes[i]), x + labelW + barMax + 8, ty);
            ty += lh;
        }

        // Scratch against the declared budget.
        long scratch = MatrixAlgo.scratchBytesFor(algo, m, k, n, budget);
        g.setColor(COL_SCRATCH);
        g.setFont(bold);
        g.drawString("scratch", x, ty);
        g.setFont(plain);
        int by = ty - fm.getAscent() + 2, bh = fm.getAscent() - 1;
        g.setColor(GRID);
        g.setColor(Theme.FIELD);
        g.fillRoundRect(x + labelW, by, barMax, bh, 6, 6);
        g.setColor(GRID);
        g.drawRoundRect(x + labelW, by, barMax, bh, 6, 6);                              // the track is the declared budget S
        boolean over = scratch > budget;
        double frac = budget <= 0 ? 0 : Math.min(1.0, scratch / (double) budget);
        g.setColor(over ? BAD_RED : COL_SCRATCH);
        g.fillRoundRect(x + labelW, by, Math.max(2, (int) Math.round(barMax * frac)), bh, 6, 6);
        g.setColor(over ? BAD_RED : Theme.INK);
        g.drawString(bytes(scratch), x + labelW + barMax + 8, ty);
        ty += lh - 2;
        g.setFont(small);
        g.setColor(Theme.MUTED);
        g.drawString("bar track = declared budget S = " + bytes(budget), x + labelW, ty);
        ty += lh - 2;
        g.setFont(bold);
        if (algo.startsWith("Strassen")) {
            g.setColor(over ? BAD_RED : OK_GREEN);
            String verdict = over ? "ESTIMATE EXCEEDS S (x" + trim(scratch / (double) Math.max(1, budget)) + "): Strassen here is not budget-limited"
                                  : "within S";
            for (String line : wrap(verdict, g.getFontMetrics(bold), w)) { g.drawString(line, x, ty); ty += lh - 4; }
            g.setFont(small); g.setColor(Theme.MUTED);
            g.drawString("estimate = 2 padded copies + result; temporaries come on top", x, ty);
        } else {
            g.setColor(over ? BAD_RED : OK_GREEN);
            g.drawString(over ? "EXCEEDS S" : "within S" + (scratch == 0 ? " (no scratch)" : ""), x, ty);
        }
    }

    private void drawMovement(Graphics2D g, int x, int y, int w) {
        Font plain = getFont(), bold = plain.deriveFont(Font.BOLD), small = plain.deriveFont(plain.getSize2D() * 0.9f);
        FontMetrics fm = g.getFontMetrics(plain), fmS = g.getFontMetrics(small);
        int lh = fm.getHeight() + 4;
        int ty = y + fm.getAscent() + 2;

        g.setFont(bold); g.setColor(Theme.INK);
        g.drawString("Data movement: element accesses of one product", x, ty);
        ty += lh - 2;
        g.setFont(small); g.setColor(Theme.MUTED);
        for (String line : wrap("counted by the algorithm itself · cache not modelled, so these are accesses, not memory traffic", fmS, w)) {
            g.drawString(line, x, ty);
            ty += fmS.getHeight() + 1;
        }
        ty += fm.getHeight() - fmS.getHeight() + 2;

        g.setFont(plain); g.setColor(Theme.INK);
        for (String line : wrap(describe(), fm, w)) { g.drawString(line, x, ty); ty += fm.getHeight() + 1; }
        ty += 4;

        if (results.isEmpty()) {
            g.setFont(small.deriveFont(Font.ITALIC)); g.setColor(Theme.MUTED);
            g.drawString("Run an algorithm (or Compare All 3) to count its element accesses.", x, ty);
            return;
        }

        long minReads = (long) m * k + (long) k * n;                     // A and B each read once
        long maxReads = minReads;
        for (MatrixAlgo.RunResult r : results.values()) maxReads = Math.max(maxReads, r.movement.reads);
        int labelW = fm.stringWidth("Strassen") + 8;
        int barMax = Math.max(40, w - labelW - 4);
        for (MatrixAlgo.RunResult r : results.values()) {
            MatrixAlgo.Movement mv = r.movement;
            g.setFont(bold); g.setColor(Theme.INK);
            g.drawString(shortName(r.algoName), x, ty);
            int by = ty - fm.getAscent() + 2, bh = fm.getAscent() - 1;
            int bw = Math.max(2, (int) Math.round(barMax * (mv.reads / (double) maxReads)));
            g.setColor(Theme.LINE_STRONG);
            g.fillRoundRect(x + labelW, by, bw, bh, 6, 6);                          // reads
            int cw = (int) Math.round(bw * (mv.reads == 0 ? 0 : mv.copies / (double) mv.reads));
            g.setColor(COL_SCRATCH);
            if (cw > 0) g.fillRoundRect(x + labelW, by, Math.max(cw, 3), bh, 6, 6); // the part that is pure copying
            int tick = x + labelW + (int) Math.round(barMax * (minReads / (double) maxReads));
            g.setColor(Theme.INK);
            g.drawLine(tick, by - 2, tick, by + bh + 2);                           // compulsory minimum
            ty += fmS.getHeight() + 2;
            g.setFont(small); g.setColor(Theme.INK);
            String detail = "reads " + count(mv.reads) + " (" + bytes(mv.reads * 8) + ")  ·  writes " + count(mv.writes)
                    + "  ·  copies " + count(mv.copies) + "  ·  " + String.format(java.util.Locale.ROOT, "%.1f", mv.reads / (double) minReads) + "x min"
                    ;
            List<String> detailLines = wrap(detail, fmS, w - labelW);
            for (int i = 0; i < detailLines.size(); i++) {
                g.drawString(detailLines.get(i), x + labelW, ty);
                ty += i + 1 < detailLines.size() ? fmS.getHeight() + 1 : lh - 1;
            }
        }
        g.setFont(small); g.setColor(Theme.MUTED);
        g.drawString("| = minimum reads (A and B once) = " + count(minReads) + ";  orange part of a bar = pure copies", x, ty);
    }

    // The panel is laid out from its width only, so inside a scroll pane it follows the viewport width.
    @Override public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
    @Override public int getScrollableUnitIncrement(Rectangle r, int orientation, int direction) { return 16; }
    @Override public int getScrollableBlockIncrement(Rectangle r, int orientation, int direction) { return 64; }
    @Override public boolean getScrollableTracksViewportWidth() { return true; }
    @Override public boolean getScrollableTracksViewportHeight() { return false; }
}
