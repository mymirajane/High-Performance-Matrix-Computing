import javax.swing.*;

public class Main {
    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            Theme.install();
            MatrixLabFrame frame = new MatrixLabFrame();
            frame.setVisible(true);
        });
    }
}