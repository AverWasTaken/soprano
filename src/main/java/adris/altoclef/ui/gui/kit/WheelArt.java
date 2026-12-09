package adris.altoclef.ui.gui.kit;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RadialGradientPaint;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Arc2D;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;

// the radial wheel's shapes, baked once per size into white masks with coverage in alpha, for canvas.image to tint.
// java2d does the anti aliasing, so the wedges come out as clean as the icons. nothing in here changes per frame: a new
// size is a new WheelArt (the screen keeps the last one and only rebuilds when the scale moves)
public final class WheelArt {

    // one baked picture and where its top left sits relative to the wheel's centre, in device px
    public static final class Mask {
        public final PixelImage image;
        public final int x;
        public final int y;

        Mask(PixelImage image, int x, int y) {
            this.image = image;
            this.x = x;
            this.y = y;
        }
    }

    public final float scale;
    // per slice: the glass body, its hairline, and the soft halo outside it (the hover glow, and the shadow under it)
    public final Mask[] fill = new Mask[WheelMath.SLICES];
    public final Mask[] edge = new Mask[WheelMath.SLICES];
    public final Mask[] halo = new Mask[WheelMath.SLICES];
    public final Mask hub;
    public final Mask hubRing;
    public final Mask hubShine;
    public final Mask hubShadow;

    public WheelArt(float scale) {
        this.scale = scale;
        float outer = WheelMath.OUTER * scale;
        float inner = WheelMath.INNER * scale;
        float corner = 6f * scale;
        float gap = Math.max(2f, 4f * scale);
        float hairline = Math.max(1f, 1.25f * scale);
        float glow = Math.max(4f, 11f * scale);
        for (int i = 0; i < WheelMath.SLICES; i++) {
            Area wedge = rounded(wedge(i, outer, inner, gap), corner);
            fill[i] = bake(wedge, 2, g -> g.fill(wedge));
            Shape outline = new BasicStroke(hairline, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND).createStrokedShape(wedge);
            edge[i] = bake(wedge, (int) Math.ceil(hairline) + 2, g -> g.fill(outline));
            halo[i] = bake(wedge, (int) Math.ceil(glow) + 2, g -> halo(g, wedge, glow));
        }
        float hubR = WheelMath.HUB * scale;
        Ellipse2D.Float hubShape = new Ellipse2D.Float(-hubR, -hubR, hubR * 2, hubR * 2);
        Area hubArea = new Area(hubShape);
        hub = bake(hubArea, 2, g -> g.fill(hubShape));
        Shape ring = new BasicStroke(hairline).createStrokedShape(hubShape);
        hubRing = bake(hubArea, (int) Math.ceil(hairline) + 2, g -> g.fill(ring));
        float inset = Math.max(1f, 1.5f * scale);
        Ellipse2D.Float shineShape = new Ellipse2D.Float(-hubR + inset, -hubR + inset, (hubR - inset) * 2, (hubR - inset) * 2);
        hubShine = bake(hubArea, 2, g -> {
            // a light from above: bright along the top rim, gone by the middle, like the hud glass's top line grown up
            g.setPaint(new GradientPaint(0, -hubR, new Color(255, 255, 255, 255), 0, -hubR * 0.15f, new Color(255, 255, 255, 0)));
            g.fill(shineShape);
        });
        float shadowR = hubR + 16f * scale;
        float drop = 5f * scale;
        Area shadowArea = new Area(new Ellipse2D.Float(-shadowR, -shadowR + drop, shadowR * 2, shadowR * 2));
        hubShadow = bake(shadowArea, 2, g -> {
            g.setPaint(new RadialGradientPaint(new Point2D.Float(0, drop), shadowR,
                    new float[]{0f, (hubR * 0.85f) / shadowR, 1f},
                    new Color[]{new Color(255, 255, 255, 255), new Color(255, 255, 255, 200), new Color(255, 255, 255, 0)}));
            g.fill(new Ellipse2D.Float(-shadowR, -shadowR + drop, shadowR * 2, shadowR * 2));
        });
    }

