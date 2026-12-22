import java.awt.Dimension;
import java.awt.Font;
import java.awt.Toolkit;
import java.util.Collections;
import javax.swing.UIDefaults;
import javax.swing.UIManager;
import javax.swing.plaf.FontUIResource;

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

    /**
     * Keeps the look-and-feel fonts at a size that fits this dense lab on the screen. Desktops with a large
     * system font (for example 20-30 px on a 1080p display) would make the lab wider than the screen, so all
     * look-and-feel fonts are shrunk to roughly screen height / 77 px (14 px on 1080p, 28 px on 4K). Fonts
     * that are already smaller are left alone. {@code -Dlab.uiFont=18} forces a size. Call it once, after
     * the look-and-feel is installed and before any component is created.
     */
    static void normalizeFonts() {
        Font base = UIManager.getFont("Label.font");
        if (base == null) return;
        float target;
        String forced = System.getProperty("lab.uiFont");
        try {
            target = forced != null ? Float.parseFloat(forced) : Toolkit.getDefaultToolkit().getScreenSize().height / 77f;
        } catch (NumberFormatException e) {
            target = 14f;
        }
        target = Math.max(11f, Math.min(48f, target));
        float size = base.getSize2D();
        if (forced == null && size <= target) return;          // never enlarge an automatic choice
        float k = target / size;
        UIDefaults defaults = UIManager.getDefaults();
        for (Object key : Collections.list(defaults.keys())) {
            Object v = defaults.get(key);
            if (v instanceof Font) {
                Font f = (Font) v;
                defaults.put(key, new FontUIResource(f.deriveFont(Math.max(9f, f.getSize2D() * k))));
            }
        }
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
