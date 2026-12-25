import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import javax.swing.*;
import javax.swing.plaf.basic.BasicScrollBarUI;
import javax.swing.plaf.basic.BasicSliderUI;
import javax.swing.plaf.basic.BasicSpinnerUI;
import javax.swing.plaf.basic.BasicSplitPaneDivider;
import javax.swing.plaf.basic.BasicSplitPaneUI;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.JTableHeader;
import javax.swing.table.TableCellRenderer;

/** The small, self-painted components the lab is made of (no external library). */
final class Widgets {
    private Widgets() {}

    private static int px(int v) {
        return Theme.px(v);
    }

    static Graphics2D smooth(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        return g2;
    }

    static JLabel label(String text, float size, int style, Color color) {
        JLabel l = new JLabel(text);
        l.setFont(Theme.font(size, style));
        l.setForeground(color);
        return l;
    }

    static JPanel transparent(LayoutManager lm) {
        JPanel p = new JPanel(lm);
        p.setOpaque(false);
        return p;
    }

    // ------------------------------------------------------------------------------------------------ card

    /** A white rounded panel with a soft shadow and an optional header: coloured dot, title, subtitle, actions. */
    static class Card extends JPanel {
        private static final long serialVersionUID = 1L;
        private final JLabel title = label("", 1.0f, Font.BOLD, Theme.INK);
        private final JLabel subtitle = label("", 0.92f, Font.PLAIN, Theme.MUTED);
        private final JPanel actions = transparent(new FlowLayout(FlowLayout.RIGHT, px(6), 0));
        final JPanel body = transparent(new BorderLayout());

        Card(String titleText, Color accent) {
            super(new BorderLayout(0, px(8)));
            setOpaque(false);
            setBorder(BorderFactory.createEmptyBorder(px(11), px(14), px(14), px(14)));
            if (titleText != null) {
                title.setText(titleText);
                JPanel left = transparent(new FlowLayout(FlowLayout.LEFT, px(8), 0));
                if (accent != null) left.add(new Dot(accent));
                left.add(title);
                left.add(subtitle);
                JPanel header = transparent(new BorderLayout());
                header.add(left, BorderLayout.WEST);
                header.add(actions, BorderLayout.EAST);
                add(header, BorderLayout.NORTH);
            }
            add(body, BorderLayout.CENTER);
        }

        void setTitle(String text) {
            title.setText(text);
        }

        void setSubtitle(String text) {
            subtitle.setText(text);
        }

        void addAction(Component c) {
            actions.add(c);
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = smooth(g0);
            int w = getWidth(), h = getHeight(), arc = px(14);
            g.setColor(new Color(16, 24, 40, 12));
            g.fillRoundRect(0, 2, w, h - 2, arc, arc);
            g.setColor(Theme.CARD);
            g.fillRoundRect(0, 0, w, h - 2, arc, arc);
            g.setColor(Theme.LINE);
            g.drawRoundRect(0, 0, w - 1, h - 3, arc, arc);
            g.dispose();
        }
    }

    private static final class Dot extends JComponent {
        private static final long serialVersionUID = 1L;
        private final Color color;

        Dot(Color color) {
            this.color = color;
            setOpaque(false);
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(px(10), px(10));
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = smooth(g0);
            g.setColor(color);
            int d = px(10);
            g.fillOval(0, (getHeight() - d) / 2, d, d);
            g.dispose();
        }
    }

    // ---------------------------------------------------------------------------------------------- button

    static class FlatButton extends JButton {
        private static final long serialVersionUID = 1L;

        enum Kind { PRIMARY, SECONDARY, SUBTLE }

        private final Kind kind;

