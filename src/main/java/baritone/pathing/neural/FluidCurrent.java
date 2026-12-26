/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import static baritone.pathing.neural.Material.*;
import static baritone.pathing.neural.MotionWorld.fluidDepth;

/** Accumulate the current touching a player in one fixed snapshot of liquid levels. */
final class FluidCurrent {
    private double x, y, z, immersion;
    private int cells;

    void clear() {
        x=y=z=immersion=0;
        cells=0;
    }

    private static float slope(MotionWorld w, Material m, float height, int x, int y, int z) {
        Material neighbor=w.at(x,y,z);
        if (neighbor==m) return height-fluidDepth(w.liquidState(x,y,z));
        // A lower channel only pulls the stream through an open cell.
        if (neighbor==AIR && w.at(x,y-1,z)==m) {
            return height-(fluidDepth(w.liquidState(x,y-1,z))-8f/9);
        }
        return 0;
    }

    private static boolean wall(Material m) {
        return switch (m) {
            case STONE, SLIME, SOUL_SOIL, SOUL_SAND, PACKED_ICE, BLUE_ICE, UNKNOWN -> true;
            default -> false;
        };
    }

    private static boolean againstWall(MotionWorld w, int x, int y, int z) {
        return wall(w.at(x+1,y,z)) || wall(w.at(x-1,y,z)) || wall(w.at(x,y,z+1)) || wall(w.at(x,y,z-1));
    }

    void sample(MotionWorld w, Material m, int i, int j, int k, double depth) {
        cells++;
        immersion=Math.max(immersion,depth);
        int state=w.liquidState(i,j,k);
        float height=fluidDepth(state);
        double dx=(double)slope(w,m,height,i+1,j,k)-slope(w,m,height,i-1,j,k);
        double dz=(double)slope(w,m,height,i,j,k+1)-slope(w,m,height,i,j,k-1);
        double horizontal=Math.sqrt(dx*dx+dz*dz);
        boolean falling=state>=8 && (againstWall(w,i,j,k) || againstWall(w,i,j+1,k));
        if (horizontal<1e-5 && !falling) return;
        double weight=immersion<0.4 ? immersion : 1;
        if (falling) {
            // At a solid face the down component is six times the
            // horizontal unit vector. A vertical stream can have no slope.
            weight/=horizontal<1e-5 ? 6 : Math.sqrt(37);
            y-=6*weight;
        }
        if (horizontal>=1e-5) {
            x+=dx/horizontal*weight;
            z+=dz/horizontal*weight;
        }
    }

    private double scale(double strength) {
        return cells==0 || x*x+y*y+z*z<1e-5f ? 0 : strength/cells;
    }

    static void push(Body b, FluidCurrent water, FluidCurrent lava) {
        double a=water.scale(0.014), c=lava.scale(0.007/3);
        if (a==0 && c==0) return;
        double dx=water.x*a+lava.x*c, dy=water.y*a+lava.y*c, dz=water.z*a+lava.z*c;
        double vx=dx+b.vx, vz=dz+b.vz;
        double length=Math.sqrt(dx*dx+dy*dy+dz*dz);
        // Very shallow flow can still get a resting player moving.
        double factor=vx*vx+vz*vz<9e-6 && length>1e-5f && length<0.0045 ? 0.0045/length : 1;
        b.vx+=dx*factor;
        b.vy+=dy*factor;
        b.vz+=dz*factor;
    }
}
