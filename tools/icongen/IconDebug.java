import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.io.File;

/** Debug render: each part in a distinct colour so the geometry is unambiguous. */
public class IconDebug {
    public static void main(String[] args) throws Exception {
        String out = args.length > 0 ? args[0] : "out";
        int size = 400;
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setColor(new Color(0x1F, 0x6F, 0xEB));
        g.fillRect(0, 0, size, size);

        double s = size / 108.0;
        Graphics2D g2 = (Graphics2D) g.create();
        g2.scale(s, s);

        // band in RED, cups in ORANGE, book in GREEN, note in YELLOW
        g2.setColor(Color.RED);
        g2.setStroke(new BasicStroke(5.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g2.draw(new Arc2D.Double(29, 32, 50, 50, 180, 180, Arc2D.OPEN));

        g2.setColor(Color.ORANGE);
        g2.setStroke(new BasicStroke(9f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g2.draw(new Line2D.Double(29, 54, 29, 70));
        g2.draw(new Line2D.Double(79, 54, 79, 70));

        Path2D left = new Path2D.Double();
        left.moveTo(53, 55.5);
        left.curveTo(48, 52.5, 42, 51.8, 37.5, 52.8);
        left.lineTo(37.5, 74);
        left.curveTo(42, 73, 48, 73.7, 53, 77);
        left.closePath();
        Path2D right = new Path2D.Double();
        right.moveTo(53, 55.5);
        right.curveTo(58, 52.5, 64, 51.8, 68.5, 52.8);
        right.lineTo(68.5, 74);
        right.curveTo(64, 73, 58, 73.7, 53, 77);
        right.closePath();
        g2.setColor(Color.GREEN);
        g2.fill(left);
        g2.fill(right);

        g2.setColor(Color.YELLOW);
        g2.setStroke(new BasicStroke(3.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g2.draw(new Line2D.Double(58.6, 48, 58.6, 37.5));
        Path2D flag = new Path2D.Double();
        flag.moveTo(58.6, 37.5);
        flag.curveTo(63.6, 39.2, 65, 42.5, 63.6, 45.8);
        g2.draw(flag);
        g2.fill(new Ellipse2D.Double(49.6, 44.2, 10, 7.6));
        g2.dispose();

        File dir = new File(out);
        dir.mkdirs();
        ImageIO.write(img, "png", new File(dir, "debug_parts.png"));
        System.out.println("written " + new File(dir, "debug_parts.png").getAbsolutePath());
    }
}
