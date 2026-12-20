import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import javax.swing.*;

public class MatrixHeatmapPanel extends JPanel {

    private volatile MatrixAlgo.DenseMatrix matrix;

    private volatile BufferedImage cachedImage;

    private int hlRowStart = -1;
    private int hlRowEnd = -1;

    private int hlColStart = -1;
    private int hlColEnd = -1;

    private Color hlColor = new Color(255, 215, 0, 110);

    private String statusNote = "";

    private int hoverRow = -1;
    private int hoverCol = -1;

    private CellClickListener clickListener;

    public interface CellClickListener {

        void onCellClicked(
                int row,
                int col,
                double value
        );
    }

    public MatrixHeatmapPanel() {

        setBackground(Color.WHITE);

        MouseAdapter mouseHandler = new MouseAdapter() {

            @Override
            public void mouseMoved(MouseEvent e) {

                updateHover(e.getX(), e.getY());
            }

            @Override
            public void mouseExited(MouseEvent e) {

                hoverRow = -1;
                hoverCol = -1;

                repaint();
            }

            @Override
            public void mouseClicked(MouseEvent e) {

                MatrixAlgo.DenseMatrix mat = matrix;

                if (mat != null
                        && hoverRow >= 0
                        && hoverCol >= 0
                        && hoverRow < mat.rows
                        && hoverCol < mat.cols
                        && clickListener != null) {

                    clickListener.onCellClicked(
                            hoverRow,
                            hoverCol,
                            mat.get(hoverRow, hoverCol)
                    );
                }
            }
        };

        addMouseMotionListener(mouseHandler);

        addMouseListener(mouseHandler);
    }

    public void setCellClickListener(
            CellClickListener listener) {

        this.clickListener = listener;
    }

    public void setMatrix(MatrixAlgo.DenseMatrix mat) {

        this.matrix = mat;

        rebuildHeatmapImage();

        clearHighlight();

        hoverRow = -1;
        hoverCol = -1;

        repaint();
    }

    public void setHighlightRegion(
            int r0,
            int r1,
            int c0,
            int c1,
            Color color) {

        setHighlightRegion(
                r0,
                r1,
                c0,
                c1,
                color,
                null
        );
    }

    public void setHighlightRegion(
            int r0,
            int r1,
            int c0,
            int c1,
            Color color,
            String note) {

        MatrixAlgo.DenseMatrix mat = matrix;

        if (mat == null) {

            clearHighlight();

            return;
        }

        hlRowStart = Math.max(0, Math.min(mat.rows, r0));

        hlRowEnd = Math.max(
                hlRowStart,
                Math.min(mat.rows, r1)
        );

        hlColStart = Math.max(0, Math.min(mat.cols, c0));

        hlColEnd = Math.max(
                hlColStart,
                Math.min(mat.cols, c1)
        );

        if (color != null) {

            hlColor = color;
        }

        if (note != null) {

            statusNote = note;
        }

        repaint();
    }

    public void clearHighlight() {

        hlRowStart = -1;
        hlRowEnd = -1;

        hlColStart = -1;
        hlColEnd = -1;

        statusNote = "";

        repaint();
    }

    private void rebuildHeatmapImage() {

        MatrixAlgo.DenseMatrix mat = matrix;

        if (mat == null) {

            cachedImage = null;

            return;
        }

        int rows = mat.rows;
        int cols = mat.cols;

        BufferedImage img = new BufferedImage(
                cols,
                rows,
                BufferedImage.TYPE_INT_RGB
        );

        double maxAbs = 0.0;

        for (double v : mat.data) {

            if (Double.isFinite(v)) {

                double abs = Math.abs(v);

                if (abs > maxAbs) {

                    maxAbs = abs;
                }
            }
        }

        if (maxAbs == 0.0) {

            maxAbs = 1e-9;
        }

        for (int r = 0; r < rows; r++) {

            int rowOffset = r * cols;

            for (int c = 0; c < cols; c++) {

                double v = mat.data[rowOffset + c];

                int rgb = Double.isFinite(v)
                        ? mapValueToRGB(v / maxAbs)
                        : 0x808080;

                img.setRGB(c, r, rgb);
            }
        }

        cachedImage = img;
    }

    private int mapValueToRGB(double norm) {

        norm = Math.max(-1.0, Math.min(1.0, norm));

        int r;
        int g;
        int b;

        if (norm >= 0) {

            r = 255;

            g = (int) (255 * (1.0 - norm * 0.85));

            b = (int) (255 * (1.0 - norm * 0.85));

        } else {

            double p = -norm;

            r = (int) (255 * (1.0 - p * 0.85));

            g = (int) (255 * (1.0 - p * 0.85));

            b = 255;
        }

        return (r << 16) | (g << 8) | b;
    }

