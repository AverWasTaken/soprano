/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Locale;

/** A cutaway of the selected course before a player is simulated. */
final class RoutePreview extends JPanel {
    private record Tile(double across,double depth,double height,Material material,double rx,double rz) {}
    private final ArrayList<Tile> tiles = new ArrayList<>();
    private final Path2D.Double route = new Path2D.Double();
    private double cos, sin;
    private String description = "";

    RoutePreview() {
        setPreferredSize(new Dimension(460,172));
        setBackground(new Color(0x123449));
        setToolTipText("Suggested route from the orange start to the green finish. Roofs are hidden.");
    }

    void change(Episode episode, String kit) {
        Guide path = episode.guide;
        int end = path.last();
        description = String.format(Locale.ROOT, "%.1f blocks   ·   %s", path.length(), kit);
        getAccessibleContext().setAccessibleDescription(description);
        // Face along the overall route, with enough tilt to see adjacent lanes.
        double angle = Math.atan2(path.z(end)-path.z(0), path.x(end)-path.x(0)) + .34;
        cos = Math.cos(angle);
        sin = Math.sin(angle);
        tiles.clear();
        route.reset();
        for (int i=0; i<=end; i++) {
            double u = across(path.x(i), path.z(i));
            double v = .48*depth(path.x(i), path.z(i)) - .88*path.y(i);
            if (i==0) route.moveTo(u,v);
            else route.lineTo(u,v);
        }
        // Show the uppermost floor at or below the nearest route point.
        // No client data or graphics resources are loaded by the launcher.
        GridWorld world = episode.course.world;
        var boxes = new baritone.pathing.sim.BoxList();
        for (int x=-18; x<22; x++) for (int z=-5; z<40; z++) {
            double closest = 6.26, y = Double.NaN;
            for (int i=0; i<=end; i++) {
                double dx=x+.5-path.x(i), dz=z+.5-path.z(i);
                double d=dx*dx+dz*dz;
                if (d<closest) {
                    closest=d;
                    y=path.y(i);
                }
            }
            if (!Double.isFinite(y)) continue;
            int top=(int)Math.floor(y-1e-5);
            for (int h=top; h>=top-2; h--) {
                Material m=world.at(x,h,z);
                if (m==Material.AIR || m==Material.UNKNOWN) continue;
                if (m.thin()) {
                    boxes.clear();
                    world.boxes(x,h,z,boxes);
                    for (int i=0;i<boxes.size();i++) {
                        double px=(boxes.get(i,0)+boxes.get(i,3))*.5, pz=(boxes.get(i,2)+boxes.get(i,5))*.5;
                        tiles.add(new Tile(across(px,pz),depth(px,pz),boxes.get(i,4),m,
                                boxes.get(i,3)-px,boxes.get(i,5)-pz));
                    }
                } else {
                    double height=Math.min(y,h+1);
                    tiles.add(new Tile(across(x+.5,z+.5),depth(x+.5,z+.5),height,m,.5,.5));
                }
                break;
            }
        }
        tiles.sort(Comparator.comparingDouble(Tile::depth));
        repaint();
    }

    private double across(double x, double z) { return x*cos+z*sin; }
    private double depth(double x, double z) { return z*cos-x*sin; }

    static Color shade(Material m) {
        return new Color(switch (m) {
            case ICE, PACKED_ICE -> 0x7aceee;
            case BLUE_ICE, WATER -> 0x548ced;
            case FENCE -> 0xf4bb80;
            case WALL -> 0xa5acb6;
            case PANE -> 0x80e6eb;
            case SLIME -> 0x76ce80;
            case HONEY -> 0xeaae44;
            case SOUL_SOIL, SOUL_SAND -> 0xb99783;
            case LAVA -> 0xfa7843;
            default -> 0x648da2;
        });
    }

    @Override protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        if (route.getCurrentPoint()==null) return;
        Graphics2D g=(Graphics2D)graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            int w=getWidth(), h=getHeight();
            g.setFont(new Font(Font.SANS_SERIF,Font.BOLD,18));
            g.setColor(Color.WHITE);
            g.drawString("Cadence-1",17,28);
            g.setColor(new Color(0xbce3e5));
            g.setFont(new Font(Font.SANS_SERIF,Font.PLAIN,13));
            g.drawString(description,w-17-g.getFontMetrics().stringWidth(description),27);
            Rectangle2D bounds=route.getBounds2D();
            for (Tile t:tiles) bounds.add(t.across, .48*t.depth-.88*t.height);
            double scale=Math.min((w-32)/(bounds.getWidth()+2), (h-48)/(bounds.getHeight()+1.9));
            if (scale<=0) return;
            g.translate(w/2.,h/2.+16);
            g.scale(scale,scale);
            g.translate(-bounds.getCenterX(),-bounds.getCenterY());
            Path2D.Double face=new Path2D.Double();

            g.setStroke(new BasicStroke((float)(.7/scale)));
            for (Tile t:tiles) {
                face.reset();
                face.moveTo(across(-t.rx,-t.rz),.48*depth(-t.rx,-t.rz));
                face.lineTo(across(t.rx,-t.rz),.48*depth(t.rx,-t.rz));
                face.lineTo(across(t.rx,t.rz),.48*depth(t.rx,t.rz));
                face.lineTo(across(-t.rx,t.rz),.48*depth(-t.rx,t.rz));
                face.closePath();
                double y=.48*t.depth-.88*t.height;
                Color color=shade(t.material);
                double thickness=t.material.thin()?1.04:.28;
                g.translate(t.across,y+thickness);
                g.setColor(color.darker().darker());
                g.fill(face);
                if (t.material.thin()) {
                    g.setColor(color.darker());
                    for (double v=thickness;v>0;v-=.04) {
                        g.translate(0,-v);
                        g.fill(face);
                        g.translate(0,v);
                    }
                }
                g.translate(0,-thickness);
                g.setColor(color);
                g.fill(face);
                g.setColor(getBackground());
                g.draw(face);
                g.translate(-t.across,-y);
            }
            g.setStroke(tiles.stream().anyMatch(t->t.material.thin())
                    ? new BasicStroke((float)(1.65/scale),BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND,
                    0,new float[]{(float)(4/scale),(float)(4/scale)},0)
                    : new BasicStroke((float)(2.5/scale),BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
            g.setColor(new Color(0xffefe0));
            g.draw(route);
            double[] point=new double[2];
            route.getPathIterator(null).currentSegment(point);
            dot(g,point[0],point[1],scale,new Color(0xff9248));
            dot(g,route.getCurrentPoint().getX(),route.getCurrentPoint().getY(),scale,new Color(0x59f5c4));
        } finally {
            g.dispose();
        }
    }

    private void dot(Graphics2D g, double x, double y, double scale, Color color) {
        double r=5/scale;
        var circle=new java.awt.geom.Ellipse2D.Double(x-r,y-r,2*r,2*r);
        g.setColor(getBackground());
        g.draw(circle);
        g.setColor(color);
        g.fill(circle);
    }
}
