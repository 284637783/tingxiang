/*
 *  Rebuild the launcher icon straight out of a built APK.
 *
 *  The launcher icon is made of three drawables inside the APK: a gradient
 *  background, the subject on transparent ground and a monochrome silhouette.
 *  This tool pulls them out of the APK, puts them back together and applies
 *  the two launcher masks (circle and rounded square), so the result is
 *  exactly what the phone is going to draw.
 *
 *  Usage: java -Djava.awt.headless=true VerifyFromApk.java <apk> <out-dir>
 */

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.InputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public class VerifyFromApk {

    /** the adaptive canvas: 108dp at 4x */
    private static final int CANVAS = 432;
    /** the visible window: 72dp at 4x */
    private static final int VISIBLE = 288;

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.out.println("usage: VerifyFromApk <apk> <out-dir>");
            System.exit(1);
        }
        File apk = new File(args[0]);
        File out = new File(args[1]);
        out.mkdirs();

        BufferedImage bg = null;
        BufferedImage fg = null;
        int bestColored = -1;
        try (ZipFile zf = new ZipFile(apk)) {
            java.util.Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                if (!e.getName().startsWith("res/") || !e.getName().endsWith(".png")) {
                    continue;
                }
                try (InputStream in = zf.getInputStream(e)) {
                    BufferedImage img = ImageIO.read(in);
                    if (img == null || img.getWidth() != CANVAS || img.getHeight() != CANVAS) {
                        continue;
                    }
                    if (!img.getColorModel().hasAlpha()) {
                        if (bg == null) {
                            bg = img;
                        }
                        continue;
                    }
                    // the foreground carries the cream and gold artwork while
                    // the monochrome layer is a plain white silhouette
                    int colored = 0;
                    for (int y = 0; y < CANVAS; y += 3) {
                        for (int x = 0; x < CANVAS; x += 3) {
                            int p = img.getRGB(x, y);
                            if (((p >>> 24) & 0xFF) <= 32) {
                                continue;
                            }
                            int r = (p >> 16) & 0xFF;
                            int g = (p >> 8) & 0xFF;
                            int b = p & 0xFF;
                            if (r < 235 || g < 235 || b < 235) {
                                colored++;
                            }
                        }
                    }
                    if (colored > bestColored) {
                        bestColored = colored;
                        fg = img;
                    }
                }
            }
        }
        if (bg == null || fg == null) {
            throw new IllegalStateException("icon layers not found in " + apk);
        }
        System.out.println("background " + bg.getWidth() + "x" + bg.getHeight()
                + ", foreground " + fg.getWidth() + "x" + fg.getHeight());

        BufferedImage layers = new BufferedImage(CANVAS, CANVAS, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = layers.createGraphics();
        g.drawImage(bg, 0, 0, null);
        g.drawImage(fg, 0, 0, null);
        g.dispose();

        write(out, "apk_icon_circle.png", mask(layers, true));
        write(out, "apk_icon_squircle.png", mask(layers, false));
        write(out, "apk_icon_layers.png", layers);
    }

    /** applies a launcher mask to the composed layers */
    private static BufferedImage mask(BufferedImage src, boolean circle) {
        int off = (CANVAS - VISIBLE) / 2;
        BufferedImage out = new BufferedImage(CANVAS, CANVAS, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        java.awt.Shape clip = circle
                ? new Ellipse2D.Float(off, off, VISIBLE, VISIBLE)
                : new RoundRectangle2D.Float(off, off, VISIBLE, VISIBLE, VISIBLE * 0.42f, VISIBLE * 0.42f);
        g.setClip(clip);
        g.drawImage(src, 0, 0, null);
        g.dispose();
        return out;
    }

    private static void write(File dir, String name, BufferedImage img) throws Exception {
        ImageIO.write(img, "png", new File(dir, name));
        System.out.println("written " + new File(dir, name).getAbsolutePath());
    }
}
