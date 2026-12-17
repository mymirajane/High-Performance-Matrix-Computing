import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import javax.swing.*;

public class MatrixHeatmapPanel extends JPanel {
    private MatrixAlgo.DenseMatrix matrix;
    private BufferedImage cachedImage;

    // Vùng đang được tính toán (Active Region Highlight)
    private int hlRowStart = -1, hlRowEnd = -1;
    private int hlColStart = -1, hlColEnd = -1;
    private Color hlColor = new Color(255, 215, 0, 110); // Vàng bán trong suốt

    // Tọa độ ô đang trỏ chuột
    private int hoverRow = -1, hoverCol = -1;
    private CellClickListener clickListener;

    public interface CellClickListener {
        void onCellClicked(int row, int col, double value);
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
                if (matrix != null && hoverRow >= 0 && hoverCol >= 0 && clickListener != null) {
                    clickListener.onCellClicked(hoverRow, hoverCol, matrix.get(hoverRow, hoverCol));
                }
            }
        };
        addMouseMotionListener(mouseHandler);
        addMouseListener(mouseHandler);
    }

    public void setCellClickListener(CellClickListener listener) {
        this.clickListener = listener;
    }

    public void setMatrix(MatrixAlgo.DenseMatrix mat) {
        this.matrix = mat;
        rebuildHeatmapImage();
        repaint();
    }

    public void setHighlightRegion(int r0, int r1, int c0, int c1, Color color) {
        this.hlRowStart = r0;
        this.hlRowEnd = r1;
        this.hlColStart = c0;
        this.hlColEnd = c1;
        if (color != null) this.hlColor = color;
        repaint();
    }

    public void clearHighlight() {
        this.hlRowStart = -1;
        repaint();
    }

    // Vẽ trước ra BufferedImage kích thước (cols x rows) để render siêu nhanh
    private void rebuildHeatmapImage() {
        if (matrix == null) {
            cachedImage = null;
            return;
        }
        int rows = matrix.rows, cols = matrix.cols;
        cachedImage = new BufferedImage(cols, rows, BufferedImage.TYPE_INT_RGB);

        double maxAbs = 1e-9;
        for (double v : matrix.data) {
            double abs = Math.abs(v);
            if (abs > maxAbs) maxAbs = abs;
        }

        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                double norm = matrix.get(r, c) / maxAbs; // [-1.0, 1.0]
                cachedImage.setRGB(c, r, mapValueToRGB(norm));
            }
        }
    }

    // Ánh xạ giá trị chuẩn hóa [-1..1] -> Xanh dương (âm) - Trắng (0) - Đỏ (dương)
    private int mapValueToRGB(double norm) {
        norm = Math.max(-1.0, Math.min(1.0, norm));
        int r, g, b;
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

    private Rectangle getPlotBounds() {
        int pad = 12;
        int availW = Math.max(10, getWidth() - 2 * pad);
        int availH = Math.max(10, getHeight() - 34);
        if (matrix == null) return new Rectangle(pad, pad, availW, availH);

        // Giữ tỷ lệ khung hình gần vuông/theo tỷ lệ rows:cols
        double scale = Math.min((double) availW / matrix.cols, (double) availH / matrix.rows);
        int drawW = Math.max(1, (int) (matrix.cols * scale));
        int drawH = Math.max(1, (int) (matrix.rows * scale));
        int x0 = pad + (availW - drawW) / 2;
        int y0 = pad + (availH - drawH) / 2;
        return new Rectangle(x0, y0, drawW, drawH);
    }

    private void updateHover(int mx, int my) {
        if (matrix == null) return;
        Rectangle box = getPlotBounds();
        if (!box.contains(mx, my)) {
            hoverRow = -1;
            hoverCol = -1;
        } else {
            hoverCol = (int) (((double) (mx - box.x) / box.width) * matrix.cols);
            hoverRow = (int) (((double) (my - box.y) / box.height) * matrix.rows);
            hoverCol = Math.min(matrix.cols - 1, Math.max(0, hoverCol));
            hoverRow = Math.min(matrix.rows - 1, Math.max(0, hoverRow));
        }
        repaint();
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        if (matrix == null || cachedImage == null) return;

        Graphics2D g2 = (Graphics2D) g;
        // Tắt nội suy mờ để từng ô ma trận sắc nét như pixel art
        g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);

        Rectangle box = getPlotBounds();
        g2.drawImage(cachedImage, box.x, box.y, box.width, box.height, null);
        g2.setColor(Color.GRAY);
        g2.drawRect(box.x, box.y, box.width, box.height);

        double cellW = (double) box.width / matrix.cols;
        double cellH = (double) box.height / matrix.rows;

        // 1. Vẽ vùng đang tính toán (Active Region Highlight)
        if (hlRowStart >= 0 && hlColStart >= 0) {
            int hx = box.x + (int) Math.round(hlColStart * cellW);
            int hy = box.y + (int) Math.round(hlRowStart * cellH);
            int hw = Math.max(2, (int) Math.round((hlColEnd - hlColStart) * cellW));
            int hh = Math.max(2, (int) Math.round((hlRowEnd - hlRowStart) * cellH));

            g2.setColor(hlColor);
            g2.fillRect(hx, hy, hw, hh);
            g2.setColor(Color.DARK_GRAY);
            g2.drawRect(hx, hy, hw, hh);
        }

        // 2. Vẽ khung trỏ chuột và tooltip giá trị tại thanh đáy
        if (hoverRow >= 0 && hoverCol >= 0) {
            int cx = box.x + (int) Math.round(hoverCol * cellW);
            int cy = box.y + (int) Math.round(hoverRow * cellH);
            int cw = Math.max(2, (int) Math.ceil(cellW));
            int ch = Math.max(2, (int) Math.ceil(cellH));

            g2.setColor(Color.BLACK);
            g2.drawRect(cx, cy, cw, ch);

            g2.setFont(new Font("Monospaced", Font.BOLD, 11));
            String info = String.format("[%d, %d] = %.4f", hoverRow, hoverCol, matrix.get(hoverRow, hoverCol));
            g2.drawString(info, box.x, getHeight() - 6);
        } else {
            g2.setColor(Color.DARK_GRAY);
            g2.setFont(new Font("SansSerif", Font.PLAIN, 11));
            g2.drawString("Blue: < 0 | White: 0 | Red: > 0 (Hover cell to inspect)", box.x, getHeight() - 6);
        }
    }
}