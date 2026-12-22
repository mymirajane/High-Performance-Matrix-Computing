import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import javax.swing.JPanel;

/**
 * Schematic of where A, B, C and the scratch buffer live in memory and how the selected plan moves data
 * between them. Left: the byte budget (bars are drawn to one common scale). Right: the access pattern of the
 * algorithm: how A, B and C are stored (row-major flat arrays) and how data is fetched (stride-n walk down a
 * column of B, gather of B's columns into a contiguous scratch panel, temporaries pushed onto the arena by
 * Strassen). While "Animate steps" runs, the highlighted rows/columns follow the step that is being computed.
 */
public class DataMovementPanel extends JPanel {
    private static final long serialVersionUID = 1L;

    private static final Color CA = new Color(240, 170, 0);
    private static final Color CB = new Color(13, 110, 253);
    private static final Color CC = new Color(25, 135, 84);
    private static final Color CW = new Color(244, 114, 48);
    private static final Color INK = new Color(25, 25, 25);
    private static final Color INK2 = new Color(100, 100, 100);
    private static final Color GRID = new Color(205, 205, 205);
    private static final Font F_BOLD = new Font("SansSerif", Font.BOLD, 11);
    private static final Font F_TXT = new Font("SansSerif", Font.PLAIN, 11);
    private static final Font F_SMALL = new Font("SansSerif", Font.PLAIN, 10);

    private transient MatrixAlgo.Plan plan;
    private String algoName = "";
    private int sr0 = -1, sr1 = -1, sc0 = -1, sc1 = -1;

    public DataMovementPanel() {
        setBackground(Color.WHITE);
        setPreferredSize(UiScale.dim(600, 205));
        setMinimumSize(UiScale.dim(300, 150));
    }

    public void setPlan(MatrixAlgo.Plan p, String algorithm) {
        this.plan = p;
        this.algoName = algorithm == null ? "" : algorithm;
        clearStep();
    }

    public void setStep(int r0, int r1, int c0, int c1) {
        sr0 = r0; sr1 = r1; sc0 = c0; sc1 = c1;
        repaint();
    }

    public void clearStep() {
        sr0 = sr1 = sc0 = sc1 = -1;
        repaint();
    }

    // ------------------------------------------------------------------------------ painting

    @Override
    protected void paintComponent(Graphics g0) {
        super.paintComponent(g0);
        Graphics2D g = (Graphics2D) g0.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        // Everything below is laid out in logical pixels; the transform makes it follow the system font size.
        float scale = UiScale.factor();
        g.scale(scale, scale);
        int w = Math.round(getWidth() / scale), h = Math.round(getHeight() / scale);
        MatrixAlgo.Plan p = plan;
        if (p == null) {
            g.setFont(F_TXT);
            g.setColor(INK2);
            g.drawString("Choose compatible shapes to see how the data is stored and fetched.", 12, 24);
            g.dispose();
            return;
        }
        int mapW = Math.min(290, Math.max(210, w * 34 / 100));
        paintMemoryMap(g, p, 10, 6, mapW - 14, h - 12);
        g.setColor(GRID);
        g.drawLine(mapW, 8, mapW, h - 8);
        paintFlow(g, p, mapW + 12, 6, w - mapW - 20, h - 12);
        g.dispose();
    }

    private void text(Graphics2D g, Font f, Color c, String s, int x, int y) {
        g.setFont(f);
        g.setColor(c);
        g.drawString(s, x, y);
    }

    // ------------------------------------------------------------------- memory map (left)

