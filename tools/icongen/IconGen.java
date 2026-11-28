/*
 *  Generate the launcher icon resources from the source artwork.
 *
 *  Source: tools/icongen/source/app-icon.png (840x842)
 *
 *  Why the artwork has to be split
 *  -------------------------------
 *  An Android adaptive icon lives on a 108dp canvas.  The launcher masks the
 *  middle 72dp of it and only guarantees the central 66dp, so anything drawn
 *  full bleed gets its top and bottom sliced away by the mask.  v1.4.7 put
 *  the whole artwork into the background layer, which is exactly why the
 *  headphone band and the bottom of the book were cut off on the phone.
 *
 *  So the artwork is separated into three layers:
 *      background -> a smooth purple gradient filling the whole 108dp canvas
 *      foreground -> the subject (headphones + note + book), scaled into the
 *                    safe area so that no launcher mask can crop it
 *      legacy PNG -> the original artwork with transparent rounded corners
 *
 *  The subject is found by chroma: the artwork background is always blue/violet
 *  (blue channel above red) while the subject is cream or gold (red above
 *  blue).  A smooth ramp between the two keeps the antialiased edges, and the
 *  edge colours are un-premultiplied against the reconstructed background so
 *  that no violet fringe is left on the cut out.
 *
 *  Usage: java -Djava.awt.headless=true IconGen.java <res-dir> [source-png] [debug-dir]
 */

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.ArrayDeque;
import javax.imageio.ImageIO;

public class IconGen {

    /** legacy launcher icon sizes */
    private static final int[] DENSITIES = {48, 72, 96, 144, 192};
    private static final String[] DENSITY_NAMES = {"mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi"};

    /** adaptive icon canvas: 108dp rendered at 4x */
    private static final int ADAPTIVE = 432;
    /** number of terms of the bicubic surface that models the backdrop */
    private static final int BASIS = 10;
    /** visible area of the canvas: 72dp -> 288px, centred */
    private static final int VISIBLE = 288;
    /**
     * The 66dp safe zone of the 108dp canvas, in canvas pixels: the side of
     * the square and the radius of the circle inscribed into it.  A round
     * launcher mask shows exactly that circle, so the subject has to fit in
     * it to stay complete under every mask.
     */
    private static final int SAFE = 264;
    private static final int SAFE_RADIUS = 132;