    private Rectangle getPlotBounds(
            MatrixAlgo.DenseMatrix mat) {

        int pad = 12;

        int footerH = 26;

        int availW = Math.max(
                10,
                getWidth() - 2 * pad
        );

        int availH = Math.max(
                10,
                getHeight() - pad - footerH
        );

        if (mat == null) {

            return new Rectangle(
                    pad,
                    pad,
                    availW,
                    availH
            );
        }

        double scale = Math.min(
                (double) availW / mat.cols,
                (double) availH / mat.rows
        );

        int drawW = Math.max(
                1,
                (int) (mat.cols * scale)
        );

        int drawH = Math.max(
                1,
                (int) (mat.rows * scale)
        );

        int x0 = pad + (availW - drawW) / 2;

        int y0 = pad + (availH - drawH) / 2;

        return new Rectangle(
                x0,
                y0,
                drawW,
                drawH
        );
    }

    private void updateHover(int mx, int my) {

        MatrixAlgo.DenseMatrix mat = matrix;

        if (mat == null) {
            return;
        }

        Rectangle box = getPlotBounds(mat);

        if (!box.contains(mx, my)) {

            hoverRow = -1;
            hoverCol = -1;

        } else {

            hoverCol = (int) (
                    ((double) (mx - box.x) / box.width)
                            * mat.cols
            );

            hoverRow = (int) (
                    ((double) (my - box.y) / box.height)
                            * mat.rows
            );

            hoverCol = Math.min(
                    mat.cols - 1,
                    Math.max(0, hoverCol)
            );

            hoverRow = Math.min(
                    mat.rows - 1,
                    Math.max(0, hoverRow)
            );
        }

        repaint();
    }

    @Override
    protected void paintComponent(Graphics g) {

        super.paintComponent(g);

        MatrixAlgo.DenseMatrix mat = matrix;

        BufferedImage img = cachedImage;

        if (mat == null || img == null) {
            return;
        }

        Graphics2D g2 = (Graphics2D) g;

        g2.setRenderingHint(
                RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR
        );

        Rectangle box = getPlotBounds(mat);

        g2.drawImage(
                img,
                box.x,
                box.y,
                box.width,
                box.height,
                null
        );

        g2.setColor(Color.GRAY);

        g2.drawRect(
                box.x,
                box.y,
                box.width,
                box.height
        );

        double cellW = (double) box.width / mat.cols;

        double cellH = (double) box.height / mat.rows;

        if (hlRowStart >= 0
                && hlColStart >= 0
                && hlRowEnd > hlRowStart
                && hlColEnd > hlColStart) {

            int hx = box.x
                    + (int) Math.round(hlColStart * cellW);

            int hy = box.y
                    + (int) Math.round(hlRowStart * cellH);

            int hw = Math.max(
                    2,
                    (int) Math.round(
                            (hlColEnd - hlColStart) * cellW
                    )
            );

            int hh = Math.max(
                    2,
                    (int) Math.round(
                            (hlRowEnd - hlRowStart) * cellH
                    )
            );

            g2.setColor(hlColor);

            g2.fillRect(hx, hy, hw, hh);

            g2.setColor(Color.DARK_GRAY);

            g2.drawRect(hx, hy, hw, hh);
        }

        int footerY = Math.max(
                14,
                getHeight() - 6
        );

        if (hoverRow >= 0
                && hoverCol >= 0
                && hoverRow < mat.rows
                && hoverCol < mat.cols) {

            int cx = box.x
                    + (int) Math.round(hoverCol * cellW);

            int cy = box.y
                    + (int) Math.round(hoverRow * cellH);

            int cw = Math.max(2, (int) Math.ceil(cellW));

            int ch = Math.max(2, (int) Math.ceil(cellH));

            g2.setColor(Color.BLACK);

            g2.drawRect(cx, cy, cw, ch);

            g2.setFont(
                    new Font("Monospaced", Font.BOLD, 11)
            );

            String info = String.format(
                    "[%d, %d] = %.4f (%dx%d)",
                    hoverRow,
                    hoverCol,
                    mat.get(hoverRow, hoverCol),
                    mat.rows,
                    mat.cols
            );

            g2.drawString(info, 12, footerY);

        } else {

            g2.setColor(Color.DARK_GRAY);

            g2.setFont(
                    new Font("SansSerif", Font.PLAIN, 11)
            );

            String base = String.format(
                    "Blue: < 0 | White: 0 | Red: > 0 | %dx%d",
                    mat.rows,
                    mat.cols
            );

            String text =
                    statusNote == null || statusNote.isEmpty()
                            ? base
                            : base + " | " + statusNote;

            g2.drawString(text, 12, footerY);
        }
    }
}