        FlatButton(String text, Kind kind) {
            super(text);
            this.kind = kind;
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setOpaque(false);
            setRolloverEnabled(true);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setFont(Theme.font(1f, kind == Kind.PRIMARY ? Font.BOLD : Font.PLAIN));
            setForeground(kind == Kind.PRIMARY ? Color.WHITE : kind == Kind.SUBTLE ? Theme.ACCENT : Theme.INK);
            setBorder(BorderFactory.createEmptyBorder(px(8), px(16), px(8), px(16)));
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = smooth(g0);
            int w = getWidth(), h = getHeight(), arc = px(10);
            boolean on = isEnabled();
            boolean press = on && getModel().isPressed();
            boolean over = on && getModel().isRollover();
            switch (kind) {
                case PRIMARY:
                    g.setColor(!on ? Theme.LINE : press ? Theme.ACCENT_DARK : over ? new Color(0x4B69E2) : Theme.ACCENT);
                    g.fillRoundRect(0, 0, w, h, arc, arc);
                    break;
                case SECONDARY:
                    g.setColor(!on ? Theme.FIELD : press ? Theme.ACCENT_SOFT : over ? new Color(0xF4F6FD) : Theme.CARD);
                    g.fillRoundRect(0, 0, w, h, arc, arc);
                    g.setColor(over && on ? Theme.ACCENT : Theme.LINE_STRONG);
                    g.drawRoundRect(0, 0, w - 1, h - 1, arc, arc);
                    break;
                default:
                    if (over || press) {
                        g.setColor(Theme.ACCENT_SOFT);
                        g.fillRoundRect(0, 0, w, h, arc, arc);
                    }
                    break;
            }
            g.dispose();
            super.paintComponent(g0);
        }
    }

    // ---------------------------------------------------------------------------------------- segmented

    /** A row of mutually exclusive choices, each with a name and a one-line caption. */
    static class Segmented extends JComponent {
        private static final long serialVersionUID = 1L;
        private final String[] values, labels, captions;
        private final List<ActionListener> listeners = new ArrayList<>();
        private int selected = 0, hover = -1;

