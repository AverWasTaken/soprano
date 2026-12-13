/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import static baritone.pathing.neural.Material.*;

/** Explicitly planned shallow channels and short ladders with solid, loaded exits. */
public final class Passages {
    private final MotionWorld world;
    private final int[] x,y,z;
    private int waterCells;
    private final int planned;
    private final int[] levels;
    private boolean current;
    private final java.util.List<Rungs> climbs=new java.util.ArrayList<>();

    public Passages(MotionWorld world,Guide path) {
        this(world,path,false);
    }

    public Passages(MotionWorld world,Guide path,boolean streams) {
        this.world=world;
        int capacity=(path.last()+1)*(streams ? 9:1);
        x=new int[capacity];
        y=new int[capacity];
        z=new int[capacity];
        levels=new int[capacity];
        for (int i=0;i<=path.last();i++) {
            int ix=(int)Math.floor(path.x(i)),iy=(int)Math.floor(path.y(i)),iz=(int)Math.floor(path.z(i));
            if (standing(world,ix,iy,iz) || streams && stream(world,ix,iy,iz)) {
                levels[waterCells]=world.liquidState(ix,iy,iz);
                current|=levels[waterCells]!=0;
                x[waterCells]=ix; y[waterCells]=iy; z[waterCells]=iz;
                waterCells++;
            } else if (world.at(ix,iy-1,iz)==LADDER && world.at(ix,iy-2,iz)==STONE) {
                Rungs shaft=climb(path,i,ix,iy-1,iz);
                if (shaft!=null) climbs.add(shaft);
            }
        }
        planned=waterCells;
        if (current) {
            // Include the trailing edge of the player's box at a bend.
            // Farther from the route, only follow successively shallower
            // cells on this same bed (passive drift toward a bank).
            for (int i=0;i<waterCells;i++) {
                if (levels[i]==0) continue;
                for (int side=0;side<4;side++) {
                    int a=x[i]+(side==0?-1:side==1?1:0), c=z[i]+(side==2?-1:side==3?1:0);
                    if (!stream(world,a,y[i],c)) continue;
                    int level=world.liquidState(a,y[i],c);
                    if (i>=planned && level<=levels[i]) continue;
                    if (waterCells>=capacity || water(a,y[i],c)) continue;
                    x[waterCells]=a; y[waterCells]=y[i]; z[waterCells]=c;
                    levels[waterCells++]=level;
                }
            }
        }
    }

    public static boolean standing(MotionWorld w,int x,int y,int z) {
        return w.at(x,y,z)==WATER && w.liquidState(x,y,z)==0
                && w.at(x,y-1,z)==STONE && w.at(x,y+1,z)==AIR && w.at(x,y+2,z)==AIR;
    }

    /** A horizontal, shallow current with ordinary ground and room above.
     * Source water, falling streams and bubble columns have other rules. */
    public static boolean stream(MotionWorld w,int x,int y,int z) {
        if (w.at(x,y,z)!=WATER) return false;
        int level=w.liquidState(x,y,z);
        return level>0 && level<=7 && w.at(x,y-1,z)==STONE && w.at(x,y+1,z)==AIR
                && w.at(x,y+2,z)==AIR;
    }

    boolean current() { return current; }

    /** A newly diverted current needs a fresh route, even when its
     * changed direction lets a release stop before the old bank. */
    boolean intact() {
        if (!current) return true;
        for (int i=0;i<planned;i++) {
            if (levels[i]>0 && (!stream(world,x[i],y[i],z[i])
                    || levels[i]!=world.liquidState(x[i],y[i],z[i]))) return false;
        }
        return true;
    }

    /** Test each water cell touched by the body again from the live world. */
    boolean water(int ix,int iy,int iz) {
        for (int i=0;i<waterCells;i++) {
            if (iy==y[i] && ix==x[i] && iz==z[i]) {
                return levels[i]==0 ? standing(world,ix,iy,iz)
                        : stream(world,ix,iy,iz) && levels[i]==world.liquidState(ix,iy,iz);
            }
        }
        return false;
    }