    private void paintMemoryMap(Graphics2D g, MatrixAlgo.Plan p, int x, int y, int w, int h) {
        text(g, F_BOLD, INK, "Where the bytes live", x, y + 11);
        text(g, F_SMALL, INK2, "bar length \u221d bytes, one common scale", x, y + 24);
        long a = 8L * p.m * p.k, b = 8L * p.k * p.n, c = 8L * p.m * p.n;
        long s = p.budgetBytes, need = p.scratchBytes;
        long max = Math.max(Math.max(a, b), Math.max(Math.max(c, s), 1));
        int labelW = 52, valueW = 74;
        int barW = Math.max(30, w - labelW - valueW);
        int bx = x + labelW;
        int rowY = y + 34, step = 24;
        bar(g, "A", bx, rowY, barW, a, max, CA, x, LiveChartPanel.formatBytes(a));
        bar(g, "B", bx, rowY + step, barW, b, max, CB, x, LiveChartPanel.formatBytes(b));
        bar(g, "C", bx, rowY + 2 * step, barW, c, max, CC, x, LiveChartPanel.formatBytes(c));
        // scratch: outline = budget S, fill = what the plan really needs
        int yS = rowY + 3 * step + 8;
        text(g, F_BOLD, CW.darker(), "scratch", x, yS + 11);
        int sw = (int) Math.max(3, Math.round((double) s / max * barW));
        int nw = need == 0 ? 0 : (int) Math.max(2, Math.round((double) need / max * barW));
        g.setColor(new Color(244, 114, 48, 40));
        g.fillRect(bx, yS, sw, 14);
        g.setColor(CW);
        g.fillRect(bx, yS, nw, 14);
        g.setStroke(new BasicStroke(1.2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[]{4f, 3f}, 0f));
        g.setColor(INK2);
        g.drawRect(bx, yS, sw, 14);
        g.setStroke(new BasicStroke(1f));
        text(g, F_SMALL, INK, LiveChartPanel.formatBytes(need), bx + sw + 5, yS + 11);
        text(g, F_SMALL, INK2, "dashed = budget S = " + LiveChartPanel.formatBytes(s), bx, yS + 28);
        text(g, F_SMALL, INK2, "A, B, C are storage: not counted in S.", x, yS + 41);
    }

    private void bar(Graphics2D g, String name, int bx, int y, int barW, long bytes, long max, Color c, int labelX, String value) {
        text(g, F_BOLD, c.darker(), name, labelX, y + 11);
        int len = (int) Math.max(2, Math.round((double) bytes / max * barW));
        g.setColor(c);
        g.fillRect(bx, y, len, 14);
        text(g, F_SMALL, INK, value, bx + len + 5, y + 11);
    }

    // ------------------------------------------------------------------ data flow (right)

    private int[] effectiveStep(MatrixAlgo.Plan p) {
        if (sr0 >= 0 && sc0 >= 0) return new int[]{sr0, sr1, sc0, sc1};
        // illustrative default: first row of A against the first panel / column of B
        int cols = p.kind == MatrixAlgo.Kind.PACKING_FULL ? Math.max(1, p.panelCols) : 1;
        return new int[]{0, p.kind == MatrixAlgo.Kind.PACKING_FULL || p.kind == MatrixAlgo.Kind.PACKING_CHUNK ? 1 : 1, 0, Math.min(p.n, cols)};
    }

