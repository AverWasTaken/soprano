/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import java.util.SplittableRandom;

import static baritone.pathing.neural.Course.Kind.*;
import static baritone.pathing.neural.Material.*;
import static baritone.pathing.neural.Trials.Loadout.*;

/** Harder dry routes. Only the resulting world, player and guide reach the simulator. */
final class Challenge {
    private static final Trials.Loadout[] KITS = {NORMAL,NORMAL,NORMAL,SPEED_II,SLOWNESS,HUNGRY,
            JUMP_II,HIGH_STEP,SLOW_FALL,SWIFT_SNEAK_III};
    private final Course c;
    private final Course.Kind kind;
    private final SplittableRandom rnd;
    private final int sign, end;

    Challenge(Course c, SplittableRandom rnd, Course.Split fold) {
        this.c=c;
        this.kind=c.kind;
        this.rnd=rnd;
        sign=rnd.nextBoolean() ? 1 : -1;
        // Longitudinal extent has a different residue in every fold, even on bends.
        // The longest switchback uses 33 + 2*7 = 47 edges plus its start.
        end=22+fold.ordinal()+3*rnd.nextInt(4);
    }

    Body build() {
        c.kit=KITS[rnd.nextInt(KITS.length)];
        boolean gaps=false;
        switch (kind) {
            case FOLDED_GALLERY, TALUS_SPINE, LOW_ARCHES, SLAB_FAULTS, ICE_GROTTO, SOUL_VAULT,
                    SUNKEN_STEPS, PINCHED_RIDGE -> gallery();
            case NEEDLE_GATES, DOUBLE_BAFFLE, LOW_BAFFLE, ICE_WEAVE, HONEY_SLOTS, PILLAR_FIELD,
                    DRY_TRENCH, STEP_GATES -> gates();
            case KEYHOLE, RISING_ELBOWS, DOWNHILL_HOOK, CLIFF_WALK, ICE_HAIRPIN, ROCK_GARDEN,
                    QUARRY_RIM, GLACIER_STOP -> bends();
            case RECOVERY_DITCH, SLIME_LANDING, VAULT_JUMP, OFFSET_LANDING, ICE_LIP, SOUL_LEAP,
                    PIT_ISLANDS, BROKEN_SPAN -> {
                gaps=true;
                // Always permit sprint takeoffs. Restrict long gaps to ordinary jump physics.
                c.kit=kind==BROKEN_SPAN || rnd.nextBoolean() ? NORMAL : rnd.nextBoolean() ? SPEED_II : JUMP_II;
                gaps();
            }
            default -> throw new AssertionError(kind);
        }
        Body b=new Body();
        Loadouts.apply(b,c.kit);
        if (kind==SOUL_VAULT || kind==SOUL_LEAP) b.soulSpeed=rnd.nextInt(1,4);
        b.x=0.5+rnd.nextDouble(-0.4,0.4);
        b.z=0.5+rnd.nextDouble(-0.18,0.24);
        b.y=c.guide.y(0);
        b.vx=rnd.nextDouble(-0.105,0.105);
        b.vz=rnd.nextDouble(-0.04,0.19);
        b.vy=-b.gravity*b.airDrag(0.98f);
        b.ground=b.vertical=true;
        b.sprintAllowed=gaps || rnd.nextInt(10)!=0;
        if (kind==RECOVERY_DITCH && rnd.nextBoolean()) {
            // Partway through the fall after walking off the lip. The first goal is
            // the ditch floor. No special action or teleport restores the old line.
            b.ground=b.vertical=false;
            b.y=0;
            int falling=rnd.nextInt(1,5);
            for (int i=0; i<falling; i++) {
                b.y+=b.vy;
                b.vy=(b.vy-b.gravity)*b.airDrag(0.98f);
            }
            b.fallDistance=-b.y;
            b.vz=rnd.nextDouble(0.08,0.23);
        }
        c.limit=(int)(c.guide.length()*14+90);
        return b;
    }

