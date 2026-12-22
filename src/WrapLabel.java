import java.awt.Dimension;
import java.awt.Insets;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import javax.swing.JLabel;
import javax.swing.plaf.basic.BasicHTML;
import javax.swing.text.View;

/**
 * A label for HTML text whose preferred height follows its current width.
 *
 * A plain HTML JLabel reserves height for the unwrapped text, so when the text wraps into more lines
 * (narrow window, large system font) the extra lines are clipped. This one re-measures the wrapped
 * text at its actual width and asks its container to lay out again when the width changes.
 */
final class WrapLabel extends JLabel {
    private static final long serialVersionUID = 1L;
    private int lastWidth = -1;

    WrapLabel(String text) {
        super(text);
        addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                if (getWidth() != lastWidth) {
                    lastWidth = getWidth();
                    revalidate();
                }
            }
        });
    }

    @Override
    public Dimension getPreferredSize() {
        Dimension d = super.getPreferredSize();
        Object html = getClientProperty(BasicHTML.propertyKey);
        int w = getWidth();
        if (w <= 0 || !(html instanceof View)) return d;
        View view = (View) html;
        Insets in = getInsets();
        view.setSize(Math.max(1, w - in.left - in.right), 0);
        int h = (int) Math.ceil(view.getPreferredSpan(View.Y_AXIS)) + in.top + in.bottom;
        return new Dimension(d.width, Math.max(d.height, h));
    }
}
