/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import java.util.SplittableRandom;
import static baritone.pathing.neural.Material.*;
import static baritone.pathing.neural.Trials.Loadout.*;

/** Procedural curricula. The route describes a traversable suggestion and a precise end, never the required trajectory. */
final class Course {
    enum Kind {
        FLAT, DIAGONAL, OPEN_BEND, CAVE_BEND, LOW_TUNNEL, LOWER_SLAB, RAISED_SLAB, ASCEND, DESCEND,
        STAIRS, GAP, ICE_RUN, BLUE_ICE_RUN, SLIME_RUN, HONEY_RUN, SOUL_SAND_RUN, SOUL_SPEED_RUN,
        ATTRIBUTES, ICE_PATCH, FOOTBRIDGE, CAVE_SLALOM, CAVE_STEPS, LADDER_EXIT, SHALLOW_WATER, WEB_RUN
    }
    enum Split { train, validation, test }
    static final Kind[] KINDS = Kind.values();
    private static final Trials.Loadout[] EFFECTS = {NORMAL,SPEED_II,SLOWNESS,JUMP_II,SLOW_FALL,HUNGRY,BLIND,
            USE_ITEM,SWIFT_SNEAK_III,LOW_GRAVITY,LOW_DRAG,HIGH_STEP};
    final GridWorld world = new GridWorld(-18,-5,-5,40,16,34);
    final Guide guide = new Guide(48);
    Kind kind;
    Trials.Loadout kit;
    double low;
    int limit;