    private void point(int x, double height, int z) {
        if (z==0) c.guide.start(x+0.5,height,0.5);
        else c.point(x,height,z);
        c.low=Math.min(c.low,height);
    }

    /** Cross sections share a full shoulder on each diagonal. Grade changes are
     * always cardinal, with a vault over both faces of every jump. */
    private void gallery() {
        int[] x=new int[end+5], h=new int[end+5]; // heights in half blocks
        int next=rnd.nextInt(3,6), turn=2, target=0, dir=sign, step=0;
        int band=rnd.nextInt(4,7), phase=rnd.nextInt(band);
        for (int z=1; z<h.length; z++) {
            x[z]=x[z-1];
            h[z]=h[z-1];
            if (z>end-3) continue;
            if (z==turn) {
                target=dir*rnd.nextInt(2,5);
                turn+=rnd.nextInt(4,8);
                dir=-dir;
            }
            if (z!=next) {
                x[z]+=Integer.signum(target-x[z]);
                continue;
            }
            int dy=switch (kind) {
                case TALUS_SPINE -> h[z]<=-4 ? 2 : h[z]>=6 ? -2 : rnd.nextBoolean() ? 2 : -2;
                case SLAB_FAULTS -> step%6<3 ? 1 : -1;
                case ICE_GROTTO, SUNKEN_STEPS -> step%4<2 ? -2 : 2;
                case LOW_ARCHES, PINCHED_RIDGE -> step%2==0 ? 2 : -2;
                default -> step%4<2 ? 2 : -2;
            };
            h[z]+=dy;
            step++;
            next+=switch (kind) {
                case TALUS_SPINE, SLAB_FAULTS -> rnd.nextInt(1,4);
                case LOW_ARCHES -> rnd.nextInt(5,8);
                case SUNKEN_STEPS -> step%2==1 ? 1 : rnd.nextInt(4,7);
                default -> rnd.nextInt(3,6);
            };
        }
        for (int z=-3; z<=end+3; z++) {
            int i=Math.max(0,z), prev=Math.max(0,i-1);
            int floor=Math.floorDiv(h[i],2);
            boolean straight=x[prev]==x[i] && x[i]==x[i+1];
            boolean flat=h[prev]==h[i] && h[i]==h[i+1];
            boolean ridge=kind==PINCHED_RIDGE;
            int half=ridge ? (straight && z>1 ? 0 : 1) : rnd.nextInt(1,3);
            int left=x[i]-half, right=x[i]+half;
            Material mat=STONE;
            if (kind==SUNKEN_STEPS && h[i]>h[prev]) mat=Material.STAIRS;
            if (z>=2 && (z+phase)/band%2==1) {
                if (kind==ICE_GROTTO) mat=PACKED_ICE;
                if (kind==SOUL_VAULT) mat=SOUL_SOIL;
            }
            c.fill(left,-4,z,right,floor-2,z,STONE);
            c.fill(left,floor-1,z,right,floor-1,z,mat);
            if ((h[i]&1)!=0) c.fill(left,floor,z,right,floor,z,SLAB);
            if (!ridge) {
                boolean low=flat && (kind==LOW_ARCHES || kind==SOUL_VAULT && (z+phase)%band<2);
                int roof=floor+(low ? 2 : 4);
                c.fill(left,roof,z,right,roof,z,STONE);
                c.fill(left-1,-3,z,left-1,roof,z,STONE);
                c.fill(right+1,-3,z,right+1,roof,z,STONE);
            }
            if (z>=0 && z<=end) point(x[i],h[i]*0.5,z);
        }
    }