    private void paintFlow(Graphics2D g, MatrixAlgo.Plan p, int x, int y, int w, int h) {
        int[] st = effectiveStep(p);
        boolean live = sr0 >= 0;
        String title;
        switch (p.kind) {
            case PACKING_FULL: title = "Column Packing: gather B's columns into a contiguous scratch panel"; break;
            case PACKING_CHUNK: title = "Column Packing, tight budget: one k-chunk of one column of B"; break;
            case STRASSEN: title = p.levels > 0 ? "Strassen: temporaries live on the scratch arena (a stack)" : "Strassen at depth 0: plain i-k-j kernel, no scratch"; break;
            default: title = "Standard: C[i][j] = row i of A \u00b7 column j of B (stride n)"; break;
        }
        g.setFont(F_BOLD);
        int titleW = g.getFontMetrics().stringWidth(title);
        text(g, F_BOLD, INK, title, x, y + 11);
        g.setFont(F_SMALL);
        String[] tags = live ? new String[]{"\u25b6 live step", "\u25b6 live"}
                : new String[]{"(example step \u2013 use 'Animate steps' to follow)", "(example step)", ""};
        for (String tag : tags) {
            if (titleW + 12 + g.getFontMetrics().stringWidth(tag) <= w) {
                text(g, F_SMALL, live ? CC.darker() : INK2, tag, x + titleW + 12, y + 11);
                break;
            }
        }

        int ty = y + 22;
        int mh = 58;
        int gap = 30;
        int m = p.m, k = p.k, n = p.n;
        Rectangle ra = fit(x, ty, m, k, 62, mh);
        Rectangle rb = fit(ra.x + ra.width + gap, ty, k, n, 62, mh);
        int cx = rb.x + rb.width + gap;
        Rectangle rw = null;
        if (p.kind == MatrixAlgo.Kind.PACKING_FULL || p.kind == MatrixAlgo.Kind.PACKING_CHUNK) {
            rw = new Rectangle(cx, ty, 46, mh);
            cx = rw.x + rw.width + gap;
        }
        Rectangle rc = fit(cx, ty, m, n, 62, mh);

        // A: rows of the step; B: columns of the step; C: the block of the step
        draw(g, ra, CA, m, k, st[0], st[1], 0, k, p.kind == MatrixAlgo.Kind.STRASSEN && p.levels > 0);
        draw(g, rb, CB, k, n, 0, k, st[2], st[3], p.kind == MatrixAlgo.Kind.STRASSEN && p.levels > 0);
        draw(g, rc, CC, m, n, st[0], st[1], st[2], st[3], p.kind == MatrixAlgo.Kind.STRASSEN && p.levels > 0);
        label(g, "A " + m + "\u00d7" + k, ra, CA);
        label(g, "B " + k + "\u00d7" + n, rb, CB);
        label(g, "C " + m + "\u00d7" + n, rc, CC);
        text(g, F_BOLD, INK, "\u00d7", ra.x + ra.width + gap / 2 - 3, ty + mh / 2 + 4);
        text(g, F_BOLD, INK, "=", (rw != null ? rw.x + rw.width : rb.x + rb.width) + gap / 2 - 4, ty + mh / 2 + 4);

        int fy = ty + mh + 34;
        switch (p.kind) {
            case PACKING_FULL:
            case PACKING_CHUNK:
                paintPacking(g, p, st, rb, rw, x, fy, w);
                break;
            case STRASSEN:
                paintStrassen(g, p, x, fy, w);
                break;
            default:
                paintStandard(g, p, st, x, fy, w);
                break;
        }
    }

    /** A rows x cols matrix scaled into a box no larger than maxW x maxH, keeping the aspect ratio. */
    private Rectangle fit(int x, int y, int rows, int cols, int maxW, int maxH) {
        double s = Math.min((double) maxW / cols, (double) maxH / rows);
        int w = Math.max(14, (int) Math.round(cols * s));
        int h = Math.max(14, (int) Math.round(rows * s));
        return new Rectangle(x, y + (maxH - h) / 2, w, h);
    }