        Segmented(String[] values, String[] labels, String[] captions) {
            this.values = values;
            this.labels = labels;
            this.captions = captions;
            setOpaque(false);
            setFocusable(true);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    requestFocusInWindow();
                    int i = indexAt(e.getX());
                    if (isEnabled() && i >= 0) select(i, true);
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    hover = -1;
                    repaint();
                }
            });
            addMouseMotionListener(new MouseAdapter() {
                @Override
                public void mouseMoved(MouseEvent e) {
                    hover = indexAt(e.getX());
                    repaint();
                }
            });
            addFocusListener(new FocusAdapter() {
                @Override
                public void focusGained(FocusEvent e) {
                    repaint();
                }

                @Override
                public void focusLost(FocusEvent e) {
                    repaint();
                }
            });
            getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_RIGHT, 0), "next");
            getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_LEFT, 0), "prev");
            getActionMap().put("next", new AbstractAction() {
                private static final long serialVersionUID = 1L;

                @Override
                public void actionPerformed(ActionEvent e) {
                    if (isEnabled()) select(Math.min(Segmented.this.values.length - 1, selected + 1), true);
                }
            });
            getActionMap().put("prev", new AbstractAction() {
                private static final long serialVersionUID = 1L;

                @Override
                public void actionPerformed(ActionEvent e) {
                    if (isEnabled()) select(Math.max(0, selected - 1), true);
                }
            });
        }

        Object getSelectedItem() {
            return values[selected];
        }

        void setSelectedItem(Object value) {
            for (int i = 0; i < values.length; i++) if (values[i].equals(value)) select(i, false);
        }

        void addActionListener(ActionListener l) {
            listeners.add(l);
        }

        private void select(int i, boolean fire) {
            if (i == selected) return;
            selected = i;
            repaint();
            if (fire) {
                ActionEvent ev = new ActionEvent(this, ActionEvent.ACTION_PERFORMED, values[i]);
                for (ActionListener l : listeners) l.actionPerformed(ev);
            }
        }

        private int inset() {
            return px(3);
        }

        private int indexAt(int x) {
            int w = getWidth() - 2 * inset();
            if (w <= 0 || x < inset() || x >= inset() + w) return -1;
            return Math.min(values.length - 1, (x - inset()) * values.length / w);
        }

        @Override
        public Dimension getPreferredSize() {
            FontMetrics fb = getFontMetrics(Theme.font(1f, Font.BOLD));
            FontMetrics fs = getFontMetrics(Theme.font(0.8f, Font.PLAIN));
            int seg = 0;
            for (int i = 0; i < values.length; i++) {
                seg = Math.max(seg, Math.max(fb.stringWidth(labels[i]), captions == null ? 0 : fs.stringWidth(captions[i])));
            }
            seg += 2 * px(captions == null ? 14 : 16);
            int textHeight = fb.getHeight() + (captions == null ? 0 : fs.getHeight());
            return new Dimension(seg * values.length + 2 * inset(), textHeight + px(captions == null ? 10 : 14) + 2 * inset());
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = smooth(g0);
            int w = getWidth(), h = getHeight(), arc = px(12), in = inset();
            if (!isEnabled()) g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.55f));
            g.setColor(Theme.FIELD);
            g.fillRoundRect(0, 0, w, h, arc, arc);
            g.setColor(Theme.LINE);
            g.drawRoundRect(0, 0, w - 1, h - 1, arc, arc);
            int segW = (w - 2 * in) / values.length;
            Font fBold = Theme.font(1f, Font.BOLD), fSmall = Theme.font(0.8f, Font.PLAIN);
            FontMetrics fb = g.getFontMetrics(fBold), fs = g.getFontMetrics(fSmall);
            for (int i = 0; i < values.length; i++) {
                int x = in + i * segW;
                if (i == selected) {
                    g.setColor(new Color(16, 24, 40, 14));
                    g.fillRoundRect(x, in + 1, segW, h - 2 * in, arc - px(3), arc - px(3));
                    g.setColor(Theme.CARD);
                    g.fillRoundRect(x, in, segW, h - 2 * in - 1, arc - px(3), arc - px(3));
                    g.setColor(isFocusOwner() ? Theme.ACCENT : Theme.LINE_STRONG);
                    g.drawRoundRect(x, in, segW - 1, h - 2 * in - 2, arc - px(3), arc - px(3));
                } else if (i == hover && isEnabled()) {
                    g.setColor(new Color(255, 255, 255, 150));
                    g.fillRoundRect(x, in, segW, h - 2 * in - 1, arc - px(3), arc - px(3));
                }
                int textBlock = fb.getHeight() + (captions == null ? 0 : fs.getHeight());
                int top = (h - textBlock) / 2;
                g.setFont(fBold);
                g.setColor(i == selected ? Theme.ACCENT : Theme.INK);
                g.drawString(labels[i], x + (segW - fb.stringWidth(labels[i])) / 2, top + fb.getAscent());
                if (captions != null) {
                    g.setFont(fSmall);
                    g.setColor(Theme.MUTED);
                    g.drawString(captions[i], x + (segW - fs.stringWidth(captions[i])) / 2, top + fb.getHeight() + fs.getAscent());
                }
            }
            g.dispose();
        }
    }

    // -------------------------------------------------------------------------------------------- chip

    /** A small rounded label ("A 3×4", "seed 42"). */
    static class Chip extends JLabel {
        private static final long serialVersionUID = 1L;
        private Color fill;

        Chip(String text, Color foreground, Color fill) {
            super(text);
            this.fill = fill;
            setForeground(foreground);
            setFont(Theme.font(0.92f, Font.BOLD));
            setOpaque(false);
            setBorder(BorderFactory.createEmptyBorder(px(4), px(11), px(4), px(11)));
        }

        void setColors(Color foreground, Color fill) {
            setForeground(foreground);
            this.fill = fill;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = smooth(g0);
            g.setColor(fill);
            g.fillRoundRect(0, 0, getWidth(), getHeight(), getHeight(), getHeight());
            g.dispose();
            super.paintComponent(g0);
        }
    }

    // ------------------------------------------------------------------------------------------ spinner

    /** A number box with a rounded outline and two flat step buttons. */
    static class Spinner extends JSpinner {
        private static final long serialVersionUID = 1L;

        Spinner(SpinnerNumberModel model, int columns) {
            super(model);
            setUI(new SpinUI());
            setOpaque(false);
            setBorder(BorderFactory.createEmptyBorder(px(1), px(2), px(1), px(2)));
            JSpinner.DefaultEditor ed = (JSpinner.DefaultEditor) getEditor();
            ed.setOpaque(false);
            ed.setBorder(null);
            JFormattedTextField tf = ed.getTextField();
            tf.setOpaque(false);
            tf.setColumns(columns);
            tf.setFont(Theme.font(1f, Font.PLAIN));
            tf.setForeground(Theme.INK);
            tf.setHorizontalAlignment(SwingConstants.RIGHT);
            tf.setBorder(BorderFactory.createEmptyBorder(px(5), px(8), px(5), px(4)));
            tf.addFocusListener(new FocusAdapter() {
                @Override
                public void focusGained(FocusEvent e) {
                    Spinner.this.repaint();
                }

                @Override
                public void focusLost(FocusEvent e) {
                    Spinner.this.repaint();
                }
            });
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = smooth(g0);
            int w = getWidth(), h = getHeight(), arc = px(9);
            boolean focus = ((JSpinner.DefaultEditor) getEditor()).getTextField().hasFocus();
            g.setColor(isEnabled() ? Theme.CARD : Theme.FIELD);
            g.fillRoundRect(0, 0, w, h, arc, arc);
            g.setColor(focus ? Theme.ACCENT : Theme.LINE_STRONG);
            g.drawRoundRect(0, 0, w - 1, h - 1, arc, arc);
            g.dispose();
            super.paintComponent(g0);
        }
    }

    private static final class SpinUI extends BasicSpinnerUI {
        @Override
        protected Component createNextButton() {
            Component b = new Arrow(SwingConstants.NORTH);
            b.setName("Spinner.nextButton");
            installNextButtonListeners(b);
            return b;
        }

        @Override
        protected Component createPreviousButton() {
            Component b = new Arrow(SwingConstants.SOUTH);
            b.setName("Spinner.previousButton");
            installPreviousButtonListeners(b);
            return b;
        }
    }

    private static final class Arrow extends JButton {
        private static final long serialVersionUID = 1L;
        private final int direction;

        Arrow(int direction) {
            this.direction = direction;
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setFocusable(false);
            setOpaque(false);
            setRolloverEnabled(true);
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(px(18), px(12));
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = smooth(g0);
            int w = getWidth(), h = getHeight();
            if (isEnabled() && getModel().isRollover()) {
                g.setColor(Theme.ACCENT_SOFT);
                g.fillRoundRect(px(2), px(1), w - px(4), h - px(2), px(6), px(6));
            }
            g.setColor(isEnabled() ? (getModel().isRollover() ? Theme.ACCENT : Theme.MUTED) : Theme.FAINT);
            int cx = w / 2, cy = h / 2, a = px(3);
            int[] xs = {cx - a, cx + a, cx};
            int[] ys = direction == SwingConstants.NORTH ? new int[]{cy + a / 2 + 1, cy + a / 2 + 1, cy - a / 2 - 1}
                                                         : new int[]{cy - a / 2 - 1, cy - a / 2 - 1, cy + a / 2 + 1};
            g.fillPolygon(xs, ys, 3);
            g.dispose();
        }
    }

    // ------------------------------------------------------------------------------------------ slider

    static void styleSlider(JSlider s) {
        s.setOpaque(false);
        s.setFocusable(true);
        s.setUI(new SliderUI(s));
    }

    private static final class SliderUI extends BasicSliderUI {
        SliderUI(JSlider s) {
            super(s);
        }

        @Override
        protected Dimension getThumbSize() {
            return new Dimension(px(18), px(18));
        }

        @Override
        public void paintFocus(Graphics g) {
            // the thumb shows the focus
        }

        @Override
        public void paintTrack(Graphics g0) {
            Graphics2D g = smooth(g0);
            Rectangle t = trackRect;
            int th = px(5), cy = t.y + t.height / 2 - th / 2;
            g.setColor(Theme.LINE);
            g.fillRoundRect(t.x, cy, t.width, th, th, th);
            int filled = thumbRect.x + thumbRect.width / 2 - t.x;
            g.setColor(slider.isEnabled() ? Theme.ACCENT : Theme.LINE_STRONG);
            g.fillRoundRect(t.x, cy, Math.max(th, filled), th, th, th);
            g.dispose();
        }

        @Override
        public void paintThumb(Graphics g0) {
            Graphics2D g = smooth(g0);
            Rectangle r = thumbRect;
            int d = Math.min(r.width, r.height) - 2;
            int x = r.x + (r.width - d) / 2, y = r.y + (r.height - d) / 2;
            g.setColor(new Color(16, 24, 40, 40));
            g.fillOval(x, y + 1, d, d);
            g.setColor(Theme.CARD);
            g.fillOval(x, y, d, d);
            g.setColor(slider.isEnabled() ? Theme.ACCENT : Theme.LINE_STRONG);
            g.setStroke(new BasicStroke(2f));
            g.drawOval(x + 1, y + 1, d - 2, d - 2);
            g.dispose();
        }
    }

    // ------------------------------------------------------------------------------- scroll and split

    static JScrollPane scroll(Component view) {
        JScrollPane sp = new JScrollPane(view);
        sp.setBorder(null);
        sp.setOpaque(false);
        sp.getViewport().setOpaque(false);
        sp.getVerticalScrollBar().setUI(new ScrollUI());
        sp.getHorizontalScrollBar().setUI(new ScrollUI());
        sp.getVerticalScrollBar().setUnitIncrement(px(16));
        sp.getHorizontalScrollBar().setUnitIncrement(px(16));
        return sp;
    }

    private static final class ScrollUI extends BasicScrollBarUI {
        private static JButton none() {
            JButton b = new JButton();
            Dimension zero = new Dimension(0, 0);
            b.setPreferredSize(zero);
            b.setMinimumSize(zero);
            b.setMaximumSize(zero);
            return b;
        }

        @Override
        protected JButton createDecreaseButton(int orientation) {
            return none();
        }

        @Override
        protected JButton createIncreaseButton(int orientation) {
            return none();
        }

        @Override
        public Dimension getPreferredSize(JComponent c) {
            return new Dimension(px(11), px(11));
        }

        @Override
        protected void paintTrack(Graphics g, JComponent c, Rectangle r) {
            // transparent track
        }

        @Override
        protected void paintThumb(Graphics g0, JComponent c, Rectangle r) {
            if (r.isEmpty() || !c.isEnabled()) return;
            Graphics2D g = smooth(g0);
            g.setColor(isDragging || isThumbRollover() ? Theme.FAINT : Theme.LINE_STRONG);
            int pad = px(2);
            g.fillRoundRect(r.x + pad, r.y + pad, r.width - 2 * pad, r.height - 2 * pad, px(8), px(8));
            g.dispose();
        }
    }

    static void styleSplit(JSplitPane sp) {
        sp.setUI(new BasicSplitPaneUI() {
            @Override
            public BasicSplitPaneDivider createDefaultDivider() {
                return new BasicSplitPaneDivider(this) {
                    private static final long serialVersionUID = 1L;

                    @Override
                    public void paint(Graphics g0) {
                        Graphics2D g = smooth(g0);
                        g.setColor(Theme.LINE_STRONG);
                        int len = px(36), t = px(4);
                        if (splitPane.getOrientation() == JSplitPane.HORIZONTAL_SPLIT) {
                            g.fillRoundRect((getWidth() - t) / 2, (getHeight() - len) / 2, t, len, t, t);
                        } else {
                            g.fillRoundRect((getWidth() - len) / 2, (getHeight() - t) / 2, len, t, t, t);
                        }
                        g.dispose();
                    }
                };
            }
        });
        sp.setBorder(null);
        sp.setOpaque(false);
        sp.setContinuousLayout(true);
        sp.setDividerSize(px(10));
        ((BasicSplitPaneUI) sp.getUI()).getDivider().setBorder(null);
    }

    // ------------------------------------------------------------------------------------------ cells

    /** A matrix cell: rounded, tinted with its matrix colour, accent outline while focused. */
    static class CellField extends JTextField {
        private static final long serialVersionUID = 1L;

        CellField(String text, Font font) {
            super(text, 3);
            setFont(font);
            setOpaque(false);
            setHorizontalAlignment(CENTER);
            setForeground(Theme.INK);
            setBorder(BorderFactory.createEmptyBorder(px(3), px(2), px(3), px(2)));
            setCaretColor(Theme.ACCENT);
            addFocusListener(new FocusAdapter() {
                @Override
                public void focusGained(FocusEvent e) {
                    repaint();
                }

                @Override
                public void focusLost(FocusEvent e) {
                    repaint();
                }
            });
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = smooth(g0);
            int arc = px(8);
            g.setColor(getBackground());
            g.fillRoundRect(0, 0, getWidth(), getHeight(), arc, arc);
            g.setColor(hasFocus() ? Theme.ACCENT : Theme.LINE);
            g.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, arc, arc);
            g.dispose();
            super.paintComponent(g0);
        }
    }

    // ------------------------------------------------------------------------------------------ table

    static void styleTable(JTable t) {
        t.setShowGrid(false);
        t.setIntercellSpacing(new Dimension(0, 0));
        t.setFillsViewportHeight(true);
        t.setBackground(Theme.CARD);
        t.setForeground(Theme.INK);
        t.setSelectionBackground(Theme.ACCENT_SOFT);
        t.setSelectionForeground(Theme.INK);
        t.setFont(Theme.font(0.95f, Font.PLAIN));
        t.setRowHeight(t.getFontMetrics(t.getFont()).getHeight() + px(12));
        t.setDefaultRenderer(Object.class, new CellRenderer());
        JTableHeader h = t.getTableHeader();
        h.setReorderingAllowed(false);
        h.setDefaultRenderer(new HeaderRenderer());
        h.setPreferredSize(new Dimension(1, t.getFontMetrics(t.getFont()).getHeight() + px(14)));
    }

    static class CellRenderer extends DefaultTableCellRenderer {
        private static final long serialVersionUID = 1L;

        @Override
        public Component getTableCellRendererComponent(JTable t, Object v, boolean sel, boolean foc, int r, int c) {
            super.getTableCellRendererComponent(t, v, sel, false, r, c);
            setBorder(BorderFactory.createEmptyBorder(0, px(10), 0, px(10)));
            setFont(t.getFont());
            if (!sel) {
                setBackground(r % 2 == 0 ? Theme.CARD : new Color(0xFAFBFD));
                setForeground(c == 0 ? Theme.FAINT : Theme.INK);
            }
            return this;
        }
    }

    private static final class HeaderRenderer extends DefaultTableCellRenderer {
        private static final long serialVersionUID = 1L;

        @Override
        public Component getTableCellRendererComponent(JTable t, Object v, boolean sel, boolean foc, int r, int c) {
            super.getTableCellRendererComponent(t, v, false, false, r, c);
            setOpaque(true);
            setBackground(Theme.FIELD);
            setForeground(Theme.MUTED);
            setFont(Theme.font(0.88f, Font.BOLD));
            setHorizontalAlignment(LEFT);
            setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(0, 0, 1, 0, Theme.LINE),
                    BorderFactory.createEmptyBorder(0, px(10), 0, px(10))));
            return this;
        }
    }

    /** Paints the correctness verdict as a coloured pill. */
    static final class PillRenderer extends JLabel implements TableCellRenderer {
        private static final long serialVersionUID = 1L;
        private Color rowBg = Theme.CARD, pillBg = Theme.OK_SOFT, pillFg = Theme.OK;

        PillRenderer() {
            setOpaque(false);
        }

        @Override
        public Component getTableCellRendererComponent(JTable t, Object v, boolean sel, boolean foc, int r, int c) {
            String s = String.valueOf(v);
            setText(s);
            setFont(Theme.font(0.88f, Font.BOLD));
            rowBg = sel ? Theme.ACCENT_SOFT : r % 2 == 0 ? Theme.CARD : new Color(0xFAFBFD);
            if (s.startsWith("EXACT")) { pillBg = Theme.OK_SOFT; pillFg = Theme.OK; }
            else if (s.startsWith("WITHIN")) { pillBg = Theme.WARN_SOFT; pillFg = Theme.WARN; }
            else { pillBg = Theme.BAD_SOFT; pillFg = Theme.BAD; }
            return this;
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = smooth(g0);
            g.setColor(rowBg);
            g.fillRect(0, 0, getWidth(), getHeight());
            FontMetrics fm = g.getFontMetrics(getFont());
            int padX = px(9), padY = px(3);
            int w = fm.stringWidth(getText()) + 2 * padX, h = fm.getHeight() + 2 * padY;
            int x = px(8), y = (getHeight() - h) / 2;
            g.setColor(pillBg);
            g.fillRoundRect(x, y, w, h, h, h);
            g.setColor(pillFg);
            g.setFont(getFont());
            g.drawString(getText(), x + padX, y + padY + fm.getAscent());
            g.dispose();
        }
    }
}
