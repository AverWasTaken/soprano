/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import baritone.pathing.sim.BoxList;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

import static baritone.pathing.neural.Trials.*;
import static baritone.pathing.neural.Material.*;

/**
 * Fixed geometry for the learned takeoff checks. The client places the
 * blocks, while the offline verifier rebuilds them in a separate GridWorld.
 * Tunnel trials include a solid outside wall on both arms of the turn.
 */
record ApproachCourse(String name, Material floor, int ux, int uz, int vx, int vz, int roof)
        implements Terrain, MotionWorld {
    private static final List<Loadout> STEPS=List.of(Loadout.NORMAL,Loadout.SPEED_II,Loadout.JUMP_II);
    private static final List<Loadout> TURNS=List.of(Loadout.NORMAL,Loadout.SPEED_II,Loadout.JUMP_II,
            Loadout.SLOWNESS,Loadout.HUNGRY);

    static List<ApproachCourse> layouts(boolean turns) {
        List<ApproachCourse> result=new ArrayList<>();
        if (!turns) {
            for (Material m:new Material[]{STONE,ICE,PACKED_ICE,BLUE_ICE}) {
                result.add(new ApproachCourse(m.name(),m,0,1,0,1,0));
            }
        } else {
            int[] dx={0,1,0,-1},dz={-1,0,1,0};
            String compass="NESW";
            for (int i=0;i<4;i++) for (int j:new int[]{(i+1)%4,(i+3)%4}) {
                for (int h:new int[]{3,4,6}) {
                    String name=compass.charAt(i)+"-"+compass.charAt(j)+"-"+h;
                    result.add(new ApproachCourse(name,STONE,dx[i],dz[i],dx[j],dz[j],h));
                }
            }
        }
        return result;
    }

    List<Loadout> kits() { return roof==0 ? STEPS : TURNS; }
    int lanes() { return roof==0 ? 192 : 32; }

    /**
     * One digest per jump keeps the evidence small. Include the actual
     * keys and player after every tick, including the unpowered slide.
     * Round physics to a millionth to ignore subpixel floating point noise.
     */
    static final class Trace {
        private final java.security.MessageDigest hash;
        private final java.nio.ByteBuffer row=java.nio.ByteBuffer.allocate(64);

        Trace() {
            try {
                hash=java.security.MessageDigest.getInstance("SHA-256");
            } catch (java.security.NoSuchAlgorithmException e) {
                throw new AssertionError(e);
            }
        }

        void add(Keys k,double x,double y,double z,double vx,double vy,double vz,
                 boolean ground,boolean sprint,boolean horizontal) {
            row.clear();
            row.put((byte)k.forward()).put((byte)k.left());
            row.put((byte)((k.jump()?1:0) | (k.sprint()?2:0) | (k.sneak()?4:0)));
            row.putFloat(k.yaw()).putFloat(k.pitch());
            row.putLong(Math.round(x*1e6)).putLong(Math.round(y*1e6)).putLong(Math.round(z*1e6));
            row.putLong(Math.round(vx*1e6)).putLong(Math.round(vy*1e6)).putLong(Math.round(vz*1e6));
            row.put((byte)((ground?1:0) | (sprint?2:0) | (horizontal?4:0)));
            hash.update(row.flip());
        }

        String finish() { return java.util.HexFormat.of().formatHex(hash.digest()); }
    }

    record Start(double x,double z,double vx,double vz) {}

    Start start(SplittableRandom random) {
        if (roof==0) {
            return new Start(random.nextDouble(.38,.62),floor==STONE
                    ? random.nextDouble(.38,.67) : random.nextDouble(.18,.43),
                    random.nextDouble(-.035,.035),random.nextDouble(.16,.31));
        }
        double lead=random.nextDouble(.53,1.44),cross=random.nextDouble(-.145,.145);
        double speed=random.nextDouble(.045,.195),drift=random.nextDouble(-.035,.035);
        return new Start(.5-ux*lead+vx*cross,.5-uz*lead+vz*cross,
                ux*speed+vx*drift,uz*speed+vz*drift);
    }

    Flight.Target goal(MotionWorld world) {
        Guide path=new Guide(3);
        path.start(X+.5-ux,Y,Z+.5-uz);
        path.add(X+.5,Y,Z+.5);
        path.add(X+.5+vx,Y+1,Z+.5+vz);
        Flight.Target target=Flight.Target.of(path,2,false,world);
        if (roof==0) return target;
        Flight.Target turn=target.bend(path,2,world);
        if (!turn.bent()) throw new IllegalStateException("Missing inside wall at "+name);
        return turn;
    }

    @Override public Material at(int x,int y,int z) {
        int i=x-X,j=z-Z,h=y-Y;
        if (roof==0) {
            if (i==0 && h==0 && j==1) return STONE;
            return Math.abs(i)<=1 && h==-1 && j>=-3 && j<=0 ? floor:AIR;
        }
        int u=i*ux+j*uz,v=i*vx+j*vz;
        if (u< -4 || u>1 || v< -1 || v>3 || h< -1 || h>roof) return AIR;
        if (h==-1 || h==roof || u==1 || v==-1 || u<0 && v>0) return STONE;
        return u==0 && v>0 && h==0 ? STONE:AIR;
    }

    @Override public void boxes(int x,int y,int z,BoxList boxes) {
        if (at(x,y,z)!=AIR) boxes.add(x,y,z,x+1,y+1,z+1);
    }

    @Override public void build(Place p) {
        for (int x=-4;x<=4;x++) for (int z=-4;z<=4;z++) for (int y=-1;y<=roof;y++) {
            Material m=at(X+x,Y+y,Z+z);
            if (m!=AIR) p.put(x,y,z,m);
        }
    }
}