    Body build(Kind type, SplittableRandom rnd, Split split) {
        kind = type;
        kit = NORMAL;
        world.clear();
        low = 0;
        // Disjoint lengths on the straight courses. Also randomize where changes happen,
        // direction of turns, entry speed, lane offset, and the equipment profile.
        int length = switch (split) {
            case train -> 6 + 3*rnd.nextInt(5);
            case validation -> 7 + 3*rnd.nextInt(5);
            case test -> 8 + 3*rnd.nextInt(5);
        };
        int sign = rnd.nextBoolean() ? 1 : -1;
        int change = rnd.nextInt(3, length-1);
        int startX = 0;
        double startY = 0;
        guide.start(0.5,0,0.5);
        switch (kind) {
            case OPEN_BEND, CAVE_BEND -> {
                int end = Math.min(11,Math.max(4, length/2 + rnd.nextInt(-1,2)));
                int bend = length-end;
                fill(-14,-1,-3,14,-1,bend+4,STONE);
                if (type == Kind.CAVE_BEND) {
                    // L-shaped tunnel. The inside corner is an actual wall, not just a waypoint.
                    int half = rnd.nextInt(2);
                    int ceiling = 2 + rnd.nextInt(3);
                    fill(-14,ceiling,-3,14,ceiling,bend+4,STONE);
                    int side = sign*(1+half);
                    fill(Math.min(side,sign*14),0,-3,Math.max(side,sign*14),ceiling-1,bend-1-half,STONE);
                    fill(-14,0,bend+1+half,14,ceiling-1,bend+1+half,STONE);
                    fill(-sign*(1+half),0,-3,-sign*(1+half),ceiling-1,bend+half,STONE);
                }
                for (int z=1; z<=bend; z++) point(0,0,z);
                for (int i=1; i<=end; i++) point(sign*i,0,bend);
            }
            case CAVE_SLALOM -> {
                int roof = rnd.nextInt(3,6);
                int spacing = rnd.nextInt(4,7);
                int end = 3*spacing+3;
                fill(-4,-1,-3,4,-1,end+3,STONE);
                fill(-4,roof,-3,4,roof,end+3,STONE);
                fill(-4,0,-3,-4,roof-1,end+3,STONE);
                fill(4,0,-3,4,roof-1,end+3,STONE);
                int x=0;
                for (int z=1; z<=end; z++) {
                    int gate = Math.min(3,z/spacing+1);
                    int lane = gate%2 == 1 ? sign : -sign;
                    if (z%spacing == 0) {
                        lane = -lane;
                        if (z == 3*spacing) lane = sign;
                        fill(lane > 0 ? -3 : 0,0,z,lane > 0 ? 0 : 3,roof-1,z,STONE);
                    }
                    int goalX = z > 3*spacing ? 0 : lane*2;
                    x += Integer.signum(goalX-x);
                    point(x,0,z);
                }
            }
            case DIAGONAL -> {
                int n = Math.min(15,length);
                fill(-17,-1,-3,17,-1,n+3,STONE);
                for (int i=1;i<=n;i++) point(sign*i,0,i);
            }
            case LADDER_EXIT -> {
                int rise = rnd.nextInt(2,6);
                fill(-1,-1,-2,1,-1,2,STONE);
                fill(-1,0,3,1,rise-1,11,STONE);
                fill(0,0,2,0,rise-1,2,LADDER);
                point(0,0,1); point(0,0,2);
                for (int i=1;i<=rise;i++) point(0,i,2);
                for (int i=3;i<=8;i++) point(0,rise,i);
            }
            default -> {
                if (type == Kind.ATTRIBUTES) kit = EFFECTS[rnd.nextInt(EFFECTS.length)];
                if (type == Kind.SOUL_SPEED_RUN) kit = SOUL_SPEED_III;
                if (type == Kind.WEB_RUN && rnd.nextBoolean()) kit = WEAVING;
                if (type == Kind.SHALLOW_WATER && rnd.nextBoolean()) kit = DEPTH_STRIDER_III;
                int gapLength = rnd.nextInt(1,3);
                if (type == Kind.LOWER_SLAB && (rnd.nextBoolean() || split != Split.train)) change = length;
                if (type == Kind.GAP) change = Math.min(change,length-gapLength-1);
                if (type == Kind.RAISED_SLAB && rnd.nextBoolean()) change = length;
                if (type == Kind.CAVE_STEPS) {
                    length = Math.max(length,12);
                    change = rnd.nextInt(3,6);
                    fill(-1,4,-3,1,4,length+3,STONE);
                    for (int a : new int[]{-1,1}) fill(a,0,-3,a,3,length+3,STONE);
                }
                if (type == Kind.LOW_TUNNEL) {
                    fill(-2,2,-3,2,2,length+3,STONE);
                    for (int a : new int[]{-1,1}) fill(a,0,-3,a,1,length+3,STONE);
                }
                int half = type == Kind.FOOTBRIDGE ? 0 : 2;
                Material ice = rnd.nextBoolean() ? ICE : PACKED_ICE;
                for (int z=-3; z<=length+3; z++) {
                    if (type == Kind.GAP && z>=change && z<change+gapLength) continue;
                    int top = 0;
                    double height = 0;
                    Material mat = STONE;
                    switch (type) {
                        case LOWER_SLAB -> { if (z>=change) { mat=SLAB; height=-0.5; } }
                        case RAISED_SLAB -> { if (z>=change) { mat=SLAB; height=0.5; top=1; } }
                        case STAIRS -> {
                            top = Math.max(0,Math.min(4,z-2));
                            if (z>=3 && z<=6) mat=STAIRS;
                            height=top;
                        }
                        case ASCEND -> { if (z>=change) top=1; height=top; }
                        case DESCEND -> { if (z>=change) top=-1; height=top; }
                        case CAVE_STEPS -> { if (z>=change && z<change+5) top=1; height=top; }
                        case ICE_RUN -> mat=ice;
                        case BLUE_ICE_RUN -> mat=BLUE_ICE;
                        case ICE_PATCH -> { if (z>=change-1 && z<change+4) mat=ice; }
                        case SLIME_RUN -> mat=SLIME;
                        case HONEY_RUN -> { mat=HONEY; height=-0.0625; }
                        case SOUL_SAND_RUN, SOUL_SPEED_RUN -> { mat=SOUL_SAND; height=-0.125; }
                        case SHALLOW_WATER -> { if (z>=2 && z<length-2) fill(-2,0,z,2,0,z,WATER); }
                        case WEB_RUN -> { if (z==change) fill(-2,0,z,2,1,z,COBWEB); }
                        default -> {}
                    }
                    fill(-half,top-1,z,half,top-1,z,mat);
                    if (z==0) {
                        startY=height;
                        guide.start(0.5,startY,0.5);
                    } else if (z>0 && z<=length) point(0,height,z);
                    low = Math.min(low,height);
                }
            }
        }
        Body b = new Body();
        Loadouts.apply(b,kit);
        b.x = startX+0.5+rnd.nextDouble(-0.195,0.195);
        b.y = startY;
        b.z = 0.5+rnd.nextDouble(-0.21,0.21);
        b.vx = rnd.nextDouble(-0.016,0.016);
        b.vy = -b.gravity * b.airDrag(0.98f);
        b.vz = rnd.nextDouble(0,0.105);
        b.ground = b.vertical = true;
        b.sprintAllowed = type == Kind.GAP || rnd.nextInt(15)!=0;
        limit = (int)(guide.length()*(type == Kind.WEB_RUN || type == Kind.SLIME_RUN || kit == USE_ITEM ? 33 : 14) + 90);
        return b;
    }

    private void point(int x, double y, int z) { guide.add(x+0.5,y,z+0.5); }

    private void fill(int x0,int y0,int z0,int x1,int y1,int z1,Material m) {
        for (int x=x0;x<=x1;x++) for (int z=z0;z<=z1;z++) for (int y=y0;y<=y1;y++) world.put(x,y,z,m);
    }
}
