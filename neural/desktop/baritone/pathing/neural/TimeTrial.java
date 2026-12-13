/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import baritone.pathing.sim.BoxList;

import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.*;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

import static java.awt.event.KeyEvent.*;

/** Manual comparison in the desktop simulator. Only this panel receives movement input. */
final class TimeTrial extends JPanel {
    private record Point(double x, double z) {
        Point(Body b) { this(b.x,b.z); }
    }

    /** Prepare the comparison before the clock starts, even for the large actor.
     * Keep positions and replay data, so the model can be collected before play. */
    static final class Run {
        final Explorer.Trial trial;
        final String actor, comparison;
        final List<Point> ghost=new ArrayList<>(), trail=new ArrayList<>();
        final List<Double> progress=new ArrayList<>();
        final List<Keys> inputs=new ArrayList<>();
        final float heading;
        final int ghostResult;
        Episode player;

        Run(Path home, Explorer.Trial trial, String actor) throws IOException {
            this.trial=trial;
            this.actor=actor;
            int[] result={0};
            comparison=trial.record(home,actor,e->{
                ghost.add(new Point(e.body));
                progress.add(e.guide.progress());
                result[0]=e.code;
            });
            ghostResult=result[0];
            reset();
            Guide g=player.guide;
            heading=Frame.angle(g.x(1)-g.x(0),g.z(1)-g.z(0),0,1);
        }

        void reset() {
            player=trial.create();
            inputs.clear();
            trail.clear();
            trail.add(new Point(player.body));
            if (!trail.get(0).equals(ghost.get(0))) throw new IllegalStateException("Mismatched starts");
        }

        void step(Keys keys) {
            player.step(keys);
            inputs.add(keys);
            trail.add(new Point(player.body));
        }

        Path save(Path home) throws IOException {
            if (player.code==0) throw new IllegalStateException("Finish the trial before saving");
            Episode recorded=trial.create();
            String data=Lab.recordInputs(recorded,inputs,trial.seed(),trial.title(recorded));
            if (recorded.code!=player.code || recorded.body.y!=player.body.y
                    || !new Point(recorded.body).equals(new Point(player.body))) {
                throw new IOException("The replay did not reach the same finish");
            }
            return Explorer.save(home,null,data,comparison);
        }

        String result() {
            if (player.code!=Episode.SUCCESS) return switch(player.code) {
                case Episode.FALL -> "Fall";
                case Episode.TIMEOUT -> "Time limit or stall";
                default -> "Left the course";
            };
            if (ghostResult!=Episode.SUCCESS) return "You finished";
            int diff=player.ticks-(ghost.size()-1);
            return diff==0 ? "Tie" : String.format(Locale.ROOT,"You finished %.2f s %s",
                    Math.abs(diff)/20.0,diff<0 ? "ahead" : "behind");
        }
    }

    private static final Color BG=new Color(0x102b3d), INK=new Color(0xf4f7f6), DIM=new Color(0xadcad7),
            AMBER=new Color(0xffb15d), CYAN=new Color(0x75e4ff), GREEN=new Color(0x82fdb3);
    private static final int TOP=91, FOOT=82;
    private final HashSet<Integer> keys=new HashSet<>();
    private final Timer clock=new Timer(50,e->advance());
    private final Run run;
    private final List<Surface> map;
    private final Path home;
    private final JDialog dialog;
    private float yaw;
    private boolean paused, started, hints=true;
    private Path saved;

    static Path show(JFrame owner, Run run, Path home) {
        JDialog dialog=new JDialog(owner,"Cadence-1   /   "+run.trial.title(run.player),true);
        TimeTrial view=new TimeTrial(dialog,run,home);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.setContentPane(view);
        dialog.pack();
        dialog.setLocationRelativeTo(owner);
        dialog.addWindowListener(new WindowAdapter() {
            public void windowOpened(WindowEvent e) { view.requestFocusInWindow(); }
        });
        dialog.setVisible(true);
        return view.saved;
    }

