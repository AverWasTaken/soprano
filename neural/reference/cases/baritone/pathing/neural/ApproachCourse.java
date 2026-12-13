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
record ApproachCourse(String name, Material floor, int ux, int uz, int vx, int vz, int roof, int depth)
        implements Terrain, MotionWorld {
    private static final List<Loadout> STEPS=List.of(Loadout.NORMAL,Loadout.SPEED_II,Loadout.JUMP_II);
    private static final List<Loadout> TURNS=List.of(Loadout.NORMAL,Loadout.SPEED_II,Loadout.JUMP_II,
            Loadout.SLOWNESS,Loadout.HUNGRY,Loadout.JUMP_I);

    // The extra Jump Boost I cases must leave the five existing streams
    // unchanged so that the before and after captures use identical starts.
    static SplittableRandom jumpStarts(long seed) {
        return new SplittableRandom(seed ^ 0x3c6ef372fe94f82bL);
    }

    enum Series {
        APPROACHES("surface","Steps"), TUNNELS("tunnel","Tunnels"), COVERED("covered","Covered");
        final String header,label;
        Series(String header,String label) {
            this.header=header;
            this.label=label;
        }
    }

    static List<ApproachCourse> layouts(Series series) {
        List<ApproachCourse> result=new ArrayList<>();
        if (series==Series.APPROACHES) {
            for (Material m:new Material[]{STONE,ICE,PACKED_ICE,BLUE_ICE}) {
                result.add(new ApproachCourse(m.name(),m,0,1,0,1,0,0));
            }
            return result;
        }
        int[] dx={0,1,0,-1},dz={-1,0,1,0};
        String compass="NESW";
        for (int i=0;i<4;i++) {
            if (series==Series.COVERED) {
                for (int depth=1;depth<=3;depth++) {
                    String name=compass.charAt(i)+"-"+depth;
                    result.add(new ApproachCourse(name,STONE,dx[i],dz[i],dx[i],dz[i],3,depth));
                }
                continue;
            }
            for (int j:new int[]{(i+1)%4,(i+3)%4}) {
                for (int h:new int[]{3,4,6}) {
                    String name=compass.charAt(i)+"-"+compass.charAt(j)+"-"+h;
                    result.add(new ApproachCourse(name,STONE,dx[i],dz[i],dx[j],dz[j],h,0));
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

    Start start(SplittableRandom random,Loadout kit) {
        if (depth>0) {
            double far=kit==Loadout.HUNGRY ? 2.03 : depth==2 ? 2.36 : 3.15;
            double distance=random.nextDouble(.85,far),cross=random.nextDouble(-.16,.16);
            double speed=random.nextDouble(.04,.27),drift=random.nextDouble(-.035,.035);
            return new Start(.5+ux*(1-distance)-uz*cross,.5+uz*(1-distance)+ux*cross,
                    ux*speed-uz*drift,uz*speed+ux*drift);
        }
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

    // Real movement can aim partway across a tread. Ask the controller
    // for its usual sequence of landing points rather than fixing one.
    boolean choose(MotionWorld world,Flight policy,Body b,CadenceModel.Session actor,
                   CadenceModel.Session walking,Flight.Plan plan) {
        if (depth>0) {
            Guide guide=new Guide(6);
            guide.start(X+.5,Y,Z+.5);
            for (int i=1;i<=depth;i++) guide.add(X+.5+i*ux,Y+1,Z+.5+i*uz);
            if (depth>1) guide.add(X+.5+(depth+1)*ux,Y+2,Z+.5+(depth+1)*uz);
            if (policy.targets(b,guide,false,t ->
                    policy.choose(b,t,actor.logits(policy.observe(b,t)),true,plan))) return true;
            if (walking==null) return false;
            Frame frame=new Frame();
            guide.update(b,world,frame,true);
            var nearest=Flight.Target.of(guide,1,false,world);
            return policy.setup(b,nearest,frame,walking.logits(frame.vector),
                    actor.logits(policy.observe(b,nearest)),true,plan,null);
        }
        Flight.Target target=goal(world);
        return policy.choose(b,target,actor.logits(policy.observe(b,target)),true,plan);
    }

    private Flight.Target goal(MotionWorld world) {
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
        if (depth>0) {
            if (u< -4 || u>4 || Math.abs(i*uz-j*ux)>2 || h< -1) return AIR;
            int ceiling=depth>1 && u==1-depth ? 2 : u<=1 ? roof : roof+1;
            return h==-1 || h==ceiling || u>=1 && h==0 || u>depth && h==1 ? STONE:AIR;
        }
        if (u< -4 || u>1 || v< -1 || v>3 || h< -1 || h>roof) return AIR;
        if (h==-1 || h==roof || u==1 || v==-1 || u<0 && v>0) return STONE;
        return u==0 && v>0 && h==0 ? STONE:AIR;
    }

    @Override public void boxes(int x,int y,int z,BoxList boxes) {
        if (at(x,y,z)!=AIR) boxes.add(x,y,z,x+1,y+1,z+1);
    }

    @Override public void build(Place p) {
        for (int x=-4;x<=4;x++) for (int z=-4;z<=4;z++) for (int y=-1;y<=(depth>0 ? roof+1:roof);y++) {
            Material m=at(X+x,Y+y,Z+z);
            if (m!=AIR) p.put(x,y,z,m);
        }
    }
}