    private void draw(Graphics2D g, Rectangle r, Color c, int rows, int cols, int r0, int r1, int c0, int c1, boolean quadrants) {
        g.setColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), 30));
        g.fillRect(r.x, r.y, r.width, r.height);
        if (r1 > r0 && c1 > c0) {
            double cw = (double) r.width / cols, ch = (double) r.height / rows;
            int hx = r.x + (int) Math.round(c0 * cw), hy = r.y + (int) Math.round(r0 * ch);
            int hw = Math.max(3, (int) Math.round((c1 - c0) * cw)), hh = Math.max(3, (int) Math.round((r1 - r0) * ch));
            g.setColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), 170));
            g.fillRect(hx, hy, Math.min(hw, r.x + r.width - hx), Math.min(hh, r.y + r.height - hy));
        }
        g.setColor(c.darker());
        g.setStroke(new BasicStroke(1.3f));
        g.drawRect(r.x, r.y, r.width, r.height);
        if (quadrants) {
            g.setStroke(new BasicStroke(1f));
            g.drawLine(r.x + r.width / 2, r.y, r.x + r.width / 2, r.y + r.height);
            g.drawLine(r.x, r.y + r.height / 2, r.x + r.width, r.y + r.height / 2);
        }
        g.setStroke(new BasicStroke(1f));
    }

    private void label(Graphics2D g, String s, Rectangle r, Color c) {
        g.setFont(F_SMALL);
        FontMetrics fm = g.getFontMetrics();
        g.setColor(c.darker());
        g.drawString(s, r.x + (r.width - fm.stringWidth(s)) / 2, r.y + r.height + 13);
    }

    private void arrow(Graphics2D g, int x1, int y1, int x2, int y2, Color c) {
        g.setColor(c);
        g.setStroke(new BasicStroke(1.4f));
        g.drawLine(x1, y1, x2 - 4, y2);
        g.setStroke(new BasicStroke(1f));
        g.fill(new Polygon(new int[]{x2, x2 - 7, x2 - 7}, new int[]{y2, y2 - 3, y2 + 3}, 3));
    }

    /**
     * Flat row-major array of {@code segs} rows of the matrix. Each segment is one matrix row; the touched
     * elements (columns [c0, c1) of {@code cols}) are marked in every segment.
     */
    private void flatRows(Graphics2D g, int x, int y, int w, int segs, int cols, int c0, int c1, Color c) {
        int h = 12;
        double sw = (double) w / segs;
        g.setColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), 30));
        g.fillRect(x, y, w, h);
        for (int i = 0; i < segs; i++) {
            int sx = x + (int) Math.round(i * sw);
            int ex = x + (int) Math.round((i + 1) * sw);
            int mx = sx + (int) Math.round((double) c0 / cols * (ex - sx));
            int mw = Math.max(2, (int) Math.round((double) (c1 - c0) / cols * (ex - sx)));
            g.setColor(c);
            g.fillRect(mx, y, Math.min(mw, ex - mx), h);
            g.setColor(new Color(0, 0, 0, 70));
            g.drawLine(sx, y, sx, y + h);
        }
        g.setColor(c.darker());
        g.drawRect(x, y, w, h);
    }

    private void flatBlock(Graphics2D g, int x, int y, int w, double filled, Color c) {
        int h = 12;
        g.setColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), 30));
        g.fillRect(x, y, w, h);
        g.setColor(c);
        g.fillRect(x, y, (int) Math.max(2, Math.round(w * filled)), h);
        g.setColor(c.darker());
        g.drawRect(x, y, w, h);
    }

    private void paintStandard(Graphics2D g, MatrixAlgo.Plan p, int[] st, int x, int y, int w) {
        int barW = Math.min(w - 8, 330);
        int segs = Math.min(p.k, 24);
        text(g, F_SMALL, INK2, "B in memory, row-major: element (t, j) is at index t\u00b7n + j", x, y - 4);
        flatRows(g, x, y, barW, segs, p.n, st[2], Math.min(p.n, st[2] + 1), CB);
        text(g, F_SMALL, INK, "one touched element per row, 8n = " + LiveChartPanel.formatBytes(8L * p.n)
                + " apart \u2192 every step hits a different cache line", x, y + 26);
        text(g, F_SMALL, INK2, "A's row i is contiguous (8 doubles per 64 B line); no scratch is used: 0 B.", x, y + 40);
    }

    private void paintPacking(Graphics2D g, MatrixAlgo.Plan p, int[] st, Rectangle rb, Rectangle rw, int x, int y, int w) {
        boolean full = p.kind == MatrixAlgo.Kind.PACKING_FULL;
        int barW = Math.min(w - 8, 330);
        int segs = Math.min(p.k, 24);
        int cols = full ? Math.max(1, st[3] - st[2]) : 1;
        text(g, F_SMALL, INK2, "B in memory, row-major (the " + (full ? "panel's columns are" : "column is") + " scattered, stride n)", x, y - 4);
        flatRows(g, x, y, barW, segs, p.n, st[2], Math.min(p.n, st[2] + cols), CB);
        arrow(g, x + barW / 2, y + 14, x + barW / 2, y + 26, CW);
        long wBytes = full ? 8L * p.panelCols * p.k : 8L * p.kChunk;
        text(g, F_SMALL, CW.darker(), "gather (copy once)", x + barW / 2 + 8, y + 24);
        int wy = y + 30;
        flatBlock(g, x, wy, barW, Math.min(1.0, (double) wBytes / Math.max(1, p.budgetBytes)), CW);
        text(g, F_SMALL, INK, "scratch W, contiguous: " + (full ? p.panelCols + " cols \u00d7 k = " : "k-chunk of " + p.kChunk + " elements = ")
                + LiveChartPanel.formatBytes(wBytes) + " \u2264 S", x, wy + 26);
        text(g, F_SMALL, INK2, full
                ? "then every row i of A is dotted with each column of W at stride 1 \u2192 C[i, j0..j0+" + p.panelCols + ")"
                : "accumulate A[i, chunk] \u00b7 W into C[i][j]; repeat for each chunk and column", x, wy + 40);
        if (rw != null) {
            draw(g, rw, CW, 1, 1, 0, 1, 0, 1, false);
            int fill = Math.min(rw.height, Math.max(3, (int) Math.round(rw.height * Math.min(1.0, (double) wBytes / Math.max(1, p.budgetBytes)))));
            g.setColor(CW);
            g.fillRect(rw.x, rw.y + rw.height - fill, rw.width, fill);
            g.setColor(CW.darker());
            g.drawRect(rw.x, rw.y, rw.width, rw.height);
            label(g, "W (scratch)", rw, CW);
            arrow(g, rb.x + rb.width + 3, rb.y + rb.height / 2, rw.x - 2, rw.y + rw.height / 2, CW);
        }
    }

    private void paintStrassen(Graphics2D g, MatrixAlgo.Plan p, int x, int y, int w) {
        if (p.levels == 0) {
            int maxL = MatrixAlgo.maxLevels(p.m, p.k, p.n, p.cutoff);
            String why;
            if (maxL == 0) {
                why = "shape cannot be halved: sides must stay even and \u2265 2\u00b7cutoff (" + p.cutoff + ")";
            } else {
                long need = 8L * MatrixAlgo.scratchElems(p.m, p.k, p.n, 1);
                why = "one level would need " + LiveChartPanel.formatBytes(need) + " > S = " + LiveChartPanel.formatBytes(p.budgetBytes);
            }
            text(g, F_SMALL, INK, "no recursion: " + why, x, y);
            text(g, F_SMALL, INK2, "rows of A are streamed against rows of B (i-k-j): contiguous access, 0 B of scratch.", x, y + 14);
            return;
        }
        text(g, F_SMALL, INK2, "per level: ta (A-sum), tb (B-sum), p (product) pushed on the arena; popped after the 7 products", x, y - 4);
        int levels = Math.min(p.levels, 4);
        long elems1 = Math.max(1, MatrixAlgo.scratchElems(p.m, p.k, p.n, 1));
        int bw = Math.min(w - 8, 330);
        int by = y + 2;
        int used = 0;
        for (int l = 1; l <= levels; l++) {
            long lvl = MatrixAlgo.scratchElems(p.m, p.k, p.n, l) - MatrixAlgo.scratchElems(p.m, p.k, p.n, l - 1);
            int lw = (int) Math.max(6, Math.round((double) lvl * 8 / Math.max(1, p.scratchBytes) * bw));
            if (used + lw > bw) lw = Math.max(2, bw - used);
            Color shade = new Color(CW.getRed(), CW.getGreen(), CW.getBlue(), 255 - 45 * (l - 1));
            g.setColor(shade);
            g.fillRect(x + used, by, lw, 14);
            g.setColor(Color.WHITE);
            g.drawLine(x + used, by, x + used, by + 14);
            used += lw;
        }
        g.setColor(CW.darker());
        g.drawRect(x, by, bw, 14);
        text(g, F_SMALL, INK, "arena, depth " + p.levels + ": " + LiveChartPanel.formatBytes(p.scratchBytes) + " of S = "
                + LiveChartPanel.formatBytes(p.budgetBytes) + " (level 1 is the widest)", x, by + 28);
        text(g, F_SMALL, INK2, "the 7 products are added straight into C's quadrants: no padding, no extra copy of C.", x, by + 42);
    }
}