    TimeTrial(JDialog dialog, Run run, Path home) {
        this.dialog=dialog;
        this.run=run;
        this.home=home;
        map=surfaces(run.player);
        yaw=run.heading;
        setBackground(BG);
        setPreferredSize(new Dimension(900,620));
        dialog.setMinimumSize(new Dimension(725,480));
        setFocusable(true);
        setFocusTraversalKeysEnabled(false);
        addKeyListener(new KeyAdapter() {
            public void keyPressed(KeyEvent e) { press(e.getKeyCode()); }
            public void keyReleased(KeyEvent e) { keys.remove(e.getKeyCode()); }
        });
        addFocusListener(new FocusAdapter() {
            public void focusLost(FocusEvent e) { suspendTrial(); }
        });
        MouseAdapter steer=new MouseAdapter() {
            public void mousePressed(MouseEvent e) { requestFocusInWindow(); aim(e.getX(),e.getY()); }
            public void mouseDragged(MouseEvent e) { aim(e.getX(),e.getY()); }
        };
        addMouseListener(steer);
        addMouseMotionListener(steer);
    }

    @Override public void removeNotify() {
        clock.stop();
        super.removeNotify();
    }

    private boolean parkour() { return run.trial.jumps()!=null; }

    private int centerY() {
        int height=getHeight()-TOP-FOOT;
        return TOP + (parkour() ? height*2/3 : height*3/5);
    }

    void aim(int x,int y) {
        double dx=x-getWidth()/2, dy=y-centerY();
        if (!paused && run.player.code==0 && dx*dx+dy*dy>64) {
            yaw=run.heading+(float)Math.toDegrees(Math.atan2(dx,-dy));
            repaint();
        }
    }

    private void suspendTrial() {
        keys.clear();
        if (started && run.player.code==0) {
            paused=true;
            clock.stop();
            repaint();
        }
    }

    void press(int code) {
        if (!keys.add(code)) return;
        switch (code) {
            case VK_ESCAPE -> dialog.dispose();
            case VK_H -> hints=!hints;
            case VK_R -> {
                clock.stop();
                keys.clear();
                keys.add(VK_R);
                paused=started=false;
                run.reset();
                yaw=run.heading;
                saved=null;
            }
            case VK_P -> {
                if (paused) {
                    paused=false;
                    clock.start();
                } else if (started && run.player.code==0) {
                    suspendTrial();
                    keys.add(VK_P);
                }
            }
            case VK_ENTER -> {
                if (run.player.code!=0 && saved==null) {
                    try {
                        saved=run.save(home);
                        dialog.dispose();
                    } catch (IOException ex) {
                        JOptionPane.showMessageDialog(dialog,ex.getMessage(),"Save replay",JOptionPane.WARNING_MESSAGE);
                    }
                }
            }
            case VK_LEFT,VK_RIGHT -> {
                if (!started) yaw+=code==VK_LEFT ? -7.5f : 7.5f;
            }
            case VK_W,VK_S,VK_A,VK_D,VK_SPACE,VK_UP,VK_DOWN -> {
                if (!started) {
                    started=true;
                    clock.start();
                    advance();
                }
            }
        }
        repaint();
    }

    private int down(int k) { return keys.contains(k) ? 1 : 0; }

    void advance() {
        if (paused || !started || run.player.code!=0) return;
        yaw+=7.5f*(down(VK_RIGHT)-down(VK_LEFT));
        run.step(input());
        if (run.player.code!=0) clock.stop();
        repaint();
    }

    private Keys input() {
        int forward=Math.max(down(VK_W),down(VK_UP))-Math.max(down(VK_S),down(VK_DOWN));
        boolean sneak=keys.contains(VK_SHIFT);
        boolean sprint=forward>0 && !sneak && !keys.contains(VK_CONTROL) && run.player.body.canSprint();
        return new Keys(forward,down(VK_A)-down(VK_D),keys.contains(VK_SPACE),sprint,sneak,yaw,0);
    }

    // A practice aid for the small landing surfaces. This has no access
    // to the live world or to the ghost's future choices. The prediction
    // uses a separate body and cannot send an input to either player.
    record Landing(Path2D.Double path,double x,double z,int ticks,boolean landed,boolean hit) {}

