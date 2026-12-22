import java.awt.Dimension;
import java.awt.Font;
import javax.swing.UIManager;

/**
 * Scale factor for everything in the GUI that is drawn or sized by hand.
 *
 * Swing's own components follow the look-and-feel font, which is large when the system font size or
 * display scaling is large. Panels that paint with fixed pixel sizes (charts, heatmaps, the
 * data-movement diagram, fixed-size cells) would then look tiny next to them, so they are scaled by
 * the same ratio: look-and-feel label font size / 12 px, never below 1. Override it with
 * {@code -Dlab.uiScale=1.5} if the detected value does not suit a display.
 */
final class UiScale {
    private UiScale() {}

    static float factor() {
        String forced = System.getProperty("lab.uiScale");
        if (forced != null) {
            try {
                return clamp(Float.parseFloat(forced));
            } catch (NumberFormatException ignored) {
                // fall through to the detected value
            }
        }
        Font base = UIManager.getFont("Label.font");
        return clamp((base == null ? 12f : base.getSize2D()) / 12f);
    }

    private static float clamp(float f) {
        return Math.max(1f, Math.min(3f, f));
    }

    static int px(int v) {
        return Math.round(v * factor());
    }

    static Dimension dim(int w, int h) {
        return new Dimension(px(w), px(h));
    }

    static Font font(String name, int style, float size) {
        return new Font(name, style, Math.round(size * factor()));
    }
}
