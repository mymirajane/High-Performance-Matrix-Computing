import java.awt.*;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import javax.swing.*;
import javax.swing.plaf.FontUIResource;

/**
 * Colours, fonts and the look-and-feel set-up of the lab.
 *
 * Everything is sized from one base font, so the window follows a large system font: {@link #px} scales a length
 * written for a 13 px font. The base font is the system one, capped so that it still fits a small screen
 * (override with {@code -Dlab.uiFont=<px>}).
 */
final class Theme {
    private Theme() {}

    // ---- surfaces and text
    static final Color BG = new Color(0xF2F4F8);
    static final Color CARD = Color.WHITE;
    static final Color FIELD = new Color(0xF6F7FA);
    static final Color LINE = new Color(0xE3E7EF);
    static final Color LINE_STRONG = new Color(0xC9D0DE);
    static final Color INK = new Color(0x1C2434);
    static final Color MUTED = new Color(0x667085);
    static final Color FAINT = new Color(0x9AA3B5);
    static final Color ACCENT = new Color(0x3B5BDB);
    static final Color ACCENT_DARK = new Color(0x2C46B5);
    static final Color ACCENT_SOFT = new Color(0xE8ECFF);

    // ---- the three matrices
    static final Color A = new Color(0xF2A900), A_TINT = new Color(0xFFF8E3), A_HI = new Color(0xFFE08A);
    static final Color B = new Color(0x2E90FA), B_TINT = new Color(0xEBF5FF), B_HI = new Color(0xB4D9FF);
    static final Color C = new Color(0x7A5AF8), C_TINT = new Color(0xF2EEFF), C_HI = new Color(0xD5CBFF);

    // ---- states
    static final Color SCRATCH = new Color(0xF76707);
    static final Color OK = new Color(0x12875F), OK_SOFT = new Color(0xE2F5EC);
    static final Color WARN = new Color(0xB45309), WARN_SOFT = new Color(0xFDEFD6);
    static final Color BAD = new Color(0xC0352B), BAD_SOFT = new Color(0xFCE7E5);

    // ---- the three algorithms
    static final Color STANDARD = new Color(0x667085);
    static final Color PACKING = new Color(0x4C6EF5);
    static final Color STRASSEN = new Color(0x0EA47A);

    static Color algorithmColor(String algoName) {
        if (algoName == null) return STANDARD;
        if (algoName.startsWith("Column")) return PACKING;
        if (algoName.startsWith("Strassen")) return STRASSEN;
        return STANDARD;
    }

    private static int base = 13;
    private static String family = "SansSerif";

    /** A length written for a 13 px font, scaled to the font in use. */
    static int px(int v) {
        return Math.max(1, (int) Math.round(v * base / 13.0));
    }

    static Font font(float relativeSize, int style) {
        return new Font(family, style, Math.max(8, Math.round(base * relativeSize)));
    }

    static Font mono(float relativeSize) {
        return new Font(Font.MONOSPACED, Font.PLAIN, Math.max(8, Math.round(base * relativeSize)));
    }

    static void install() {
        int system = 12;
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            Font f = UIManager.getFont("Label.font");
            if (f != null) system = f.getSize();
        } catch (Exception ignored) {
            // keep the default size
        }
        int screenHeight = Toolkit.getDefaultToolkit().getScreenSize().height;
        int cap = Math.max(13, screenHeight / 77);
        base = Math.max(13, Math.min(system, cap));
        String forced = System.getProperty("lab.uiFont");
        if (forced != null) {
            try {
                base = Math.max(9, Math.min(40, Integer.parseInt(forced.trim())));
            } catch (NumberFormatException ignored) {
                // keep the computed size
            }
        }
        family = pickFamily();

        // Metal is the one look-and-feel that every component below can restyle completely, on every platform.
        try {
            UIManager.setLookAndFeel("javax.swing.plaf.metal.MetalLookAndFeel");
        } catch (Exception ignored) {
            // keep whatever is installed
        }
        FontUIResource ui = new FontUIResource(font(1f, Font.PLAIN));
        for (Object key : Collections.list(UIManager.getDefaults().keys())) {
            if (UIManager.get(key) instanceof FontUIResource) UIManager.put(key, ui);
        }
        UIManager.put("Panel.background", BG);
        UIManager.put("OptionPane.background", BG);
        UIManager.put("OptionPane.messageForeground", INK);
        UIManager.put("Label.foreground", INK);
        UIManager.put("Button.disabledText", FAINT);
        UIManager.put("ToolTip.background", INK);
        UIManager.put("ToolTip.foreground", Color.WHITE);
        UIManager.put("ToolTip.border", BorderFactory.createEmptyBorder(px(5), px(8), px(5), px(8)));
        UIManager.put("ToolTip.font", font(0.95f, Font.PLAIN));
        UIManager.put("TextField.selectionBackground", ACCENT_SOFT);
        UIManager.put("TextField.selectionForeground", INK);
        UIManager.put("FormattedTextField.selectionBackground", ACCENT_SOFT);
        UIManager.put("FormattedTextField.selectionForeground", INK);
        UIManager.put("TextArea.selectionBackground", ACCENT_SOFT);
        UIManager.put("TextArea.selectionForeground", INK);
        UIManager.put("Table.selectionBackground", ACCENT_SOFT);
        UIManager.put("Table.selectionForeground", INK);
    }

    private static String pickFamily() {
        Set<String> have = new HashSet<>(Arrays.asList(
                GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()));
        for (String f : new String[]{"Inter", "Segoe UI", "SF Pro Text", "Helvetica Neue", "Roboto", "Noto Sans", "Ubuntu", "Cantarell", "DejaVu Sans"}) {
            if (have.contains(f)) return f;
        }
        return "SansSerif";
    }
}
