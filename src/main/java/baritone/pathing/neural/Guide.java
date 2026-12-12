/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

/**
 * A local section of A* guidance. The cursor tracks actual movement projected
 * onto this line. Skipping points is legal. Only the endpoint requires arrival.
 */
public final class Guide {
    private final double[] x, y, z, arc;
    private int last, cursor;
    private double progress, deviation;

    public Guide(int capacity) {
        x = new double[capacity];
        y = new double[capacity];
        z = new double[capacity];
        arc = new double[capacity];
    }

    public void start(double px, double py, double pz) {
        last = cursor = 0;
        progress = deviation = 0;
        x[0] = px; y[0] = py; z[0] = pz;
    }

    public void add(double px, double py, double pz) {
        int i = ++last;
        x[i]=px; y[i]=py; z[i]=pz;
        arc[i] = arc[i-1] + Math.max(Math.abs(y[i]-y[i-1]),Math.hypot(x[i]-x[i-1],z[i]-z[i-1]));
    }

    public int last() { return last; }
    public int index() { return cursor; }
    public double x(int i) { return x[i]; }
    public double y(int i) { return y[i]; }
    public double z(int i) { return z[i]; }
    public double length() { return arc[last]; }
    public double progress() { return progress; }
    public double deviation() { return deviation; }

    public void update(Body b, MotionWorld world, Frame frame, boolean goal) {
        double nearest = Double.POSITIVE_INFINITY, along = 0;
        int closest = cursor;
        int end = Math.min(last, cursor + Frame.LOOK);
        for (int i=cursor; i<end; i++) {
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
        if (closest+1 < last && Math.abs(b.x-x[closest+1]) < 0.5 && Math.abs(b.z-z[closest+1]) < 0.5
                && (Math.abs(b.y-y[closest+1]) < 0.61 || b.y > y[closest+1] && !b.ground)) {
            closest++;
        }
        cursor = closest;
        int n = Math.min(Frame.LOOK, last-cursor);
        for (int i=0; i<=n; i++) frame.point(i,x[cursor+i],y[cursor+i],z[cursor+i]);
        frame.observe(b,world,n,goal && cursor+n == last);
    }
}
