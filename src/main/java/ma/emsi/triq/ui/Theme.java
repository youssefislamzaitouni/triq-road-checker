package ma.emsi.triq.ui;

import ma.emsi.triq.core.Severity;
import org.opencv.core.Scalar;

import javax.swing.*;
import javax.swing.plaf.basic.BasicScrollBarUI;
import javax.swing.plaf.basic.BasicSliderUI;
import java.awt.*;
import java.awt.event.ActionListener;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;

/** Colours, fonts and custom-painted controls of the application. */
final class Theme {

    static final Color BG = new Color(0x16181B);
    static final Color PANEL = new Color(0x1F2226);
    static final Color RAISED = new Color(0x2B2F35);
    static final Color HOVER = new Color(0x373C43);
    static final Color TEXT = new Color(0xECEEF0);
    static final Color MUTED = new Color(0x9BA3AD);
    static final Color ACCENT = new Color(0xFFC22E); // road-marking yellow
    static final Color ON_ACCENT = new Color(0x1B1600);

    private static final String FAMILY = pickFont("Segoe UI", "Inter", "Noto Sans", "DejaVu Sans");

    private Theme() {
    }

    static Font font(int style, float size) {
        return new Font(FAMILY, style, 1).deriveFont(size);
    }

    private static String pickFont(String... wanted) {
        java.util.List<String> have = java.util.List.of(
                GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames());
        for (String w : wanted) if (have.contains(w)) return w;
        return Font.SANS_SERIF;
    }

    static Color color(Severity s) {
        Scalar bgr = s.color();
        return switch (s) {
            case HIGH -> new Color(0xFF5A4F); // softer red, readable on dark
            default -> new Color((int) bgr.val[2], (int) bgr.val[1], (int) bgr.val[0]);
        };
    }

    static Graphics2D smooth(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        return g2;
    }

    static JLabel label(String text, int style, float size, Color color) {
        JLabel l = new JLabel(text);
        l.setFont(font(style, size));
        l.setForeground(color);
        return l;
    }

    // ---------------------------------------------------------------- buttons

    /** Flat rounded button. "Selected" paints it in the accent colour. */
    static class FlatButton extends JButton {
        private boolean on;

        FlatButton(String text, ActionListener action) {
            super(text);
            setFont(font(Font.BOLD, 13));
            setForeground(TEXT);
            setBorder(BorderFactory.createEmptyBorder(9, 14, 9, 14));
            setContentAreaFilled(false);
            setFocusPainted(false);
            setBorderPainted(false);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setRequestFocusEnabled(false); // a mouse click must not take Space away from play / pause
            addActionListener(action);
        }

        void setOn(boolean on) {
            this.on = on;
            setForeground(on ? ON_ACCENT : TEXT);
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = smooth(g);
            Color fill = on ? ACCENT : getModel().isRollover() && isEnabled() ? HOVER : RAISED;
            if (getModel().isPressed()) fill = fill.darker();
            g2.setColor(fill);
            g2.fill(new RoundRectangle2D.Float(0, 0, getWidth(), getHeight(), 10, 10));
            if (isFocusOwner()) {
                g2.setColor(on ? TEXT : ACCENT);
                g2.setStroke(new BasicStroke(1.5f));
                g2.draw(new RoundRectangle2D.Float(1, 1, getWidth() - 2, getHeight() - 2, 9, 9));
            }
            g2.dispose();
            super.paintComponent(g);
        }
    }

    /** Play / pause button with a drawn icon, so it does not depend on the font. */
    static final class PlayButton extends FlatButton {
        private boolean playing;

        PlayButton(ActionListener action) {
            super("", action);
            setPreferredSize(new Dimension(42, 36));
            setPlaying(false);
        }

        void setPlaying(boolean playing) {
            this.playing = playing;
            setToolTipText(playing ? "Pause (Space)" : "Play (Space)");
            getAccessibleContext().setAccessibleName(playing ? "Pause" : "Play");
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = smooth(g);
            g2.setColor(isEnabled() ? TEXT : MUTED);
            int cx = getWidth() / 2, cy = getHeight() / 2;
            if (playing) {
                g2.fillRect(cx - 6, cy - 7, 4, 14);
                g2.fillRect(cx + 2, cy - 7, 4, 14);
            } else {
                Path2D p = new Path2D.Float();
                p.moveTo(cx - 5, cy - 8);
                p.lineTo(cx + 8, cy);
                p.lineTo(cx - 5, cy + 8);
                p.closePath();
                g2.fill(p);
            }
            g2.dispose();
        }
    }

    // ---------------------------------------------------------------- slider and scroll bar

    static void style(JSlider slider) {
        slider.setOpaque(false);
        slider.setUI(new BasicSliderUI(slider) {
            @Override
            protected Dimension getThumbSize() {
                return new Dimension(16, 16);
            }

            @Override
            public void paintTrack(Graphics g) {
                Graphics2D g2 = smooth(g);
                int y = trackRect.y + trackRect.height / 2 - 2;
                g2.setColor(HOVER);
                g2.fillRoundRect(trackRect.x, y, trackRect.width, 4, 4, 4);
                g2.setColor(slider.isEnabled() ? ACCENT : MUTED.darker());
                g2.fillRoundRect(trackRect.x, y, thumbRect.x + 8 - trackRect.x, 4, 4, 4);
                g2.dispose();
            }

            @Override
            public void paintThumb(Graphics g) {
                Graphics2D g2 = smooth(g);
                g2.setColor(slider.isEnabled() ? TEXT : MUTED.darker());
                g2.fillOval(thumbRect.x + 1, thumbRect.y + 1, 14, 14);
                if (slider.isFocusOwner()) {
                    g2.setColor(ACCENT);
                    g2.setStroke(new BasicStroke(2));
                    g2.drawOval(thumbRect.x + 1, thumbRect.y + 1, 13, 13);
                }
                g2.dispose();
            }

            @Override
            public void paintFocus(Graphics g) {
                // drawn on the thumb
            }
        });
    }

    static void style(JScrollPane pane) {
        pane.setBorder(BorderFactory.createEmptyBorder());
        pane.setOpaque(false);
        pane.getViewport().setOpaque(false);
        pane.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        JScrollBar bar = pane.getVerticalScrollBar();
        bar.setUnitIncrement(16);
        bar.setPreferredSize(new Dimension(8, 0));
        bar.setOpaque(false);
        bar.setUI(new BasicScrollBarUI() {
            @Override
            protected JButton createDecreaseButton(int o) {
                return none();
            }

            @Override
            protected JButton createIncreaseButton(int o) {
                return none();
            }

            private JButton none() {
                JButton b = new JButton();
                b.setPreferredSize(new Dimension(0, 0));
                return b;
            }

            @Override
            protected void paintTrack(Graphics g, JComponent c, Rectangle r) {
                // transparent
            }

            @Override
            protected void paintThumb(Graphics g, JComponent c, Rectangle r) {
                Graphics2D g2 = smooth(g);
                g2.setColor(HOVER);
                g2.fillRoundRect(r.x + 1, r.y, r.width - 2, r.height, 6, 6);
                g2.dispose();
            }
        });
    }
}