    boolean contact(Body b) {
        if (b.swim || b.height<1.5f || b.lava) return false;
        int iy=(int)Math.floor(b.y);
        // While stepping in or out the center can still be over the bank.
        for (int i=0;i<waterCells;i++) {
            if (Math.abs(b.x-x[i]-0.5)<0.801 && Math.abs(b.z-z[i]-0.5)<0.801 && y[i]<=iy
                    && iy-y[i]<=1 && water(x[i],y[i],z[i])) return true;
        }
        return false;
    }

    // Water contact is sampled at the beginning of the simulated tick.
    // The player can finish that tick one step past the last wet cell.
    boolean leftBank(double px,double py,double pz,Body b) {
        if (!current || !Double.isFinite(px) || Math.hypot(px-b.x,pz-b.z)>1.25 || b.swim || b.height<1.5f || b.lava) return false;
        int x=(int)Math.floor(b.x),y=(int)Math.floor(b.y),z=(int)Math.floor(b.z);
        if (!b.ground || world.at(x,y-1,z)!=STONE || world.at(x,y,z)!=AIR) return false;
        for (int i=(int)Math.floor(px-.301); i<=(int)Math.floor(px+.301); i++) {
            for (int j=(int)Math.floor(pz-.301);j<=(int)Math.floor(pz+.301);j++) {
                if (water(i,(int)Math.floor(py),j)) return true;
            }
        }
        return false;
    }

    /** Require an unbroken vertical exit, with the wall behind each rung,
     * a dry bottom and two blocks of headroom at the exit. Never authorize a vine,
     * a ladder over a shaft, a downward climb or a block placement. */
    private record Rungs(int x,int low,int z,int top,int exitX,int exitZ) {
        boolean intact(MotionWorld w) {
            if (w.at(x,low-1,z)!=STONE || w.at(x,top,z)!=AIR || w.at(x,top+1,z)!=AIR
                    || w.at(exitX,top,exitZ)!=AIR || w.at(exitX,top+1,exitZ)!=AIR) return false;
            for (int j=low;j<top;j++) {
                if (w.at(x,j,z)!=LADDER || w.at(exitX,j,exitZ)!=STONE) return false;
            }
            return true;
        }
    }

    private Rungs climb(Guide path,int first,int x,int y,int z) {
        int next=first;
        while (next<path.last() && path.x(next)==x+0.5 && path.z(next)==z+0.5
                && path.y(next)==y+1+next-first && next-first<6) next++;
        if (next==first || path.y(next)!=y+next-first) return null;
        int ex=(int)Math.floor(path.x(next)),ez=(int)Math.floor(path.z(next));
        if (Math.abs(ex-x)+Math.abs(ez-z)!=1) return null;
        Rungs r=new Rungs(x,y,z,y+next-first,ex,ez);
        return r.intact(world) ? r:null;
    }

    boolean rung(int ix,int iy,int iz) {
        for (Rungs r:climbs) {
            if (ix==r.x && iz==r.z && iy>=r.low && iy<r.top) return r.intact(world);
        }
        return false;
    }

    boolean aboveRung(Body b) {
        if (climbs.isEmpty()) return false;
        for (Rungs r:climbs) {
            if (Math.floor(b.x)==r.x && Math.floor(b.z)==r.z && b.y>=r.low && b.y<=r.top+0.65) {
                return r.intact(world);
            }
        }
        return false;
    }

    /** Height of a reachable, checked ladder exit before stepping onto it. */
    double exitHeight(Body b) {
        for (Rungs r:climbs) {
            if (Math.floor(b.x)==r.x && Math.floor(b.z)==r.z && b.y>=r.top-0.25 && b.y<=r.top+0.65
                    && r.intact(world)) return r.top;
        }
        return Double.NaN;
    }
}
