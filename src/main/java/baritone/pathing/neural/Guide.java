/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

/**
 * A local section of A* guidance. The cursor tracks actual movement projected
 * onto this line. Skipping points is legal. Only the endpoint requires arrival.
 */
public final class Guide {
    /** Horizontal separation from the original A* polyline, in blocks. */
    public static final double MAX_DEVIATION=15;
    private final double[] x, y, z, arc;
    private final boolean[] shallow, corner;
    private int last, cursor;
    private double progress, deviation;

    public Guide(int capacity) {
        x = new double[capacity];
        y = new double[capacity];
        z = new double[capacity];
        arc = new double[capacity];
        shallow = new boolean[capacity];
        corner = new boolean[capacity];
    }

    /** Copy just the cursor for a speculative trajectory on a finished line. */
    public Guide fork() {
        return new Guide(this);
    }

    private Guide(Guide g) {
        x=g.x; y=g.y; z=g.z; arc=g.arc;
        shallow=g.shallow; corner=g.corner;
        last=g.last; cursor=g.cursor;
        progress=g.progress; deviation=g.deviation;
    }

    public void start(double px, double py, double pz) {
        last = cursor = 0;
        progress = deviation = 0;
        x[0] = px; y[0] = py; z[0] = pz;
    }

    public void add(double px, double py, double pz) {
        add(px,py,pz,false);
    }

    /** A run across two crests with continuous floor one block below. */
    public void add(double px,double py,double pz,boolean overDip) {
        int i = ++last;
        x[i]=px; y[i]=py; z[i]=pz;
        shallow[i]=overDip;
        corner[i]=false;
        arc[i] = arc[i-1] + Math.max(Math.abs(y[i]-y[i-1]),Math.hypot(x[i]-x[i-1],z[i]-z[i-1]));
    }

    public int last() { return last; }
    public int index() { return cursor; }
    public double x(int i) { return x[i]; }
    public double y(int i) { return y[i]; }
    public double z(int i) { return z[i]; }
    public boolean shallow(int i) { return shallow[i]; }
    boolean corner(int i) { return corner[i]; }
    void turn(double px,double py,double pz) {
        add(px,py,pz);
        corner[last]=true;
    }

    private boolean turning(int i,Body b) {
        if (!corner[i]) return false;
        // Entering the block is not enough. The trailing side of the
        // player's box still has to pass the wall before turning.
        double dx=x[i]-x[i-1],dz=z[i]-z[i-1];
        return (x[i]-b.x)*dx+(z[i]-b.z)*dz>0.14 && Math.hypot(x[i]-b.x,z[i]-b.z)<1.8;
    }
    public double length() { return arc[last]; }
    public double progress() { return progress; }
    public double deviation() { return deviation; }

    /** Independent of the policy cursor, so a shortcut can pass many original nodes. */
    public double lateralSquared(double px, double pz) {
        double best=Double.POSITIVE_INFINITY;
        for (int i=0;i<last;i++) {
            double dx=x[i+1]-x[i],dz=z[i+1]-z[i],u=px-x[i],v=pz-z[i];
            double span=dx*dx+dz*dz;
            double t=span>0 ? Math.min(1,Math.max(0,(u*dx+v*dz)/span)) : 0;
            u-=dx*t;
            v-=dz*t;
            best=Math.min(best,u*u+v*v);
        }
        return best;
    }

    public int nearestNode(Body b) {
        int nearest=0;
        double best=Double.POSITIVE_INFINITY;
        for (int i=0;i<=last;i++) {
            double u=b.x-x[i],v=b.z-z[i],h=b.y-y[i];
            double d=u*u+v*v+h*h;
            if (d<best) {
                nearest=i;
                best=d;
            }
        }
        return nearest;
    }

    public void update(Body b, MotionWorld world, Frame frame, boolean goal) {
        double nearest = Double.POSITIVE_INFINITY, along = 0;
        int closest = cursor;
        int end = Math.min(last, cursor + Frame.LOOK);
        for (int i=cursor; i<end; i++) {
            if (i>cursor && turning(i,b)) break;
            double dx=x[i+1]-x[i], dz=z[i+1]-z[i], dy=y[i+1]-y[i];
            double h = dx*dx + dz*dz;
            double t = h > 0 ? ((b.x-x[i])*dx + (b.z-z[i])*dz)/h : dy == 0 ? 1 : (b.y-y[i])/dy;
            t = Math.max(0,Math.min(1,t));
            double u = b.x-x[i]-dx*t, v = b.z-z[i]-dz*t;
            double score = u*u + v*v;
            // A turn on a stair can project us onto the upper ledge while
            // we are still below its side wall. Keep aiming for the riser
            // until the feet reach its height. In flight, also wait until
            // the player is over the near edge of the landing.
            if (i > cursor && y[i] > y[i-1]+0.25) {
                double past = (b.x-x[i])*(x[i]-x[i-1]) + (b.z-z[i])*(z[i]-z[i-1]);
                if (y[i] > b.y+0.075 || !b.ground && past < -0.5) break;
            }
            // Do not skip an upper or lower gallery that happens to overlap in XZ.
            if (i > cursor && (y[i] > b.y+1.1 || y[i] < b.y-2.8)) continue;
            if (score <= nearest) {
                nearest = score;
                closest = i;
                along = t;
            }
        }
        deviation = Math.sqrt(nearest);
        progress = arc[closest] + along*(arc[closest+1]-arc[closest]);
        if (closest+1 < last && !turning(closest+1,b) && Math.abs(b.x-x[closest+1]) < 0.5 && Math.abs(b.z-z[closest+1]) < 0.5
                && (Math.abs(b.y-y[closest+1]) < 0.61 || b.y > y[closest+1] && !b.ground)) {
            closest++;
        }
        cursor = closest;
        int n = Math.min(Frame.LOOK, last-cursor);
        for (int i=0; i<=n; i++) frame.point(i,x[cursor+i],y[cursor+i],z[cursor+i]);
        frame.observe(b,world,n,goal && cursor+n == last);
    }
}