    // an annulus sector with straight, parallel sided gaps between neighbours (an angular gap would be a hairline at
    // the hub and a canyon at the rim)
    static Area wedge(int slice, float outer, float inner, float gap) {
        double half = WheelMath.SLICE_DEG / 2;
        // Arc2D counts degrees counter clockwise from three o'clock as seen on screen, the slices go clockwise
        double centreDeg = 90.0 - slice * WheelMath.SLICE_DEG;
        Area a = new Area(new Arc2D.Double(-outer, -outer, outer * 2, outer * 2, centreDeg - half - 1, WheelMath.SLICE_DEG + 2, Arc2D.PIE));
        a.subtract(new Area(new Ellipse2D.Double(-inner, -inner, inner * 2, inner * 2)));
        // cut a band down each boundary ray, which also trims the extra degree the pie was given
        for (int side = -1; side <= 1; side += 2) {
            double edgeDeg = Math.toRadians(-90.0 + slice * WheelMath.SLICE_DEG + side * half);
            Shape band = new BasicStroke(gap, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER)
                    .createStrokedShape(new Line2D.Double(0, 0, Math.cos(edgeDeg) * outer * 2, Math.sin(edgeDeg) * outer * 2));
            a.subtract(new Area(band));
            // anything left past the band on the far side belongs to the neighbour. in a frame turned so this ray is +x,
            // the slice sits at y < 0 for the clockwise edge and y > 0 for the other one
            AffineTransform t = AffineTransform.getRotateInstance(edgeDeg);
            Shape beyond = t.createTransformedShape(new Rectangle2D.Double(0, side > 0 ? 0 : -outer * 3, outer * 3, outer * 3));
            a.subtract(new Area(beyond));
        }
        return a;
    }

    // a morphological opening: shrink by r, grow back by r, and every convex corner comes back rounded
    static Area rounded(Area a, float r) {
        if (r <= 0.5f) {
            return a;
        }
        BasicStroke s = new BasicStroke(r * 2, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
        Area shrunk = new Area(a);
        shrunk.subtract(new Area(s.createStrokedShape(a)));
        if (shrunk.isEmpty()) {
            return a;
        }
        Area grown = new Area(shrunk);
        grown.add(new Area(s.createStrokedShape(shrunk)));
        return grown;
    }

    // stacked strokes, wide and faint to narrow and strong, only outside the shape: a cheap blur that reads as light
    private static void halo(Graphics2D g, Area shape, float width) {
        Rectangle2D b = shape.getBounds2D();
        Area outside = new Area(new Rectangle2D.Double(b.getX() - width * 2, b.getY() - width * 2, b.getWidth() + width * 4, b.getHeight() + width * 4));
        outside.subtract(shape);
        g.setClip(outside);
        int steps = 8;
        for (int k = steps; k >= 1; k--) {
            float w = width * 2f * k / steps;
            // each ring adds a little; the inner rings get drawn over by every wider one, so the falloff is smooth
            float a = 0.11f;
            g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, a));
            g.setStroke(new BasicStroke(w, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.setColor(Color.WHITE);
            g.draw(shape);
        }
        g.setClip(null);
        g.setComposite(AlphaComposite.SrcOver);
    }

    private interface Painter {
        void paint(Graphics2D g);
    }

    // bounds of the shape plus a margin, painted in white, copied into a PixelImage. coordinates are wheel centred
    private static Mask bake(Area bounds, int pad, Painter painter) {
        Rectangle2D b = bounds.getBounds2D();
        int x0 = (int) Math.floor(b.getMinX()) - pad;
        int y0 = (int) Math.floor(b.getMinY()) - pad;
        int x1 = (int) Math.ceil(b.getMaxX()) + pad;
        int y1 = (int) Math.ceil(b.getMaxY()) + pad;
        int w = Math.max(1, x1 - x0);
        int h = Math.max(1, y1 - y0);
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setColor(Color.WHITE);
            g.translate(-x0, -y0);
            painter.paint(g);
        } finally {
            g.dispose();
        }
        PixelImage out = new PixelImage(w, h).smooth();
        img.getRGB(0, 0, w, h, out.pixels(), 0, w);
        // the colour is white everywhere ink landed, but java2d leaves the untouched pixels as 0x00000000 and edge
        // pixels as some white with partial alpha. force the colour to white so a linear sampler never pulls in black
        int[] px = out.pixels();
        for (int i = 0; i < px.length; i++) {
            px[i] = (px[i] & 0xFF000000) | 0x00FFFFFF;
        }
        out.bump();
        return new Mask(out, x0, y0);
    }
}