    public static void main(String[] args) throws IOException {
        if (args.length < 1) {
            System.out.println("usage: IconGen <res-dir> [source-png] [debug-dir]");
            System.exit(1);
        }
        File resDir = new File(args[0]);
        File src = new File(args.length > 1 ? args[1] : "tools/icongen/source/app-icon.png");
        File dbg = new File(args.length > 2 ? args[2] : "tools/icongen/preview");

        BufferedImage original = ImageIO.read(src);
        if (original == null) {
            throw new IOException("cannot read source image: " + src.getAbsolutePath());
        }
        BufferedImage art = centerSquare(original);
        final int W = art.getWidth();
        final int H = art.getHeight();
        System.out.println("source: " + W + "x" + H);

        int radius = detectCornerRadius(art);
        System.out.println("corner radius: " + radius + "px");

        // the artwork is a rounded square, so the outside corners are page white
        BufferedImage rounded = applyRoundedMask(art, radius);

        // ---- 1. separate subject from background -----------------------------
        boolean[] page = pageMask(art, W, H);
        float[] subject = subjectAlpha(art, page, W, H);
        closeHoles(subject, W, H);
        double[][] fit = fitBackground(art, subject, page, W, H);

        // the background layer is the fitted surface, so it is perfectly smooth
        // and carries no ghost of the subject
        BufferedImage bgLayer = surface(fit, W, H);
        BufferedImage subjectLayer = cutOut(art, subject, bgLayer, W, H);

        int[] bbox = subjectBounds(subject, 0.5f, W, H);
        System.out.println("subject bbox: x " + bbox[0] + ".." + bbox[2]
                + "  y " + bbox[1] + ".." + bbox[3]
                + "  (" + (bbox[2] - bbox[0]) + "x" + (bbox[3] - bbox[1]) + ")");

        // ---- 2. debug dumps --------------------------------------------------
        if (dbg.exists() || dbg.mkdirs()) {
            ImageIO.write(maskToImage(subject, W, H), "png", new File(dbg, "dbg_subject_mask.png"));
            ImageIO.write(subjectLayer, "png", new File(dbg, "dbg_subject.png"));
            ImageIO.write(bgLayer, "png", new File(dbg, "dbg_background.png"));
        }

        // ---- 3. legacy launcher icons ----------------------------------------
        for (int i = 0; i < DENSITIES.length; i++) {
            BufferedImage out = downscale(rounded, DENSITIES[i]);
            File dir = new File(resDir, "mipmap-" + DENSITY_NAMES[i]);
            if (!dir.exists() && !dir.mkdirs()) {
                throw new IOException("cannot create " + dir);
            }
            File png = new File(dir, "ic_launcher.png");
            ImageIO.write(out, "png", png);
            System.out.println("  " + dir.getName() + "/ic_launcher.png  " + DENSITIES[i] + "px");
        }

        // ---- 4. adaptive icon layers ----------------------------------------
        File dd = new File(resDir, "drawable-nodpi");
        if (!dd.exists() && !dd.mkdirs()) {
            throw new IOException("cannot create " + dd);
        }

        BufferedImage bg = downscale(bgLayer, ADAPTIVE);
        ImageIO.write(bg, "png", new File(dd, "ic_launcher_bg.png"));
        System.out.println("  drawable-nodpi/ic_launcher_bg.png  (" + ADAPTIVE + "x" + ADAPTIVE + ")");

        BufferedImage fg = composeForeground(subjectLayer, bbox, W, H);
        ImageIO.write(fg, "png", new File(dd, "ic_launcher_fg.png"));
        System.out.println("  drawable-nodpi/ic_launcher_fg.png  (" + ADAPTIVE + "x" + ADAPTIVE + ")");

        BufferedImage mono = silhouette(subjectLayer, bbox, W, H);
        ImageIO.write(mono, "png", new File(dd, "ic_launcher_mono.png"));
        System.out.println("  drawable-nodpi/ic_launcher_mono.png  (" + ADAPTIVE + "x" + ADAPTIVE + ")");

        // ---- 5. previews -----------------------------------------------------
        if (dbg.exists() || dbg.mkdirs()) {
            writePreview(dbg, bg, fg);
        }
    }

    // ------------------------------------------------------------------ masks

    /**
     * The page white around the artwork: a thin frame plus the four rounded
     * corners.  It is found by flooding from the image border over neutral
     * light pixels, which never reaches the cream artwork because the cream
     * is warm (red above blue).  The result is dilated a little so the
     * antialiased boundary of the artwork is not mistaken for the subject.
     */
    private static boolean[] pageMask(BufferedImage img, int w, int h) {
        boolean[] page = new boolean[w * h];
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        for (int x = 0; x < w; x++) {
            enqueue(page, queue, img, x, 0, w, h);
            enqueue(page, queue, img, x, h - 1, w, h);
        }
        for (int y = 0; y < h; y++) {
            enqueue(page, queue, img, 0, y, w, h);
            enqueue(page, queue, img, w - 1, y, w, h);
        }
        int[] dx = {1, -1, 0, 0};
        int[] dy = {0, 0, 1, -1};
        while (!queue.isEmpty()) {
            int i = queue.poll();
            int x = i % w;
            int y = i / w;
            for (int k = 0; k < 4; k++) {
                int nx = x + dx[k];
                int ny = y + dy[k];
                if (nx < 0 || ny < 0 || nx >= w || ny >= h) {
                    continue;
                }
                int j = ny * w + nx;
                if (page[j] || !isPageLike(img.getRGB(nx, ny))) {
                    continue;
                }
                page[j] = true;
                queue.add(j);
            }
        }
        return dilate(page, w, h, 3);
    }

