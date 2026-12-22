import javax.swing.*;

public class Main {
    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            try {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } catch (Exception ignored) {}
            UiScale.normalizeFonts();
            UIManager.put("Slider.paintValue", Boolean.FALSE);   // GTK would draw the raw exponent above the budget knob
            new MatrixLabFrame().setVisible(true);
        });
    }
}