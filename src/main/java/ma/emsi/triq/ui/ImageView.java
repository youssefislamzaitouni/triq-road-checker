package ma.emsi.triq.ui;

import ma.emsi.triq.core.Detection;
import org.opencv.core.Rect;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.util.List;

/** Shows the road picture, with the boxes and the head-up display drawn at screen resolution. */
final class ImageView extends JComponent {

    private BufferedImage image;
    private List<Detection> detections = List.of();
    private List<Integer> ids = List.of();
    private String info = "";
    private double roadTop;
    private boolean adjustingRoad;
    private int highlighted = -1;

    ImageView() {
        setPreferredSize(new Dimension(880, 600));
        setFont(Theme.font(Font.BOLD, 12));
        setFocusable(true);
    }

    /** @param ids pothole numbers in a video, or an empty list for a picture */
    void show(BufferedImage image, List<Detection> detections, List<Integer> ids, String info) {
        this.image = image;
        this.detections = detections;
        this.ids = ids;
        this.info = info;
        repaint();
    }

    void highlight(int index) {
        highlighted = index;
        repaint();
    }

    void setRoadTop(double ratio, boolean adjusting) {
        roadTop = ratio;
        adjustingRoad = adjusting;
        repaint();
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = Theme.smooth(g);
        g2.setColor(Theme.BG);
        g2.fillRect(0, 0, getWidth(), getHeight());
        if (image == null) paintEmpty(g2);
        else paintPicture(g2);
        g2.dispose();
    }

    private void paintPicture(Graphics2D g) {
        double s = Math.min((double) getWidth() / image.getWidth(), (double) getHeight() / image.getHeight());
        int w = (int) Math.round(image.getWidth() * s), h = (int) Math.round(image.getHeight() * s);
        int x0 = (getWidth() - w) / 2, y0 = (getHeight() - h) / 2;
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(image, x0, y0, w, h, null);

        paintRoadLimit(g, x0, y0, w, h);

        // Weakest first, so the most certain labels end up on top.
        for (int i = detections.size() - 1; i >= 0; i--) if (i != highlighted) paintBox(g, i, s, x0, y0, w);
        if (highlighted >= 0 && highlighted < detections.size()) paintBox(g, highlighted, s, x0, y0, w);

        chip(g, info, x0 + 12, y0 + 12);
    }

    private void paintRoadLimit(Graphics2D g, int x0, int y0, int w, int h) {
        int y = y0 + (int) (h * roadTop);
        if (adjustingRoad) { // shade the ignored part only while the slider moves
            g.setColor(new Color(0, 0, 0, 130));
            g.fillRect(x0, y0, w, y - y0);
        }
        g.setColor(new Color(255, 255, 255, adjustingRoad ? 220 : 80));
        g.setStroke(new BasicStroke(1.2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10, new float[]{8, 8}, 0));
        g.drawLine(x0, y, x0 + w, y);
    }

    private void paintBox(Graphics2D g, int i, double s, int x0, int y0, int viewWidth) {
        Detection d = detections.get(i);
        Rect b = d.box();
        Color color = Theme.color(d.severity());
        double x = x0 + b.x * s, y = y0 + b.y * s, w = b.width * s, h = b.height * s;
        boolean strong = i == highlighted;
        RoundRectangle2D box = new RoundRectangle2D.Double(x, y, w, h, 8, 8);
        g.setColor(new Color(color.getRed(), color.getGreen(), color.getBlue(), strong ? 90 : 38));
        g.fill(box);
        g.setColor(color);
        g.setStroke(new BasicStroke(strong ? 3.5f : 2f));
        g.draw(box);

        int id = i < ids.size() ? ids.get(i) : 0;
        String text = (id > 0 ? "#" + id + "  " : "") + Math.round(d.confidence() * 100) + "%";
        if (w < 34 && !strong) return; // no room for a label on distant potholes
        g.setFont(getFont());
        FontMetrics fm = g.getFontMetrics();
        int tw = fm.stringWidth(text) + 12, th = fm.getHeight() + 4;
        double tx = Math.max(x0, Math.min(x, x0 + viewWidth - tw));
        double ty = y - th - 3 >= y0 ? y - th - 3 : y + h + 3;
        g.fill(new RoundRectangle2D.Double(tx, ty, tw, th, 6, 6));
        g.setColor(Theme.ON_ACCENT);
        g.drawString(text, (float) tx + 6, (float) ty + 2 + fm.getAscent());
    }

    private void chip(Graphics2D g, String text, int x, int y) {
        if (text.isEmpty()) return;
        g.setFont(Theme.font(Font.PLAIN, 13));
        FontMetrics fm = g.getFontMetrics();
        g.setColor(new Color(0x16, 0x18, 0x1B, 215));
        g.fillRoundRect(x, y, fm.stringWidth(text) + 20, fm.getHeight() + 10, 10, 10);
        g.setColor(Theme.TEXT);
        g.drawString(text, x + 10, y + 5 + fm.getAscent());
    }

    private void paintEmpty(Graphics2D g) {
        int cx = getWidth() / 2, cy = getHeight() / 2;
        // a small road running to the horizon
        Path2D road = new Path2D.Float();
        road.moveTo(cx - 14, cy - 110);
        road.lineTo(cx + 14, cy - 110);
        road.lineTo(cx + 90, cy);
        road.lineTo(cx - 90, cy);
        road.closePath();
        g.setColor(Theme.RAISED);
        g.fill(road);
        g.setColor(Theme.ACCENT);
        for (int[] m : new int[][]{{-102, 10, 2}, {-82, 14, 3}, {-56, 18, 5}, {-24, 20, 7}}) {
            g.fillRect(cx - m[2] / 2, cy + m[0], m[2], m[1]);
        }
        centered(g, "Drop a road photo or video here", Theme.font(Font.BOLD, 20), Theme.TEXT, cy + 44);
        centered(g, "or use the buttons above. Demo works without any file.", Theme.font(Font.PLAIN, 14), Theme.MUTED, cy + 70);
    }

    private void centered(Graphics2D g, String text, Font font, Color color, int y) {
        g.setFont(font);
        g.setColor(color);
        g.drawString(text, (getWidth() - g.getFontMetrics().stringWidth(text)) / 2, y);
    }
}