    private static void enqueue(boolean[] page, ArrayDeque<Integer> queue,
                                BufferedImage img, int x, int y, int w, int h) {
        int i = y * w + x;
        if (page[i] || !isPageLike(img.getRGB(x, y))) {
            return;
        }
        page[i] = true;
        queue.add(i);
    }

    /** neutral and light: page white, never the warm cream of the artwork */
    private static boolean isPageLike(int argb) {
        int r = (argb >> 16) & 0xFF;
        int g = (argb >> 8) & 0xFF;
        int b = argb & 0xFF;
        return Math.abs(r - g) <= 5 && Math.abs(g - b) <= 5 && r >= 190;
    }

    private static boolean[] dilate(boolean[] src, int w, int h, int radius) {
        boolean[] out = src.clone();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (src[y * w + x]) {
                    continue;
                }
                boolean hit = false;
                for (int dy = -radius; dy <= radius && !hit; dy++) {
                    for (int dx = -radius; dx <= radius; dx++) {
                        int nx = x + dx;
                        int ny = y + dy;
                        if (nx < 0 || ny < 0 || nx >= w || ny >= h) {
                            continue;
                        }
                        if (src[ny * w + nx]) {
                            hit = true;
                            break;
                        }
                    }
                }
                out[y * w + x] = hit;
            }
        }
        return out;
    }

    /**
     * Subject opacity per pixel.  The artwork background is blue/violet, the
     * subject is cream (red above blue) or gold.  The transition band sits at
     * the real 50% blend of the two, so the cut out keeps a soft edge.
     */
    private static float[] subjectAlpha(BufferedImage img, boolean[] page, int w, int h) {
        float[] a = new float[w * h];
        final int guard = 4;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                if (page[i] || x < guard || y < guard || x >= w - guard || y >= h - guard) {
                    a[i] = 0f;
                    continue;
                }
                int p = img.getRGB(x, y);
                int r = (p >> 16) & 0xFF;
                int b = p & 0xFF;
                int diff = r - b;
                float v;
                if (diff >= -4) {
                    v = 1f;
                } else if (diff <= -40) {
                    v = 0f;
                } else {
                    v = (diff + 40f) / 36f;
                }
                a[i] = v;
            }
        }
        return a;
    }

    /** fills one pixel holes that sit completely inside the subject */
    private static void closeHoles(float[] a, int w, int h) {
        boolean[] patch = new boolean[a.length];
        for (int y = 1; y < h - 1; y++) {
            for (int x = 1; x < w - 1; x++) {
                int i = y * w + x;
                if (a[i] > 0.5f) {
                    continue;
                }
                int solid = 0;
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        if (a[(y + dy) * w + (x + dx)] > 0.5f) {
                            solid++;
                        }
                    }
                }
                if (solid >= 7) {
                    patch[i] = true;
                }
            }
        }
        for (int i = 0; i < patch.length; i++) {
            if (patch[i]) {
                a[i] = 1f;
            }
        }
    }

    /**
     * Least squares fit of a bicubic surface over the clean background pixels.
     * Returns {red, green, blue}, each as the ten coefficients of the basis
     * {1, u, v, u2, v2, uv, u3, u2v, uv2, v3}.
     *
     * The surface reproduces the backdrop of the artwork including its radial
     * glow, so the background layer can simply be the evaluated surface: no
     * patching, no ghost of the subject.
     */
    private static double[][] fitBackground(BufferedImage img, float[] subject, boolean[] page, int w, int h) {
        boolean[] shadow = new boolean[w * h];
        double[][] fit = new double[3][];
        for (int pass = 0; pass < 2; pass++) {
            for (int ch = 0; ch < 3; ch++) {
                double[][] normal = new double[BASIS][BASIS + 1];
                for (int y = 0; y < h; y++) {
                    for (int x = 0; x < w; x++) {
                        int i = y * w + x;
                        if (subject[i] > 0.02f || shadow[i] || page[i]) {
                            continue;
                        }
                        int p = img.getRGB(x, y);
                        double[] f = basis(x, y, w, h);
                        double v = channel(p, ch);
                        for (int j = 0; j < BASIS; j++) {
                            normal[j][BASIS] += f[j] * v;
                            for (int k = 0; k < BASIS; k++) {
                                normal[j][k] += f[j] * f[k];
                            }
                        }
                    }
                }
                fit[ch] = solve(normal);
            }
            if (pass == 0) {
                for (int y = 0; y < h; y++) {
                    for (int x = 0; x < w; x++) {
                        int i = y * w + x;
                        if (subject[i] > 0.02f || page[i]) {
                            continue;
                        }
                        int p = img.getRGB(x, y);
                        double[] f = basis(x, y, w, h);
                        double lum = 0;
                        for (int ch = 0; ch < 3; ch++) {
                            lum += channel(p, ch) - dot(fit[ch], f);
                        }
                        if (lum / 3.0 < -12.0) {
                            shadow[i] = true;
                        }
                    }
                }
            }
        }
        return fit;
    }

    /** the fitted surface rendered over the whole canvas */
    private static BufferedImage surface(double[][] fit, int w, int h) {
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                double[] f = basis(x, y, w, h);
                int r = (int) Math.round(clamp(dot(fit[0], f), 0, 255));
                int g = (int) Math.round(clamp(dot(fit[1], f), 0, 255));
                int b = (int) Math.round(clamp(dot(fit[2], f), 0, 255));
                out.setRGB(x, y, 0xFF000000 | (r << 16) | (g << 8) | b);
            }
        }
        return out;
    }

    private static double channel(int argb, int ch) {
        if (ch == 0) {
            return (argb >> 16) & 0xFF;
        }
        if (ch == 1) {
            return (argb >> 8) & 0xFF;
        }
        return argb & 0xFF;
    }

    private static double[] basis(int x, int y, int w, int h) {
        double u = (x + 0.5) / w * 2.0 - 1.0;
        double v = (y + 0.5) / h * 2.0 - 1.0;
        double u2 = u * u;
        double v2 = v * v;
        return new double[]{1.0, u, v, u2, v2, u * v, u2 * u, u2 * v, u * v2, v2 * v};
    }

    private static double dot(double[] c, double[] f) {
        double s = 0;
        for (int i = 0; i < c.length; i++) {
            s += c[i] * f[i];
        }
        return s;
    }

    /** gaussian elimination on a system, the right hand side sits in the last column */
    private static double[] solve(double[][] normal) {
        double[][] a = new double[BASIS][BASIS + 1];
        for (int i = 0; i < BASIS; i++) {
            System.arraycopy(normal[i], 0, a[i], 0, BASIS + 1);
        }
        for (int col = 0; col < BASIS; col++) {
            int pivot = col;
            for (int row = col + 1; row < BASIS; row++) {
                if (Math.abs(a[row][col]) > Math.abs(a[pivot][col])) {
                    pivot = row;
                }
            }
            double[] tmp = a[col];
            a[col] = a[pivot];
            a[pivot] = tmp;
            double d = a[col][col];
            if (Math.abs(d) < 1e-9) {
                d = 1e-9;
            }
            for (int k = col; k <= BASIS; k++) {
                a[col][k] /= d;
            }
            for (int row = 0; row < BASIS; row++) {
                if (row == col) {
                    continue;
                }
                double f = a[row][col];
                if (f == 0) {
                    continue;
                }
                for (int k = col; k <= BASIS; k++) {
                    a[row][k] -= f * a[col][k];
                }
            }
        }
        double[] out = new double[BASIS];
        for (int i = 0; i < BASIS; i++) {
            out[i] = a[i][BASIS];
        }
        return out;
    }
    /**
     * The foreground layer: the subject with its edges un-premultiplied against
     * the reconstructed backdrop, so the cut out has no violet fringe.
     */
    private static BufferedImage cutOut(BufferedImage img, float[] subject, BufferedImage bg, int w, int h) {
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                float a = subject[i];
                if (a <= 0.0f) {
                    continue;
                }
                int p = img.getRGB(x, y);
                int q = bg.getRGB(x, y);
                double r = (p >> 16) & 0xFF;
                double g = (p >> 8) & 0xFF;
                double b = p & 0xFF;
                if (a < 0.999f) {
                    r = (r - ((q >> 16) & 0xFF) * (1 - a)) / a;
                    g = (g - ((q >> 8) & 0xFF) * (1 - a)) / a;
                    b = (b - (q & 0xFF) * (1 - a)) / a;
                }
                int cr = (int) Math.round(clamp(r, 0, 255));
                int cg = (int) Math.round(clamp(g, 0, 255));
                int cb = (int) Math.round(clamp(b, 0, 255));
                int ca = (int) Math.round(clamp(a) * 255);
                out.setRGB(x, y, (ca << 24) | (cr << 16) | (cg << 8) | cb);
            }
        }
        return out;
    }

    /** white silhouette of the subject, used for themed icons */
    private static BufferedImage silhouette(BufferedImage subjectLayer, int[] bbox, int w, int h) {
        BufferedImage scaled = scaleSubject(subjectLayer, bbox, w, h);
        BufferedImage out = new BufferedImage(ADAPTIVE, ADAPTIVE, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_ALPHA_INTERPOLATION, RenderingHints.VALUE_ALPHA_INTERPOLATION_QUALITY);
        g.drawImage(scaled, 0, 0, null);
        g.dispose();
        for (int y = 0; y < ADAPTIVE; y++) {
            for (int x = 0; x < ADAPTIVE; x++) {
                int p = out.getRGB(x, y);
                int a = (p >>> 24) & 0xFF;
                out.setRGB(x, y, (a << 24) | 0xFFFFFF);
            }
        }
        return out;
    }

    // --------------------------------------------------------------- geometry

    /** subject scaled into the safe area and centred on the adaptive canvas */
    private static BufferedImage composeForeground(BufferedImage subjectLayer, int[] bbox, int w, int h) {
        BufferedImage scaled = scaleSubject(subjectLayer, bbox, w, h);
        BufferedImage out = new BufferedImage(ADAPTIVE, ADAPTIVE, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_ALPHA_INTERPOLATION, RenderingHints.VALUE_ALPHA_INTERPOLATION_QUALITY);
        g.drawImage(scaled, 0, 0, null);
        g.dispose();
        return out;
    }

    /**
     * Subject scaled into the safe area and centred on the adaptive canvas.
     *
     * The scale is picked so that the subject fits into the safe circle: the
     * book flares out at the bottom and its page tips reach further out than
     * the bounding box suggests, so the radius is measured on the pixels
     * themselves.  Otherwise a round launcher mask shaves those tips off.
     */
    private static BufferedImage scaleSubject(BufferedImage subjectLayer, int[] bbox, int w, int h) {
        int bw = bbox[2] - bbox[0];
        int bh = bbox[3] - bbox[1];
        double radius = subjectRadius(subjectLayer, bbox, w, h);
        double s = Math.min(SAFE_RADIUS / radius,
                Math.min((double) SAFE / bw, (double) SAFE / bh));
        int dw = (int) Math.round(bw * s);
        int dh = (int) Math.round(bh * s);
        int ox = (ADAPTIVE - dw) / 2;
        int oy = (ADAPTIVE - dh) / 2;
        System.out.println("  subject radius " + Math.round(radius) + "px -> scale "
                + String.format("%.4f", s) + ", size " + dw + "x" + dh + "px ("
                + Math.round(dw / 4.0) + "x" + Math.round(dh / 4.0) + "dp)");
        BufferedImage out = new BufferedImage(ADAPTIVE, ADAPTIVE, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_ALPHA_INTERPOLATION, RenderingHints.VALUE_ALPHA_INTERPOLATION_QUALITY);
        // the source rectangle must be the bounding box, not the canvas corner:
        // cropping at the canvas edge would cut the right cup and the book off
        g.drawImage(subjectLayer, ox, oy, ox + dw, oy + dh,
                bbox[0], bbox[1], bbox[2], bbox[3], null);
        g.dispose();
        return out;
    }

    /** largest distance from the centre of the bounding box to a subject pixel */
    private static double subjectRadius(BufferedImage subjectLayer, int[] bbox, int w, int h) {
        double cx = (bbox[0] + bbox[2]) / 2.0;
        double cy = (bbox[1] + bbox[3]) / 2.0;
        double max = 0;
        for (int y = bbox[1]; y < bbox[3]; y++) {
            for (int x = bbox[0]; x < bbox[2]; x++) {
                if (((subjectLayer.getRGB(x, y) >>> 24) & 0xFF) < 128) {
                    continue;
                }
                double dx = x - cx;
                double dy = y - cy;
                double d = Math.sqrt(dx * dx + dy * dy);
                if (d > max) {
                    max = d;
                }
            }
        }
        return max == 0 ? 1 : max;
    }

    private static int[] subjectBounds(float[] a, float threshold, int w, int h) {
        int minX = w;
        int minY = h;
        int maxX = -1;
        int maxY = -1;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (a[y * w + x] >= threshold) {
                    minX = Math.min(minX, x);
                    minY = Math.min(minY, y);
                    maxX = Math.max(maxX, x);
                    maxY = Math.max(maxY, y);
                }
            }
        }
        if (maxX < 0) {
            return new int[]{0, 0, w, h};
        }
        return new int[]{minX, minY, maxX + 1, maxY + 1};
    }

    // ---------------------------------------------------------------- previews

    private static void writePreview(File dir, BufferedImage bg, BufferedImage fg) throws IOException {
        BufferedImage full = new BufferedImage(ADAPTIVE, ADAPTIVE, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = full.createGraphics();
        g.drawImage(bg, 0, 0, null);
        g.drawImage(fg, 0, 0, null);
        g.dispose();
        ImageIO.write(full, "png", new File(dir, "adaptive_layers.png"));

        int off = (ADAPTIVE - VISIBLE) / 2;
        ImageIO.write(masked(full, off, off, VISIBLE, true), "png", new File(dir, "adaptive_mask_circle.png"));
        ImageIO.write(masked(full, off, off, VISIBLE, false), "png", new File(dir, "adaptive_mask_squircle.png"));
    }

    /** applies a launcher mask to the composed layers */
    private static BufferedImage masked(BufferedImage src, int x, int y, int size, boolean circle) {
        BufferedImage out = new BufferedImage(ADAPTIVE, ADAPTIVE, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        java.awt.Shape clip = circle
                ? new java.awt.geom.Ellipse2D.Float(x, y, size, size)
                : new java.awt.geom.RoundRectangle2D.Float(x, y, size, size, size * 0.42f, size * 0.42f);
        g.setClip(clip);
        g.drawImage(src, 0, 0, null);
        g.dispose();
        return out;
    }

    // ------------------------------------------------------------------ utils

    private static BufferedImage maskToImage(float[] a, int w, int h) {
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int v = (int) Math.round(clamp(a[y * w + x]) * 255);
                out.setRGB(x, y, (v << 16) | (v << 8) | v);
            }
        }
        return out;
    }
    private static int clampInt(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static float clamp(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    private static double clamp(double v, double lo, double hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    /** center crop to a square */
    private static BufferedImage centerSquare(BufferedImage src) {
        int w = src.getWidth();
        int h = src.getHeight();
        int side = Math.min(w, h);
        int x = (w - side) / 2;
        int y = (h - side) / 2;
        BufferedImage out = new BufferedImage(side, side, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.drawImage(src, -x, -y, null);
        g.dispose();
        return out;
    }

    /**
     * The artwork fills the whole canvas with a rounded square, so the corner
     * radius can be read off the 45 degree diagonal: the first coloured pixel
     * sits at (r - r/sqrt2) = 0.29289 r from the corner.
     */
    private static int detectCornerRadius(BufferedImage img) {
        int limit = Math.min(img.getWidth(), img.getHeight());
        for (int d = 0; d < limit; d++) {
            if (isColoured(img.getRGB(d, d))) {
                int r = (int) Math.round(d / 0.29289);
                return clampInt(r, 8, limit / 2);
            }
        }
        return Math.max(8, limit / 6);
    }

    /** true when the pixel is clearly not the white outside area */
    private static boolean isColoured(int rgb) {
        int a = (rgb >>> 24) & 0xFF;
        if (a < 250) {
            return true;
        }
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        int max = Math.max(r, Math.max(g, b));
        int min = Math.min(r, Math.min(g, b));
        if (max == 0) {
            return false;
        }
        float sat = (float) (max - min) / (float) max;
        return sat > 0.10f || min < 225;
    }

    /**
     * Keep everything inside the rounded square, fade the last pixel so the
     * edge does not look chewed up.
     */
    private static BufferedImage applyRoundedMask(BufferedImage src, int radius) {
        int w = src.getWidth();
        int h = src.getHeight();
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        double r = radius;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                double dx = 0;
                double dy = 0;
                if (x < r) {
                    dx = r - x;
                } else if (x > w - 1 - r) {
                    dx = x - (w - 1 - r);
                }
                if (y < r) {
                    dy = r - y;
                } else if (y > h - 1 - r) {
                    dy = y - (h - 1 - r);
                }

                int argb = src.getRGB(x, y);
                if (dx <= 0 || dy <= 0) {
                    out.setRGB(x, y, argb);
                    continue;
                }
                double dist = Math.sqrt(dx * dx + dy * dy);
                double edge = r - dist;
                int alpha = (argb >>> 24) & 0xFF;
                if (edge >= 1.0) {
                    out.setRGB(x, y, argb);
                } else if (edge <= 0.0) {
                    out.setRGB(x, y, 0);
                } else {
                    int na = (int) Math.round(alpha * edge);
                    out.setRGB(x, y, (na << 24) | (argb & 0x00FFFFFF));
                }
            }
        }
        return out;
    }

    /** halve repeatedly (box average keeps the small sizes clean), then one smooth resize */
    private static BufferedImage downscale(BufferedImage src, int target) {
        BufferedImage cur = src;
        while (cur.getWidth() / 2 >= target && cur.getHeight() / 2 >= target) {
            cur = halve(cur);
        }
        if (cur.getWidth() == target && cur.getHeight() == target) {
            return cur;
        }
        return resize(cur, target);
    }

    private static BufferedImage halve(BufferedImage src) {
        int w = src.getWidth() / 2;
        int h = src.getHeight() / 2;
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int a = 0;
                int r = 0;
                int g = 0;
                int b = 0;
                for (int dy = 0; dy < 2; dy++) {
                    for (int dx = 0; dx < 2; dx++) {
                        int p = src.getRGB(x * 2 + dx, y * 2 + dy);
                        a += (p >>> 24) & 0xFF;
                        r += (p >> 16) & 0xFF;
                        g += (p >> 8) & 0xFF;
                        b += p & 0xFF;
                    }
                }
                out.setRGB(x, y, ((a / 4) << 24) | ((r / 4) << 16) | ((g / 4) << 8) | (b / 4));
            }
        }
        return out;
    }

    private static BufferedImage resize(BufferedImage src, int size) {
        BufferedImage out = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_ALPHA_INTERPOLATION, RenderingHints.VALUE_ALPHA_INTERPOLATION_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.drawImage(src, 0, 0, size, size, null);
        g.dispose();
        return out;
    }
}