    /** Crossing an opening is straight for its entire depth, including the two
     * adjacent cells. The player can turn early only where the room allows it. */
    private void gates() {
        int count=end>=28 && rnd.nextBoolean() ? 4 : 3;
        int[] at=new int[count], exit=new int[count], lane=new int[count];
        double[] y=new double[end+1];
        c.fill(-5,-1,-3,5,-1,end+3,STONE);
        if (kind!=DRY_TRENCH) {
            for (int wall : new int[]{-5,5}) c.fill(wall,0,-3,wall,4,end+3,STONE);
            c.fill(-4,5,-3,4,5,end+3,STONE);
        }
        for (int i=0; i<count; i++) {
            int side=i%2==0 ? sign : -sign;
            int start=at[i]=(i+1)*(end-4)/count-rnd.nextInt(2);
            int last=exit[i]=start+(kind==DOUBLE_BAFFLE ? 2 : rnd.nextInt(2));
            int off=kind==DOUBLE_BAFFLE ? 3 : rnd.nextInt(1,4);
            lane[i]=side*off;
            if (kind==PILLAR_FIELD) {
                // Both sides are open. The suggested side may be a longer detour.
                c.fill(1-off,0,start,off-1,4,last,STONE);
                continue;
            }
            if (kind==STEP_GATES) {
                c.fill(-4,0,start-1,4,0,last+1,STONE);
                for (int z=start-1; z<=last+1; z++) y[z]=1;
            } else if (kind==HONEY_SLOTS) {
                c.fill(-4,-1,start-2,4,-1,start-1,HONEY);
                y[start-2]=y[start-1]=-0.0625;
            } else if (kind==ICE_WEAVE) {
                c.fill(-4,-1,start-2,4,-1,last,BLUE_ICE);
            } else if (kind==LOW_BAFFLE) {
                c.fill(-4,2,start-2,4,2,last,STONE);
            }
            int half=kind==NEEDLE_GATES || kind==DOUBLE_BAFFLE ? 0 : 1;
            int bottom=kind==DRY_TRENCH ? -1 : 0;
            Material obstruction=kind==DRY_TRENCH ? AIR : STONE;
            c.fill(-4,bottom,start,lane[i]-half-1,4,last,obstruction);
            c.fill(lane[i]+half+1,bottom,start,4,4,last,obstruction);
        }
        int x=0, z=0;
        point(x,y[0],0);
        for (int i=0; i<=count; i++) {
            int target=i==count ? 0 : lane[i];
            int approach=i==count ? end : at[i]-1;
            while (z<approach) {
                if ((i==0 || z>exit[i-1]) && y[z]==y[z+1]) x+=Integer.signum(target-x);
                z++;
                point(x,y[z],z);
            }
            while (x!=target) {
                x+=Integer.signum(target-x);
                point(x,y[z],z);
            }
            if (i<count) while (z<exit[i]) {
                z++;
                point(x,y[z],z);
            }
        }
    }

