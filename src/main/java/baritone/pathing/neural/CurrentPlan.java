/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import baritone.pathing.sim.BoxList;

/** A dry run-up and a shallow, solid-bottom crossing. Coordinates increase
 * along the route, with the first wet cell at x=2. */
public final class CurrentPlan implements MotionWorld {
    private static final Keys RUN=new Keys(1,0,false,true,false,-90,0);
    private static final Keys JUMP=new Keys(1,0,true,true,false,-90,0);
    private final MotionSim sim=new MotionSim(this);
    private final int[] depth;
    private int placed;

    public CurrentPlan(int[] depth) { this.depth=depth; }

    public static int destination(int width) {
        return width<=2 ? 4 : 8;
    }

    public record Hop(int launch,int support,int land) {}

    // Use the measured approach velocity, including sprint-jump landings.
    // A short stretch that can be cleared in one jump never costs a block.
    public Hop choose(double start,double speed,boolean waterfall) {
        if (start<-.2 || start>1.1 || speed<0 || speed>.34 || depth.length<1
                || depth.length>7 || waterfall!=(depth.length==7)) return null;
        for (int level:depth) if (level<1 || level>7) return null;
        boolean shortRun=destination(depth.length)==4;
        for (int lead=0;lead<=6;lead++) {
            for (int support=shortRun ? 0:3; support<=(shortRun ? 0:Math.min(4,depth.length+1)); support++) {
                Hop h=simulate(start,speed,waterfall,lead,support);
                if (h!=null) return h;
            }
        }
        return null;
    }

    private Hop simulate(double start,double speed,boolean waterfall,int lead,int support) {
        Body b=new Body();
        b.ground=true;
        b.x=start;
        b.z=.5;
        b.vx=speed;
        placed=0;
        sim.reset(b);
        boolean second=false;
        for (int i=0;i<32;i++) {
            boolean jump=i==lead;
            if (i>lead && b.ground) {
                if (support==0 || second) {
                    int end=destination(depth.length);
                    if (b.y!=0 || b.x<depth.length+2.1 || b.x>=end+.99) break;
                    return new Hop(lead,support,(int)b.x);
                }
                if (b.y!=1 || Math.abs(b.x-support-.5)>.48) break;
                second=jump=true;
            }
            if (i==lead+2 && support>0) {
                double ahead=support+.5-b.x;
                if (ahead<.95 || Math.hypot(ahead,b.y+1.62)>4.4) break;
                placed=support;
            }
            sim.step(jump ? JUMP:RUN);
            if (b.horizontal || !b.sprint) break;
            // The wet transfer is inside the last approach cell. The swim
            // takes over with forward still held, before hitting the wall.
            if (waterfall && second && b.x>=8 && b.vy<0) return new Hop(lead,support,8);
            if (b.water) break;
        }
        return null;
    }

    @Override public Material at(int x,int y,int z) {
        if (y<0 || y==0 && placed!=0 && x==placed && z==0) return Material.STONE;
        return y==0 && x>=2 && x<depth.length+2 ? Material.WATER : Material.AIR;
    }
    @Override public int liquidState(int x,int y,int z) {
        return x>=2 && x<depth.length+2 ? depth[x-2] : 0;
    }
    @Override public void boxes(int x,int y,int z,BoxList out) {
        if (at(x,y,z)==Material.STONE) out.add(x,y,z,x+1,y+1,z+1);
    }
}
