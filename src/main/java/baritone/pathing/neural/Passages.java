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
    private final java.util.List<Rungs> climbs=new java.util.ArrayList<>();

    public Passages(MotionWorld world,Guide path) {
        this.world=world;
        int capacity=path.last()+1;
        x=new int[capacity];
        y=new int[capacity];
        z=new int[capacity];
        for (int i=0;i<capacity;i++) {
            int ix=(int)Math.floor(path.x(i)),iy=(int)Math.floor(path.y(i)),iz=(int)Math.floor(path.z(i));
            if (standing(world,ix,iy,iz)) {
                x[waterCells]=ix; y[waterCells]=iy; z[waterCells]=iz;
                waterCells++;
            } else if (world.at(ix,iy-1,iz)==LADDER && world.at(ix,iy-2,iz)==STONE) {
                Rungs shaft=climb(path,i,ix,iy-1,iz);
                if (shaft!=null) climbs.add(shaft);
            }
        }
    }

    public static boolean standing(MotionWorld w,int x,int y,int z) {
        return w.at(x,y,z)==WATER && w.liquidState(x,y,z)==0
                && w.at(x,y-1,z)==STONE && w.at(x,y+1,z)==AIR && w.at(x,y+2,z)==AIR;
    }

    /** Test each water cell touched by the body again from the live world. */
    boolean water(int ix,int iy,int iz) {
        for (int i=0;i<waterCells;i++) {
            if (iy==y[i] && ix==x[i] && iz==z[i]) return standing(world,ix,iy,iz);
        }
        return false;
    }

    boolean contact(Body b) {
        if (b.swim || b.height<1.5f || b.lava) return false;
        int iy=(int)Math.floor(b.y);
        // While stepping in or out the center can still be over the bank.
        for (int i=0;i<waterCells;i++) {
            if (Math.abs(b.x-x[i]-0.5)<0.801 && Math.abs(b.z-z[i]-0.5)<0.801 && y[i]<=iy
                    && iy-y[i]<=1 && standing(world,x[i],y[i],z[i])) return true;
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
