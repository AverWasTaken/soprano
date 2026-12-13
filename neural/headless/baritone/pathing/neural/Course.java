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
        ATTRIBUTES, ICE_PATCH, FOOTBRIDGE, CAVE_SLALOM, CAVE_STEPS, LADDER_EXIT, SHALLOW_WATER, WEB_RUN,
        SPRINT_CHAIN, MIXED_CEILING, CAVE_CHICANE, CAVERN, RIDGES, TWIN_GAP, LONG_GAP, NARROW_BEND,
        SOUL_TRANSITION, ICE_TRANSITION, BRAKING, TERRACES, LEDGE_STOP, OFFSET_ROUTE, LOW_STAIRS,
        CAVE_ASCENT, CAVE_DESCENT, TALUS, GALLERY, CAVE_TURNS, ICE_CORNER, LAVA_RIM, SWITCHBACK,
        SPEED_RUN, SPEED_CHANGE, SPEED_BEND, SPEED_TUNNEL, SLOW_RUN, BOOST_STEPS, FLOAT_STEPS, SLIME_PATCH,
        SOUL_SAND_PATCH, BOOT_PATCH, ICE_STOP, WEB_EXIT, CAVE_SHELF, MEANDER, PIT_BEND, OVERHANG,

        // IDs are persisted by the learner. Append here, never reorder the original 64.
        FOLDED_GALLERY, TALUS_SPINE, LOW_ARCHES, SLAB_FAULTS, ICE_GROTTO, SOUL_VAULT, SUNKEN_STEPS, PINCHED_RIDGE,
        NEEDLE_GATES, DOUBLE_BAFFLE, LOW_BAFFLE, ICE_WEAVE, HONEY_SLOTS, PILLAR_FIELD, DRY_TRENCH, STEP_GATES,
        KEYHOLE, RISING_ELBOWS, DOWNHILL_HOOK, CLIFF_WALK, ICE_HAIRPIN, ROCK_GARDEN, QUARRY_RIM, GLACIER_STOP,
        RECOVERY_DITCH, SLIME_LANDING, VAULT_JUMP, OFFSET_LANDING, ICE_LIP, SOUL_LEAP, PIT_ISLANDS, BROKEN_SPAN,
        NATURAL_OPEN, NATURAL_TUNNEL, NATURAL_ASCENT, NATURAL_DESCENT;

        boolean modifierLane() {
            return switch (this) {
                case SPEED_RUN, SPEED_CHANGE, SPEED_TUNNEL, SLOW_RUN, BOOST_STEPS, FLOAT_STEPS,
                        SLIME_PATCH, SOUL_SAND_PATCH, BOOT_PATCH, ICE_STOP, WEB_EXIT, OVERHANG -> true;
                default -> false;
            };
        }
    }
    static final Kind[] KINDS = Kind.values();
    static final int BASE_COUNT = Kind.OVERHANG.ordinal()+1;
    static final int FIRST_CAVE = Kind.NATURAL_OPEN.ordinal();
    // The ordinal is also a salt in Episode's per-lane RNG. Keep the legacy salts.
    enum Split {
        train, validation, test, challenge_train, challenge_validation, challenge_test, mixed,
        cave_train, cave_validation, cave_test, mixed_caves, cave_audit, cave_reserve;

        Split fold() {
            return switch (this) {
                case train, challenge_train, mixed, cave_train, mixed_caves -> train;
                case validation, challenge_validation, cave_validation -> validation;
                case test, challenge_test, cave_test -> test;
                case cave_audit, cave_reserve -> this;
            };
        }

        long seed() {
            return switch (fold()) {
                case cave_audit -> 493127;
                case cave_reserve -> 632873;
                case validation -> 372091;
                default -> 842653;
            };
        }
        int first() {
            return switch (this) {
                case challenge_train, challenge_validation, challenge_test -> BASE_COUNT;
                case cave_train, cave_validation, cave_test, cave_audit, cave_reserve -> FIRST_CAVE;
                default -> 0;
            };
        }
        int count() {
            return switch (this) {
                case train, validation, test -> BASE_COUNT;
                case challenge_train, challenge_validation, challenge_test -> FIRST_CAVE-BASE_COUNT;
                case cave_train, cave_validation, cave_test, cave_audit, cave_reserve -> KINDS.length-FIRST_CAVE;
                case mixed -> FIRST_CAVE;
                case mixed_caves -> KINDS.length;
            };
        }
        Kind kind(int lane) { return KINDS[first()+lane%count()]; }

        int lane(Kind kind, int round) {
            int index=kind.ordinal()-first();
            if (index<0 || index>=count()) throw new IllegalArgumentException(kind+" is outside split "+this);
            return round*count()+index;
        }

        Kind sample(SplittableRandom rng) {
            // Equal probability per curriculum, then uniform within that curriculum.
            if (this==mixed) return (rng.nextBoolean() ? train : challenge_train).sample(rng);
            if (this==mixed_caves) return (rng.nextInt(3)==0 ? cave_train : mixed).sample(rng);
            return KINDS[first()+rng.nextInt(count())];
        }
    }
    private static final Trials.Loadout[] EFFECTS = {NORMAL,SPEED_II,SLOWNESS,JUMP_II,SLOW_FALL,HUNGRY,BLIND,
            USE_ITEM,SWIFT_SNEAK_III,LOW_GRAVITY,LOW_DRAG,HIGH_STEP};
    final GridWorld world = new GridWorld(-18,-5,-5,40,16,45);
    final Guide guide = new Guide(48);
    Kind kind;
    Trials.Loadout kit;
    double low;
    int limit;
    private int soulLevel;
    private boolean soulActive;
    private double plainSpeed;
    private int speedChange;

    Body build(Kind type, SplittableRandom rnd, Split split) {
        return build(type,rnd,split,0);
    }

    Body build(Kind type, SplittableRandom rnd, Split split, int episodeLane) {
        kind = type;
        kit = NORMAL;
        soulLevel = 0;
        speedChange = 0;
        soulActive = false;
        world.clear();
        low = 0;
        split = split.fold();
        if (type.ordinal() >= FIRST_CAVE) {
            return CaveSet.build(this, rnd, split, episodeLane);
        }
        if (type.ordinal() >= BASE_COUNT) {
            Body b = new Challenge(this,rnd,split).build();
            soulLevel = b.soulSpeed;
            plainSpeed = b.walkSpeed;
            return b;
        }
        // Disjoint lengths on the straight courses. Also randomize where changes happen,
        // direction of turns, entry speed, lane offset, and the equipment profile.
        int length = switch (split) {
            case train -> 6 + 3*rnd.nextInt(5);
            case validation -> 7 + 3*rnd.nextInt(5);
            case test -> 8 + 3*rnd.nextInt(5);
            default -> throw new AssertionError(split);
        };
        int sign = rnd.nextBoolean() ? 1 : -1;
        int change = rnd.nextInt(3, length-1);
        int startX = 0;
        double startY = 0;
        guide.start(0.5,0,0.5);
        switch (kind) {
            case MEANDER, PIT_BEND -> {
                // The route zigzags across an open room. Some diagonals are
                // clear, others run straight over a pit with a safe way around.
                int n = 5 + split.ordinal() + 3*rnd.nextInt(2);
                int across = rnd.nextInt(4,8);
                fill(-10,-1,-3,10,-1,3*n+3,STONE);
                if (type == Kind.PIT_BEND) {
                    int edge = rnd.nextInt(1,across-1);
                    int left = Math.min(sign*edge, sign*(across-1));
                    int right = Math.max(sign*edge, sign*(across-1));
                    fill(left,-1,2,right,-1,n-1,AIR);
                    fill(-1,-1,n+1,1,-1,2*n-2,AIR);
                }
                for (int z=1; z<=n; z++) point(0,0,z);
                for (int i=1; i<=across; i++) point(sign*i,0,n);
                for (int z=n+1; z<=2*n; z++) point(sign*across,0,z);
                for (int i=across-1; i>=0; i--) point(sign*i,0,2*n);
                for (int z=2*n+1; z<=3*n; z++) point(0,0,z);
            }
            case CAVE_SHELF -> {
                // A raised side gallery. The turn comes just before or just
                // after the step. Coordinates and clearance vary independently.
                int bend = 5 + split.ordinal() + 3*rnd.nextInt(3);
                int span = rnd.nextInt(5,11), up = rnd.nextInt(-2,3), half = rnd.nextInt(1,3);
                int roof = rnd.nextInt(4,7);
                for (int z=-3; z<=bend+half; z++) {
                    for (int r=-half; r<=(z<bend-half ? half : span+3); r++) {
                        int height = up<=0 ? (z>=bend+up ? 1 : 0) : (r>=up && z>=bend-half ? 1 : 0);
                        fill(sign*r,-1,z,sign*r,height-1,z,STONE);
                        world.put(sign*r,roof,z,STONE);
                    }
                }
                for (int z=1; z<=bend; z++) point(0,z>=bend+up ? 1 : 0,z);
                for (int i=1; i<=span; i++) {
                    int y = i>=up ? 1 : 0;
                    if (up<=0) fill(sign*i,0,bend-half,sign*i,0,bend+half,STONE);
                    point(sign*i,y,bend);
                }
            }
            case CAVE_ASCENT, CAVE_DESCENT, TALUS, GALLERY -> {
                // A sequence of irregular terraces. A whole flight fits in view,
                // but steps can cluster faster than a player can chain jumps.
                int levels = rnd.nextInt(4,7);
                int top = type == Kind.CAVE_DESCENT ? levels : 0;
                startY = low = top;
                guide.start(0.5,top,0.5);
                int end = 22 + split.ordinal() + 3*rnd.nextInt(4);
                int next = rnd.nextInt(2,5), x = 0;
                int width = rnd.nextInt(1,4);
                int roof = rnd.nextInt(3,5);
                int target = 0;
                for (int z=-3; z<=end+3; z++) {
                    if (z == next && z <= end-2) {
                        switch (type) {
                            case CAVE_ASCENT -> top = Math.min(levels,top+1);
                            case CAVE_DESCENT -> top = Math.max(0,top-1);
                            default -> top += top <= -2 || (top < 3 && rnd.nextBoolean()) ? 1 : -1;
                        }
                        next += switch (type) {
                            case TALUS -> rnd.nextInt(1,5);
                            case GALLERY -> rnd.nextInt(4,8);
                            default -> rnd.nextInt(1,6);
                        };
                    }
                    // Keep a full shoulder to both sides of a diagonal.
                    if (type == Kind.GALLERY && z >= 3 && z < end-2) {
                        if (z%6 == 3) target = sign*rnd.nextInt(2,5)*((z/6)%2==0 ? 1 : -1);
                        x += Integer.signum(target-x);
                    }
                    int half = Math.max(width, type == Kind.GALLERY ? 2 : 0);
                    int left = x-half-rnd.nextInt(2), right = x+half+rnd.nextInt(2);
                    fill(left,-4,z,right,top-1,z,STONE);
                    fill(left-1,top,z,left-1,top+roof,z,STONE);
                    fill(right+1,top,z,right+1,top+roof,z,STONE);
                    fill(left,top+roof,z,right,top+roof,z,STONE);
                    low = Math.min(low,top);
                    if (z>0 && z<=end) point(x,top,z);
                }
            }
            case CAVE_TURNS, ICE_CORNER, LAVA_RIM, SWITCHBACK -> {
                // Short and long right-angle turns, some with enough room to
                // cut directly through. The rim must be followed even in air.
                int first=5+split.ordinal()+3*rnd.nextInt(3), across=rnd.nextInt(5,11);
                int last=rnd.nextInt(5,12);
                int width=type==Kind.LAVA_RIM ? 0 : rnd.nextInt(1,3);
                int height=type==Kind.CAVE_TURNS ? rnd.nextInt(2,5) : 5;
                boolean icy = type==Kind.ICE_CORNER;
                int maxZ=first+last+3;
                for (int z=-3; z<=maxZ; z++) {
                    for (int k=-4; k<=across+4; k++) {
                        boolean onPath = Math.abs(k)<=width && z<=first+width
                                || k>=-width && k<=across+width && Math.abs(z-first)<=width
                                || Math.abs(k-across)<=width && z>=first-width;
                        int x=sign*k;
                        if (onPath || icy) {
                            Material m=icy && z>=2 && z<first+last-2 ? PACKED_ICE : STONE;
                            world.put(x,-1,z,m);
                            if (type==Kind.CAVE_TURNS) world.put(x,height,z,STONE);
                        } else if (type==Kind.CAVE_TURNS) {
                            fill(x,-1,z,x,height,z,STONE);
                        } else if (type==Kind.LAVA_RIM) {
                            world.put(x,-1,z,LAVA);
                        }
                    }
                }
                for (int z=1; z<=first; z++) point(0,0,z);
                for (int i=1; i<=across; i++) point(sign*i,0,first);
                for (int z=1; z<=last; z++) point(sign*across,0,first+z);
            }
            case CAVE_CHICANE, CAVERN -> {
                // Stagger the gates independently of the turn points. Some
                // chambers have low sections and some have a full sprint lane.
                int gates=rnd.nextInt(2,5);
                int spacing=rnd.nextInt(5,8);
                int end=gates*spacing+rnd.nextInt(4,8);
                int roof=type == Kind.CAVERN ? 5 : 3;
                fill(-4,-1,-3,4,-1,end+3,STONE);
                fill(-4,roof,-3,4,roof,end+3,STONE);
                for (int wall : new int[]{-4,4}) fill(wall,0,-3,wall,roof-1,end+3,STONE);
                int x=0, z=0;
                for (int gate=1; gate<=gates; gate++) {
                    int lane=gate%2==1 ? sign : -sign;
                    int target=lane*rnd.nextInt(1,3);
                    int thick=rnd.nextInt(1,3);
                    int at=gate*spacing;
                    if (type==Kind.CAVE_CHICANE) {
                        fill(lane>0 ? -3 : 0,0,at,lane>0 ? 0 : 3,roof-1,at+thick-1,STONE);
                        if (rnd.nextBoolean()) fill(-3,2,at-3,3,2,at-1,STONE);
                    } else {
                        int reach=rnd.nextInt(0,2);
                        fill(-reach,0,at,reach,roof-1,at+thick-1,STONE);
                        target=lane*(reach+1);
                    }
                    // Leave one clear cell on both sides of a gate before
                    // turning. Add sideways steps where a diagonal cannot fit.
                    point(x,0,++z);
                    while (z<at-1) {
                        x+=Integer.signum(target-x);
                        point(x,0,++z);
                    }
                    while (x!=target) {
                        x+=Integer.signum(target-x);
                        point(x,0,z);
                    }
                    while (z<at+thick-1) point(x,0,++z);
                }
                point(x,0,++z);
                while (z<end) {
                    x-=Integer.signum(x);
                    point(x,0,++z);
                }
            }
            case OFFSET_ROUTE -> {
                // A rough planner route around an open chamber, sometimes
                // partially obstructed, with a shorter safe chord available.
                int n=rnd.nextInt(4,9), width=rnd.nextInt(3,7);
                fill(-9,-1,-3,9,-1,2*n+6,STONE);
                for (int z=1;z<=n;z++) point(0,0,z);
                for (int i=1;i<=width;i++) point(sign*i,0,n);
                for (int z=n+1; z<=2*n+2; z++) point(sign*width,0,z);
                if (rnd.nextBoolean()) fill(sign*2,0,n-3,sign*2,3,n-2,STONE);
            }
            case NARROW_BEND -> {
                int n=rnd.nextInt(5,12), w=rnd.nextInt(5,11);
                int half=rnd.nextInt(2);
                fill(-half,-1,-3,half,-1,n+half,STONE);
                fill(Math.min(0,sign*(w+2)),-1,n-half,Math.max(0,sign*(w+2)),-1,n+half,STONE);
                for (int i=1;i<=n;i++) point(0,0,i);
                for (int i=1;i<=w;i++) point(sign*i,0,n);
            }
            case OPEN_BEND, CAVE_BEND, SPEED_BEND -> {
                if (type == Kind.SPEED_BEND) {
                    kit = SPEED_II;
                    length = 16 + split.ordinal() + 3*rnd.nextInt(3);
                }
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
                switch (type) {
                    case SPEED_RUN, SPEED_TUNNEL -> kit = SPEED_II;
                    case SPEED_CHANGE -> {
                        kit = rnd.nextBoolean() ? NORMAL : SPEED_II;
                        speedChange = rnd.nextInt(8,45);
                    }
                    case SLOW_RUN -> kit = SLOWNESS;
                    case FLOAT_STEPS -> kit = SLOW_FALL;
                    case BOOST_STEPS -> kit = JUMP_II;
                    case WEB_EXIT -> kit = rnd.nextBoolean() ? WEAVING : NORMAL;
                    case BOOT_PATCH -> soulLevel = rnd.nextInt(1,4);
                    default -> {}
                }
                if (type.modifierLane()) {
                    length=17 + split.ordinal() + 3*rnd.nextInt(6);
                    change=rnd.nextInt(4,length-8);
                }
                if (type == Kind.OVERHANG) {
                    fill(-2,2,-2,2,3,change-3,STONE);
                    fill(-2,4,change-2,2,4,change+6,STONE);
                    fill(-2,2,change+7,2,3,length+2,STONE);
                }
                if (type == Kind.ATTRIBUTES) kit = EFFECTS[rnd.nextInt(EFFECTS.length)];
                if (type == Kind.SOUL_SPEED_RUN) kit = SOUL_SPEED_III;
                if (type == Kind.WEB_RUN && rnd.nextBoolean()) kit = WEAVING;
                if (type == Kind.SHALLOW_WATER && rnd.nextBoolean()) kit = DEPTH_STRIDER_III;
                if (type == Kind.SOUL_TRANSITION) soulLevel = rnd.nextInt(1,4);
                if (type == Kind.BRAKING) length = rnd.nextInt(1,4);
                if (type == Kind.SPRINT_CHAIN || type == Kind.MIXED_CEILING || type == Kind.RIDGES
                        || type == Kind.TWIN_GAP || type == Kind.SOUL_TRANSITION || type == Kind.ICE_TRANSITION
                        || type == Kind.TERRACES) length=20+rnd.nextInt(13);
                int gapLength = rnd.nextInt(1,3);
                if (type == Kind.LONG_GAP) {
                    length=Math.max(13,length);
                    change=rnd.nextInt(5,length-5);
                    gapLength=3;
                }
                if (type == Kind.TWIN_GAP) change=rnd.nextInt(4,7);
                int second=change+gapLength+rnd.nextInt(6,10);
                if (type == Kind.MIXED_CEILING) {
                    fill(-2,4,-3,2,4,length+3,STONE);
                    for (int z=rnd.nextInt(1,6); z<length; z+=rnd.nextInt(5,9)) {
                        fill(-2,rnd.nextInt(2,4),z,2,3,z+rnd.nextInt(2,5),STONE);
                    }
                }
                if (type == Kind.LOWER_SLAB && (rnd.nextBoolean() || split != Split.train)) change = length;
                if (type == Kind.GAP) change = Math.min(change,length-gapLength-1);
                if (type == Kind.RAISED_SLAB && rnd.nextBoolean()) change = length;
                if (type == Kind.CAVE_STEPS) {
                    length = Math.max(length,12);
                    change = rnd.nextInt(3,6);
                    fill(-1,4,-3,1,4,length+3,STONE);
                    for (int a : new int[]{-1,1}) fill(a,0,-3,a,3,length+3,STONE);
                }
                if (type == Kind.LOW_TUNNEL || type == Kind.SPEED_TUNNEL) {
                    fill(-2,2,-3,2,2,length+3,STONE);
                    for (int a : new int[]{-1,1}) fill(a,0,-3,a,1,length+3,STONE);
                }
                int half = type == Kind.FOOTBRIDGE ? 0 : 2;
                Material ice = rnd.nextBoolean() ? ICE : PACKED_ICE;
                int interval=rnd.nextInt(3,7);
                boolean lip=type==Kind.LEDGE_STOP && rnd.nextBoolean();
                Material braking=type==Kind.BRAKING && rnd.nextInt(3)==0 ? ice : STONE;
                for (int z=-3; z<=length+3; z++) {
                    if ((type==Kind.GAP || type==Kind.TWIN_GAP || type==Kind.LONG_GAP)
                            && z>=change && z<change+gapLength) continue;
                    if (type==Kind.TWIN_GAP && z>=second && z<second+2) continue;
                    if (type==Kind.LEDGE_STOP && z>length) continue;
                    int top = 0;
                    double height = 0;
                    Material mat = STONE;
                    switch (type) {
                        case ICE_STOP -> { if (z>=change) mat=BLUE_ICE; }
                        case SLIME_PATCH -> { if (z>=interval && z<length-interval) mat=SLIME; }
                        case SOUL_SAND_PATCH, BOOT_PATCH -> {
                            if (z>=interval && z<length-interval) { mat=SOUL_SAND; height=-0.125; }
                        }
                        case WEB_EXIT -> { if (z==1 || z==change) fill(-2,0,z,2,1,z,COBWEB); }
                        case BOOST_STEPS, FLOAT_STEPS, OVERHANG -> {
                            if (z>=change && z<change+5) top=1;
                            height=top;
                        }
                        case RIDGES -> {
                            if (z>=3) top=((z-3)/interval+1)%2;
                            height=top;
                        }
                        case TERRACES -> {
                            int level=z<3 ? 0 : (z-3)/interval%4;
                            top=level==0 ? 0 : 1;
                            if (level%2!=0) mat=SLAB;
                            height=top-(mat==SLAB ? 0.5 : 0);
                        }
                        case LEDGE_STOP -> { if (z==length && lip) { mat=SLAB; height=-0.5; } }
                        case LOW_STAIRS -> {
                            top=Math.max(0,Math.min(4,z-2));
                            if (z>=3 && z<=6) mat=STAIRS;
                            height=top;
                            fill(-2,top+3,z,2,top+3,z,STONE);
                        }
                        case SOUL_TRANSITION -> { if (z>=interval && z<length-interval) mat=SOUL_SOIL; }
                        case ICE_TRANSITION -> {
                            if (z>=interval && z<interval*2) mat=ice;
                            if (z>=interval*2+1 && z<length-3) mat=BLUE_ICE;
                        }
                        case BRAKING -> mat=braking;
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
        if (soulLevel > 0) b.soulSpeed = soulLevel;
        plainSpeed = b.walkSpeed;
        b.x = startX+0.5+rnd.nextDouble(-0.195,0.195);
        b.y = startY;
        b.z = 0.5+rnd.nextDouble(-0.21,0.21);
        b.vx = rnd.nextDouble(-0.016,0.016);
        b.vy = -b.gravity * b.airDrag(0.98f);
        b.vz = rnd.nextDouble(0,0.105);
        b.ground = b.vertical = true;
        b.sprintAllowed = type == Kind.GAP || type==Kind.LONG_GAP || type==Kind.TWIN_GAP || rnd.nextInt(15)!=0;
        if (type==Kind.BRAKING) {
            b.z=guide.z(guide.last())-rnd.nextDouble(-0.32,0.93);
            b.vx=rnd.nextDouble(-0.08,0.08);
            b.vz=rnd.nextDouble(-0.05,0.25);
        }
        if (type==Kind.SPRINT_CHAIN || type==Kind.MIXED_CEILING || type==Kind.OFFSET_ROUTE) {
            b.x+=rnd.nextDouble(-0.24,0.24);
            b.vz=rnd.nextDouble(0,0.18);
            b.vx=rnd.nextDouble(-0.08,0.08);
        }
        limit = (int)(guide.length()*(type == Kind.WEB_RUN || type == Kind.WEB_EXIT
                || type == Kind.SLIME_RUN || kit == USE_ITEM ? 33 : 14) + 90);
        return b;
    }

    // Approximate server attribute updates on the next tick. An already
    // active Soul Speed modifier survives while airborne.
    void updateEquipment(Body b) {
        if (speedChange > 0 && --speedChange == 0) {
            b.walkSpeed = kit == SPEED_II ? 0.1f : 0.1f * (1 + 2 * (double)0.2f);
        }
        if (soulLevel==0) return;
        boolean onSoul=world.at((int)Math.floor(b.x),(int)Math.floor(b.y-0.500001f),(int)Math.floor(b.z)).soul();
        soulActive=onSoul || soulActive && !b.ground;
        b.walkSpeed=plainSpeed+(soulActive ? 0.0405+0.0105*(soulLevel-1) : 0);
        b.efficiency=soulActive ? 1 : 0;
    }

    boolean pendingSpeedChange() { return speedChange>0; }

    void point(int x, double y, int z) { guide.add(x+0.5,y,z+0.5); }

    void fill(int x0,int y0,int z0,int x1,int y1,int z1,Material m) {
        for (int x=x0;x<=x1;x++) for (int z=z0;z<=z1;z++) for (int y=y0;y<=y1;y++) world.put(x,y,z,m);
    }
}