    static Landing landing(Episode e,Keys held) {
        Body b=e.body.copy();
        MotionSim sim=new MotionSim(e.course.world);
        sim.reset(b);
        Path2D.Double line=new Path2D.Double();
        line.moveTo(b.x,b.z);
        boolean hit=false;
        for (int i=1;i<=40;i++) {
            Keys k=i==1 && b.ground
                    ? new Keys(held.forward(),held.left(),true,held.sprint(),held.sneak(),held.yaw(),held.pitch())
                    : held;
            if (!k.sprint()) b.sprint=false;
            sim.step(k);
            hit|=b.horizontal;
            line.lineTo(b.x,b.z);
            if (b.ground) {
                if (i==1 && e.body.ground) return null;
                return new Landing(line,b.x,b.z,i,true,hit);
            }
            if (b.y<e.course.low-2.5 || i==40) return new Landing(line,b.x,b.z,i,false,hit);
        }
        return null;
    }

    private static void drawLanding(Graphics2D g,Landing point) {
        Color color=point.landed && !point.hit ? AMBER : new Color(0xff847b);
        g.setStroke(new BasicStroke(.092f,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
        g.setColor(BG);
        g.draw(point.path);
        g.setColor(color);
        g.setStroke(new BasicStroke(.065f,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND,0,
                new float[]{.035f,.16f},0));
        g.draw(point.path);
        g.setStroke(new BasicStroke(.062f));
        if (point.landed) {
            g.draw(circle(point.x,point.z,.26));
            g.fill(circle(point.x,point.z,.06));
        } else {
            g.draw(new Line2D.Double(point.x-.2,point.z-.2,point.x+.2,point.z+.2));
            g.draw(new Line2D.Double(point.x-.2,point.z+.2,point.x+.2,point.z-.2));
        }
    }

    private record Surface(Rectangle2D.Double face, double y, Color color) {}

    // Flatten the top faces near the route, omitting ceilings. Rendering
    // never adds, removes or moves a collision box in the simulated world.
    private static List<Surface> surfaces(Episode e) {
        List<Surface> result=new ArrayList<>();
        Guide g=e.guide;
        GridWorld w=e.course.world;
        BoxList boxes=new BoxList();
        w.visit((x,y,z,m)->{
            if (m==Material.UNKNOWN) return;
            double nearest=64, floor=Double.NaN;
            for (int i=0;i<=g.last();i++) {
                double dx=x+.5-g.x(i), dz=z+.5-g.z(i), d=dx*dx+dz*dz;
                if (d<nearest) { nearest=d; floor=g.y(i); }
            }
            if (!Double.isFinite(floor) || y>floor+1.01 || y<floor-3) return;
            boxes.clear();
            w.boxes(x,y,z,boxes);
            if (boxes.size()==0) boxes.add(x,y,z,x+1,y+1,z+1);
            for (int i=0;i<boxes.size();i++) {
                double fx=boxes.get(i,0),fz=boxes.get(i,2), top=boxes.get(i,4);
                var face=new Rectangle2D.Double(fx,fz,boxes.get(i,3)-fx,boxes.get(i,5)-fz);
                Color tint=RoutePreview.shade(m);
                if (top>floor+1.01 && !m.liquid()) tint=new Color(0x244153);
                else if (top<floor-.5) tint=tint.darker();
                result.add(new Surface(face,top,tint));
            }
        });
        result.sort(Comparator.comparingDouble(Surface::y));
        return result;
    }

    private void drawMap(Graphics2D g,Landing point) {
        Body b=run.player.body;
        Guide path=run.player.guide;
        int last=path.last();
        int width=getWidth(), height=getHeight()-TOP-FOOT;
        g.clipRect(0,TOP,width,height);
        g.setColor(new Color(0x071f2f));
        g.fillRect(0,TOP,width,height);
        double scale=parkour() ? Math.min(width/19.,height/14.) : Math.min(width/17.,height/10.);
        g.translate(width/2,centerY());
        g.scale(scale,scale);
        g.rotate(Math.PI-Math.toRadians(run.heading));
        g.translate(-b.x,-b.z);
        if (parkour()) {
            // A one-block grid makes the distance between posts visible.
            g.setStroke(new BasicStroke(.018f));
            g.setColor(new Color(0x183346));
            int reach=(int)Math.ceil(Math.hypot(width,height)/scale);
            int x=(int)Math.floor(b.x),z=(int)Math.floor(b.z);
            for (int i=-reach;i<=reach;i++) {
                g.drawLine(x+i,z-reach,x+i,z+reach);
                g.drawLine(x-reach,z+i,x+reach,z+i);
            }
        }
        g.setStroke(new BasicStroke(.025f));
        for (Surface tile:map) {
            Rectangle2D r=tile.face;
            if (Math.abs(r.getX()-b.x)>width/scale || Math.abs(r.getY()-b.z)>width/scale) continue;
            g.setColor(tile.color);
            g.fill(r);
            g.setColor(new Color(0x31566c));
            g.draw(r);
        }
        Path2D.Double line=new Path2D.Double();
        line.moveTo(path.x(0),path.z(0));
        for (int i=1;i<=last;i++) line.lineTo(path.x(i),path.z(i));
        g.setStroke(new BasicStroke(.052f,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND,0,
                new float[]{.18f,.16f},0));
        g.setColor(INK);
        g.draw(line);
        // Mark rising and descending ledges at the first point on the next level.
        for (int i=1;i<=last;i++) {
            double rise=path.y(i)-path.y(i-1);
            if (Math.abs(rise)<.45) continue;
            g.setColor(rise>0 ? AMBER : CYAN);
            g.fill(circle(path.x(i),path.z(i),.105));
        }
        double gx=path.x(last), gz=path.z(last);
        g.setStroke(new BasicStroke(.1f));
        g.setColor(BG);
        g.draw(circle(gx,gz,.45));
        g.setColor(GREEN);
        g.draw(circle(gx,gz,.45));
        g.fill(circle(gx,gz,.29));

        int index=Math.min(run.player.ticks,run.ghost.size()-1);
        drawTrail(g,run.ghost,index,CYAN);
        drawTrail(g,run.trail,run.player.ticks,AMBER);
        if (point!=null) drawLanding(g,point);
        Point ghost=run.ghost.get(index);
        g.setStroke(new BasicStroke(.085f));
        g.setColor(CYAN);
        g.draw(circle(ghost.x,ghost.z,.39));
        g.translate(b.x,b.z);
        g.rotate(Math.toRadians(yaw));
        Path2D.Double arrow=new Path2D.Double();
        arrow.moveTo(0,.53);
        arrow.lineTo(-.24,-.23);
        arrow.lineTo(0,-.14);
        arrow.lineTo(.24,-.23);
        arrow.closePath();
        g.setColor(BG);
        g.draw(arrow);
        g.setColor(AMBER);
        g.fill(arrow);
    }

    private static Ellipse2D.Double circle(double x, double z, double radius) {
        return new Ellipse2D.Double(x-radius,z-radius,2*radius,2*radius);
    }

    private static void drawTrail(Graphics2D g, List<Point> points, int index, Color color) {
        Path2D.Double tail=new Path2D.Double();
        int start=Math.max(0,index-38);
        tail.moveTo(points.get(start).x,points.get(start).z);
        for (int i=start+1;i<=index;i++) tail.lineTo(points.get(i).x,points.get(i).z);
        g.setColor(color);
        g.setStroke(new BasicStroke(.073f,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
        g.draw(tail);
    }

    private void label(Graphics2D g,String text,int x,int y,int size,Color color,boolean right) {
        g.setColor(color);
        g.setFont(getFont().deriveFont(size>=15 ? Font.BOLD : Font.PLAIN,(float)size));
        g.drawString(text,right ? x-g.getFontMetrics().stringWidth(text) : x,y);
    }

    private void score(Graphics2D g, String title, String hint) {
        int x=getWidth()/2, y=TOP+19;
        g.setColor(new Color(12,36,51,240));
        g.fillRoundRect(x-235,y,470,76,18,18);
        label(g,title,x-214,y+30,20,INK,false);
        label(g,hint,x-214,y+56,14,DIM,false);
    }

    @Override protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        Graphics2D g=(Graphics2D)graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            Graphics2D terrain=(Graphics2D)g.create();
            Landing point=parkour() && hints && started && run.player.code==0 ? landing(run.player,input()) : null;
            drawMap(terrain,point);
            terrain.dispose();
            Episode e=run.player;
            Body b=e.body;
            int w=getWidth(), h=getHeight(), ghostTicks=run.ghost.size()-1;
            String state=b.water?"Swimming":b.climbing?"Climbing":!b.ground?"Airborne":
                    b.sprint?"Sprinting":b.crouch?"Crouching":"On ground";
            String other;
            if (e.ticks>=ghostTicks || e.code!=0) {
                other=run.ghostResult==0 ? "No safe jump" : run.ghostResult==Episode.SUCCESS
                        ? String.format(Locale.ROOT,"%.2f s",ghostTicks/20.) :
                        Episode.OUTCOMES[run.ghostResult].replace('_',' ');
            } else {
                double ahead=run.progress.get(e.ticks)-e.guide.progress();
                other=Math.abs(ahead)<.05 ? "Level" : String.format(Locale.ROOT,"%.1f blocks %s",
                        Math.abs(ahead),ahead>0?"ahead":"behind");
            }
            label(g,String.format(Locale.ROOT,"You     %.2f s   ·   %d ticks",e.ticks/20.,e.ticks),20,30,19,AMBER,false);
            label(g,run.actor+"     "+other,w-20,30,19,CYAN,true);
            label(g,state+String.format(Locale.ROOT,"    ·    %.2f blocks/s    ·    %d jumps",20*Math.hypot(b.vx,b.vz),e.jumps),
                    20,58,14,INK,false);
            String info=e.course.kit.name().toLowerCase(Locale.ROOT).replace('_',' ');
            label(g,(e.frame.low?"Low roof    ·    ":"")+info+String.format(Locale.ROOT,"    ·    %.1f blocks left",
                    Math.max(0,e.guide.length()-e.guide.progress())),w-20,58,14,DIM,true);
            g.setColor(new Color(0x325469));
            g.fillRoundRect(20,71,w-40,4,4,4);
            g.setColor(AMBER);
            g.fillRoundRect(20,71,(int)((w-40)*e.guide.progress()/e.guide.length()),4,4,4);
            if (e.code!=0) {
                score(g,run.result(),"Enter saves and opens both runs. R restarts. Esc returns.");
            } else if (paused) {
                score(g,"Paused","Press P to resume. R restarts the same course.");
            } else if (!started) {
                if (parkour()) {
                    label(g,"Reach the green circle",20,TOP+31,17,INK,false);
                    label(g,"Move to start. H toggles hints.",20,TOP+54,14,DIM,false);
                } else score(g,"Stop in the green circle","Move to start. Dots mark steps up in orange and down in blue.");
            } else if (point!=null) {
                String what=point.landed ? "Landing in "+point.ticks+" ticks" : "Miss";
                label(g,(b.ground?"Jump now":"Hold course")+"   ·   "+what+(point.hit ? "   ·   Wall" : ""),
                        20,TOP+30,15,point.landed && !point.hit ? AMBER : new Color(0xff847b),false);
            }
            label(g,"W A S D    Move      /      Space    Jump      /      Ctrl    Walk      /      Shift    Sneak",
                    20,h-48,15,INK,false);
            label(g,"Drag or use ← → to aim. Forward sprints.",20,h-20,14,DIM,false);
            label(g,(parkour() ? "H   Hints "+(hints?"on":"off")+"     " : "")+"P   Pause     R   Restart     Esc   Exit",
                    w-20,h-20,14,DIM,true);
        } finally {
            g.dispose();
        }
    }
}