    /** The same planner can hug a corner in a tunnel, around a hole or across
     * an open chamber. Only the first two require sticking close to the bend. */
    private void bends() {
        int first=rnd.nextInt(5,9);
        int second=first+(kind==ICE_HAIRPIN ? 4 : rnd.nextInt(6,10));
        int across=rnd.nextBoolean() ? 4 : 7;
        int shoulder=rnd.nextInt(1,3), cut=rnd.nextInt(1,across-1);
        boolean tunnel=kind==KEYHOLE || kind==RISING_ELBOWS || kind==DOWNHILL_HOOK;
        boolean room=kind==ROCK_GARDEN || kind==QUARRY_RIM;
        for (int z=-3; z<=end+3; z++) {
            int steps=(z>=first-1 ? 1 : 0)+(z>=first+2 ? 1 : 0)
                    +(z>=second-1 ? 1 : 0)+(z>=second+2 ? 1 : 0);
            int y=kind==RISING_ELBOWS ? steps : kind==DOWNHILL_HOOK ? 4-steps : 0;
            int width=switch (kind) {
                case KEYHOLE, CLIFF_WALK -> z<2 || z>second+1 ? 1 : 0;
                case ICE_HAIRPIN -> 1;
                default -> shoulder;
            };
            boolean cross=Math.abs(z-first)<=width || Math.abs(z-second)<=width;
            int roof=y+(kind==KEYHOLE && z%5<3 ? 2 : 4);
            for (int r=-4; r<=across+4; r++) {
                int x=sign*r;
                boolean onPath=Math.abs(r)<=width && (z<=first+width || z>=second-width)
                        || Math.abs(r-across)<=width && z>=first-width && z<=second+width
                        || r>=-width && r<=across+width && cross;
                if (room) {
                    boolean obstacle=z>first && z<second && r>=-2 && r<cut
                            || z>=first-3 && z<=first-2 && r>=2 && r<=cut+1;
                    if (obstacle && kind==QUARRY_RIM) continue;
                    c.fill(x,-1,z,x,obstacle ? 3 : -1,z,STONE);
                } else if (onPath) {
                    if (kind==GLACIER_STOP && z>end) continue;
                    Material mat=STONE;
                    if (kind==ICE_HAIRPIN && z>=2 && z<=second+1) mat=PACKED_ICE;
                    if (kind==GLACIER_STOP && z>=second-1) mat=BLUE_ICE;
                    c.fill(x,-1,z,x,y-1,z,mat);
                    if (tunnel) c.world.put(x,roof,z,STONE);
                } else if (tunnel) c.fill(x,-1,z,x,roof,z,STONE);
            }
            if (z<0 || z>end) continue;
            point(z>first && z<=second ? sign*across : 0,y,z);
            if (z==first) for (int i=1; i<=across; i++) point(sign*i,y,z);
            if (z==second) for (int i=across-1; i>=0; i--) point(sign*i,y,z);
        }
    }

    /** Two independent run-ups. A gap is a single long guide edge, with
     * flat full-width takeoff and landing surfaces before a change of bearing. */
    private void gaps() {
        int first=rnd.nextInt(5,9), second=end-rnd.nextInt(5,8);
        int a=kind==BROKEN_SPAN ? 3 : rnd.nextInt(1,3);
        int b=kind==BROKEN_SPAN ? 2 : rnd.nextInt(1,3);
        int offset=kind==OFFSET_LANDING ? sign*2 : 0;
        int recovery=rnd.nextInt(2,4);
        int narrow=rnd.nextInt(2);
        for (int z=-3; z<=end+3; z++) {
            boolean gap=z>=first && z<first+a || z>=second && z<second+b;
            int x=sign*Math.min(Math.abs(offset),Math.max(0,z-first-a-1));
            int y=0;
            if (kind==PIT_ISLANDS) y=z<first ? 2 : z<second ? 1 : 0;
            if (kind==RECOVERY_DITCH && (z>=0 && z<recovery || gap)) y=-1;
            if (gap && kind!=RECOVERY_DITCH) continue;
            int half=switch (kind) {
                case BROKEN_SPAN -> z<2 ? 1 : narrow;
                case PIT_ISLANDS -> z>=first && z<second ? 1 : 2;
                case OFFSET_LANDING -> 1;
                default -> 2;
            };
            Material mat=STONE;
            if (kind==SLIME_LANDING && (z>=first+a && z<first+a+3 || z>=second+b && z<second+b+3)) mat=SLIME;
            if (kind==ICE_LIP && (z>=first-4 && z<first || z>=second-3)) mat=BLUE_ICE;
            if (kind==SOUL_LEAP && (z>=2 && z<first || z>=first+a+2 && z<second)) mat=SOUL_SOIL;
            c.fill(x-half,y-1,z,x+half,y-1,z,mat);
            if (kind==VAULT_JUMP) {
                int roof=z<first-3 || z>second+b+3 ? 2 : 5;
                c.fill(-2,roof,z,2,roof,z,STONE);
                for (int wall : new int[]{-3,3}) c.fill(wall,0,z,wall,roof,z,STONE);
            }
            if (z>=0 && z<=end && !gap) point(x,y,z);
        }
    }
}
