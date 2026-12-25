/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import baritone.pathing.sim.BoxList;

import static baritone.pathing.neural.Material.*;

/**
 * Test the chosen input on a copy of the measured player before taking a step.
 * A successful proposal always has an exit: release the keys, or finish the
 * crossing at the same bearing and then release. Includes slide after landing.
 */
public final class MotionGuard {
    public enum Exit { RELEASE, CARRY, CUSHION, BRAKE, STEP, REJECT }
    private static final Keys CROUCH = new Keys(0,0,false,false,true,0,0);
    private final MotionWorld world;
    private final MotionSim sim;
    private final BoxList boxes = new BoxList();
    private double stopX, stopY, stopZ;
    private boolean clippedJump;
    private final boolean allowSecondStep;
    private final Guide original;
    private final Passages passages;
    private final int plannedDropLimit;
    private static final double HALF = 0.3f - 1e-6;
    private static final double MAX_DROP = 1.1251;
    private static final int HORIZON = 64;
    private static final int[] RUN_OFFSETS = {0,-15,15,-30,30};

    public MotionGuard(MotionWorld world) {
        this(world,true);
    }

    public MotionGuard(MotionWorld world, boolean allowSecondStep) {
        this(world,allowSecondStep,null);
    }

    public MotionGuard(MotionWorld world, boolean allowSecondStep, Guide original) {
        this(world,allowSecondStep,original,0);
    }

    public MotionGuard(MotionWorld world, boolean allowSecondStep, Guide original, int plannedDropLimit) {
        this(world,allowSecondStep,original,plannedDropLimit,null);
    }

    public MotionGuard(MotionWorld world, boolean allowSecondStep, Guide original, int plannedDropLimit, Passages passages) {
        this.world = world;
        this.allowSecondStep = allowSecondStep;
        this.original = original;
        this.passages=passages;
        this.plannedDropLimit = Math.min(3,plannedDropLimit);
        sim = new MotionSim(world);
    }

    /** Same live terrain and permissions, separate scratch state for drawing. */
    MotionGuard fork() {
        return new MotionGuard(world,allowSecondStep,original,plannedDropLimit,passages);
    }

    public Exit assess(Body actual, Keys proposed, float cameraYaw, double lastFloor, Guide guide) {
        stopX = stopY = stopZ = Double.NaN;
        if (passages!=null && !passages.intact()) return Exit.REJECT;
        if (project(actual,proposed,cameraYaw,lastFloor,guide,Exit.RELEASE)) return Exit.RELEASE;
        if (passages!=null && proposed.forward()>0 && !proposed.jump() && !proposed.sneak()) {
            // The top of a ladder can catch the front of the player's box
            // before the center clears the shaft. Require enough consecutive
            // forward input to stop on real floor at the exit height.
            double top=passages.exitHeight(actual);
            if (Double.isFinite(top)) {
                for (int t=2;t<=8;t++) {
                    if (project(actual,proposed,cameraYaw,lastFloor,guide,Exit.STEP,t)
                            && stopY==top && !onShaft(stopX,stopY,stopZ)) return Exit.STEP;
                }
            }
        }
        if (proposed.jump() || !actual.ground) {
            if (proposed.forward() > 0 && project(actual,proposed,cameraYaw,lastFloor,guide,Exit.CARRY)) return Exit.CARRY;
            if (project(actual,proposed,cameraYaw,lastFloor,guide,Exit.CUSHION)) return Exit.CUSHION;
        } else if (proposed.forward()>0 && launching(guide) && project(actual,proposed,cameraYaw,lastFloor,guide,Exit.BRAKE)) {
            return Exit.BRAKE;
        } else if (proposed.forward()>0 && !proposed.sneak() && plannedDropLimit>=2) {
            int i=guide.index();
            double drop=lastFloor-guide.y(i+1);
            // One tap may stop with the player's center just past the lip,
            // before the back of their box leaves the upper ledge. Accept
            // a longer press only if it clears the edge and coasts to rest
            // on the actual lower landing. Recheck from live velocity.
            if (guide.y(i)==lastFloor && drop>=2 && drop<=plannedDropLimit) {
                for (int t=2;t<=5;t++) {
                    if (project(actual,proposed,cameraYaw,lastFloor,guide,Exit.STEP,t)
                            && stopY==guide.y(i+1)) return Exit.STEP;
                }
            }
        }
        return Exit.REJECT;
    }

    /**
     * At a lip a cautious walking prediction can cost the sprint before
     * the first step. Compare the network's straight running
     * choice over the next several ticks. A slower input stays available
     * if its running alternative has no safe landing and stop.
     */
    public Action downhill(Body b,Frame f,Guide guide,float[] scores) {
        if (!b.ground || !b.sprint || !b.canSprint() || !b.downhillAllowed || b.water || b.climbing
                || b.horizontal || b.crouch || b.useSpeed!=1 || (b.y!=f.y[0] && b.y-f.y[0]!=1)
                || (f.floor!=STONE && f.floor!=AIR)
                || f.dropIn>2.25 || f.count<4 || f.remaining<4.5 || f.riseIn<4.5 || f.gapIn<4.5
                || f.nearLava || f.forwardSpeed<.07 || Math.abs(f.sideSpeed)>.04) return null;
        int ledge=0;
        for (int i=1;i<=4 || ledge!=0 && i<=ledge+3;i++) {
            if (i>f.count || guide.corner(guide.index()+i) || guide.shallow(guide.index()+i)) return null;
            double x=f.x[i]-f.x[i-1],z=f.z[i]-f.z[i-1],dy=f.y[i-1]-f.y[i];
            if (dy!=0 && dy!=1) {
                // A walk-off needs one explicit fall followed by flat ground.
                // Never combine it with a second descent or a gap.
                if (ledge!=0 || dy<2 || dy>plannedDropLimit || dy!=Math.floor(dy)
                        || b.y!=f.y[i-1] || !b.safeFall(dy,20)) return null;
                ledge=i;
            }
            if (ledge!=0 && f.y[i]!=f.y[ledge] || x*f.ux+z*f.uz<.98 || Math.abs(x*f.uz-z*f.ux)>.01
                    || Flight.floorAt(world,f.x[i],f.y[i],f.z[i])!=STONE) return null;
        }
        Action best=Action.ALL[0];
        for (Action a:Action.ALL) if (scores[a.ordinal()]>scores[best.ordinal()]) best=a;
        if (best!=Action.WALK && best!=Action.COAST) return null;
        Action run=scores[Action.SPRINT.ordinal()]>=scores[Action.LINE.ordinal()] ? Action.SPRINT:Action.LINE;
        if (!Float.isFinite(scores[run.ordinal()])) return null;
        Keys k=run.keys(f,b);
        if (Math.abs(Math.IEEEremainder(k.yaw()-Frame.angle(f.ux,f.uz,0,1),360))>12) return null;
        // Simulate an uninterrupted run through the lip. In addition,
        // assess() will still check the actual input with rounded yaw.
        if (ledge!=0) {
            return project(b,k,k.yaw(),b.y,guide,Exit.STEP,20,true)
                    && stopY==f.y[ledge] ? run:null;
        }
        for (int n=3;n<=10;n++) {
            if (project(b,k,k.yaw(),b.y,guide,Exit.STEP,n) && stopY<b.y && stopY>=b.y-2) return run;
        }
        return null;
    }

    /**
     * A release can stop just short of a corner even though the next stride
     * will catch it and cancel sprint. Check four forward ticks and the full
     * slide. If the turn is early, try carrying the incoming bearing a little
     * longer. The driver still checks the single input with actual mouse aim.
     */
    public Keys steadyRun(Body b,Frame f,Guide guide,double floor,Action pick,float camera) {
        boolean slower=pick==Action.WALK || pick==Action.COAST || b.horizontal && pick==Action.HOP;
        if (!slower && pick!=Action.LINE && pick!=Action.SPRINT) return null;
        if (!b.canSprint() || !b.sprint && !b.horizontal || !b.previousForward
                || b.crouch || b.previousSneak || b.water || b.climbing || b.useSpeed!=1
                || !b.ground && b.vy>-.1 || f.nearLava || f.count<4 || f.remaining<4
                || f.gapIn<4 || f.dropIn<4 || f.riseIn<4 || f.speed<.07) return null;
        // After a diagonal over a recessed shoulder the centre can be
        // inside the corridor while the trailing side still overlaps a wall.
        boolean entering=b.ground && !b.horizontal && pick==Action.SPRINT
                && Math.abs(f.side)>.19 && Math.abs(f.sideSpeed)>.065 && f.side*f.sideSpeed>0;
        if (!entering && !slower && b.ground && !b.horizontal && f.line>=3) return null;
        // Only ordinary level runouts. Leave planned turns, takeoffs and
        // precise landings to their own policies, including deliberate brakes.
        for (int i=1;i<=4;i++) {
            double dx=f.x[i]-f.x[i-1],dz=f.z[i]-f.z[i-1];
            if (f.y[i]!=floor || guide.corner(guide.index()+i) || guide.shallow(guide.index()+i)
                    || dx*f.ux+dz*f.uz<.5 || Flight.floorAt(world,f.x[i],floor,f.z[i])!=STONE) return null;
        }
        float incoming=Frame.angle(b.vx,b.vz,f.ux,f.uz);
        float ahead=Frame.angle(f.x[4]-b.x,f.z[4]-b.z,f.ux,f.uz);
        if (entering && !clearRun(b,pick.keys(f,b),camera,floor,guide)) {
            // The next tick turns down the lane. Holding the correction
            // for all four ticks would instead hit the opposite wall.
            Keys along=new Keys(1,0,false,true,false,Frame.angle(f.ux,f.uz,0,1),0);
            // A wider entry may need to reach the lane centre sooner.
            for (int i=0;i<2;i++) {
                float yaw=i==0 ? Frame.angle(f.x[1]-b.x,f.z[1]-b.z,f.ux,f.uz)
                        : Frame.angle(.5*f.ux+f.side*f.uz,.5*f.uz-f.side*f.ux,f.ux,f.uz);
                Keys exit=new Keys(1,0,false,true,false,yaw,0);
                if (project(b,exit,camera,floor,guide,Exit.RELEASE,4,true,along)
                        && project(b,exit,camera,floor,guide,Exit.RELEASE,1,true)) return exit;
            }
        }
        if (Math.abs(Math.IEEEremainder(incoming-ahead,360))>45) return null;
        Keys run=(slower ? Action.LINE:pick).keys(f,b);
        // A flush wall hides the longer sightline until the first stride
        // away from it. The short bearing still has to pass the full check.
        if (slower && (Math.abs(Math.IEEEremainder(incoming-run.yaw(),360))>15
                || f.line<3 && !b.horizontal)) return null;
        if (clearRun(b,run,camera,floor,guide)) return slower ? run:null;
        for (int offset:RUN_OFFSETS) {
            // On the ground the incoming velocity can already point into
            // the wall. Widen the correction away from it.
            float yaw=(b.ground && offset!=0 ? run.yaw():incoming)+offset;
            if (Math.abs(Math.IEEEremainder(yaw-ahead,360))>55) continue;
            Keys steer=new Keys(1,0,false,true,false,yaw,0);
            if (clearRun(b,steer,camera,floor,guide)) return steer;
        }
        return null;
    }

    private boolean clearRun(Body b,Keys run,float camera,double floor,Guide guide) {
        // A single stride may still coast off a lip even when holding
        // forward for all four would pull the player back onto the lane.
        return project(b,run,camera,floor,guide,Exit.RELEASE,4,true)
                && (!b.ground || project(b,run,camera,floor,guide,Exit.RELEASE,1,true));
    }

    /** True if the last accepted takeoff would lose its speed against a wall. */
    public boolean clippedJump() { return clippedJump; }

    /** Valid after a successful assessment. Includes the slide following the proposed input. */
    public double stopError(Guide guide) {
        return Math.hypot(stopX-guide.x(guide.last()),stopZ-guide.z(guide.last()));
    }

    /**
     * Check the last assessment, including the effective camera rotation.
     * A turn can leave the cursor two edges back while the player already
     * has the momentum to finish. Require a supported stop at goal height.
     */
    public boolean stopsAtGoal(Exit plan, Guide guide) {
        return plan==Exit.RELEASE
                && Math.abs(stopY-guide.y(guide.last())) <= 0.075 && stopError(guide) <= 0.32;
    }

    /**
     * After assessing a coast, aim one input from the predicted rest point
     * toward the center. Braking along the velocity cannot remove a sideways
     * offset. This is a proposal only. Recheck the actual rotation and slide.
     */
    public Keys steerAfterCoast(Body actual, Guide guide) {
        if (!actual.ground || !Double.isFinite(stopX) || Math.abs(stopY-guide.y(guide.last()))>0.075) return null;
        Material floor=world.at(block(actual.x),block(actual.y-0.500001f),block(actual.z));
        if (floor!=ICE && floor!=PACKED_ICE && floor!=BLUE_ICE) return null;
        double dx=guide.x(guide.last())-stopX, dz=guide.z(guide.last())-stopZ;
        return new Keys(1,0,false,actual.canSprint(),false,Frame.angle(dx,dz,0,1),0);
    }

    public Keys goalBrake(Body actual, Guide guide) {
        double x = stopX-guide.x(guide.last()), z = stopZ-guide.z(guide.last());
        double speed = Math.hypot(actual.vx,actual.vz);
        // On blue ice even 0.03 blocks/tick can carry a player out of a
        // goal they have already entered. Skip small corrections only when
        // the projected stop stays on the destination block.
        boolean outside = block(stopX)!=block(guide.x(guide.last())) || block(stopZ)!=block(guide.z(guide.last()));
        if (speed<=0.04 && !outside || actual.vx*x + actual.vz*z <= 0.34*speed) return null;
        // Even at low speed the drift may be sideways or backwards.
        float yaw=(float)Math.toDegrees(Math.atan2(-actual.vx,actual.vz));
        return new Keys(-1,0,false,false,false,yaw,0);
    }

    /**
     * After a fast approach, a second identical input can be necessary.
     * Releasing immediately must already be safe. This projection does not
     * commit a future input. The client will reassess the next measured tick.
     */
    public boolean canAlignTwice(Exit first, Body actual, Keys steer, float cameraYaw, double floor, Guide guide) {
        if (first!=Exit.RELEASE || steer.forward()<=0 || steer.jump() || !actual.ground) return false;
        double x=stopX, y=stopY, z=stopZ;
        boolean aligned=project(actual,steer,cameraYaw,floor,guide,Exit.RELEASE,2) && stopsAtGoal(Exit.RELEASE,guide);
        stopX=x;
        stopY=y;
        stopZ=z;
        return aligned;
    }

    private boolean project(Body actual, Keys proposed, float cameraYaw, double floor, Guide guide, Exit exit) {
        return project(actual,proposed,cameraYaw,floor,guide,exit,1);
    }

    private boolean project(Body actual, Keys proposed, float cameraYaw, double floor, Guide guide, Exit exit, int pressTicks) {
        return project(actual,proposed,cameraYaw,floor,guide,exit,pressTicks,false);
    }

    private boolean project(Body actual, Keys proposed, float cameraYaw, double floor, Guide guide, Exit exit,
                            int pressTicks,boolean checkRun) {
        return project(actual,proposed,cameraYaw,floor,guide,exit,pressTicks,checkRun,proposed);
    }

    private boolean project(Body actual, Keys proposed, float cameraYaw, double floor, Guide guide, Exit exit,
                            int pressTicks,boolean checkRun,Keys following) {
        Body b = actual.copy();
        clippedJump=false;
        sim.reset(b);
        Keys airborne = switch (exit) {
            case CARRY -> new Keys(1,0,false,proposed.sprint(),false,proposed.yaw(),0);
            case CUSHION -> CROUCH;
            default -> Keys.NONE;
        };
        double apex = b.y + Math.max(0,b.fallDistance);
        boolean stream=passages!=null && passages.current();
        // Depth Strider increases drag on release. At the edge of a
        // stream even a full second of drift can move less than a tenth
        // of a block. Keep simulating until supported rest or a refusal.
        int limit=stream ? 800 : HORIZON;
        for (int t=0; t<limit; t++) {
            Keys k = t < pressTicks ? (t==0 ? proposed : following) : b.ground ? Keys.NONE : airborne;
            if (t==1 && exit==Exit.BRAKE) {
                if (!b.ground || b.vx*b.vx+b.vz*b.vz < 0.01) return false;
                k = new Keys(-1,0,false,false,false,Frame.angle(b.vx,b.vz,0,1),0);
            }
            if (!k.sprint()) b.sprint = false;
            double x=b.x, y=b.y, z=b.z;
            sim.step(k,cameraYaw);
            if (checkRun) {
                if (b.horizontal || b.water || b.climbing) return false;
                if (exit==Exit.RELEASE) {
                    if (b.ground && b.y!=floor || Flight.floorAt(world,b.x,floor,b.z)!=STONE) return false;
                } else if (b.ground && b.y<floor) {
                    // Keep sprint until touchdown, then check the entire slide.
                    pressTicks=0;
                }
            }
            if (proposed.jump() && actual.ground && b.horizontal && !b.minor) clippedJump=true;
            apex = Math.max(apex,b.y);
            boolean ladder=onLadder(b);
            if (b.y < floor-3.0001 || !b.safeFall(apex-b.y,t+1) || b.water && !wading(b,x,y,z) || b.lava || b.climbing && !ladder
                    || !clear(x,y,z,b,floor)) return false;
            if (ladder) {
                // Releasing the controls must slide down to the supported
                // foot of this same ladder or stand on the top rung.
                if (b.climbing) floor=apex=b.y;
                if (!b.ground || exit==Exit.STEP && t<pressTicks && b.y==passages.exitHeight(b)) continue;
            }
            if (!supported(guide,b,floor)) return false;
            if (!b.ground) continue;
            if (b.vy > 0) return false; // a bounce is a new flight
            floor = apex = b.y;
            // On ice the final few centimetres of drift still matter. Require
            // support on both sides of the projected rest point.
            if (t >= 1 && b.vx*b.vx + b.vz*b.vz < 9e-6) {
                if (stream && (b.water || wading(b))
                        && (t<pressTicks || Math.abs(b.x-x)+Math.abs(b.z-z)>1e-7)) continue;
                if (!stable(b.x-0.1,b.y,b.z-0.1) || !stable(b.x-0.1,b.y,b.z+0.1)
                        || !stable(b.x+0.1,b.y,b.z-0.1) || !stable(b.x+0.1,b.y,b.z+0.1)) return false;
                if (!recoverable(b,guide)) return false;
                stopX=b.x;
                stopY=b.y;
                stopZ=b.z;
                return true;
            }
        }
        return false;
    }

    boolean clear(double x, double y, double z, Body b, double floor) {
        return clear(x,y,z,b,floor,false);
    }

    // The planner can request a parkour jump between two dry banks.
    // The low layer of the swept box may then include liquid. The
    // player must clear it entirely, on a supported shallow channel.
    private boolean overCurrent(int x,int y,int z) {
        if (original==null || !Passages.stream(world,x,y,z)) return false;
        for (int i=1;i<=original.last();i++) {
            if (original.shallow(i) || original.y(i-1)!=y+1 || original.y(i)!=y+1) continue;
            int ax=block(original.x(i-1)),az=block(original.z(i-1));
            int bx=block(original.x(i)),bz=block(original.z(i));
            if (ax==bx && x==ax && (z-az)*(z-bz)<0 || az==bz && z==az && (x-ax)*(x-bx)<0) return true;
        }
        return false;
    }

    boolean clear(double x, double y, double z, Body b, double floor,boolean plannedFlight) {
        return clear(x,y,z,b,floor,plannedFlight,false);
    }

    // overPuddles: a lake under one shoe is scenery. wet socks at worst
    boolean clear(double x, double y, double z, Body b, double floor,boolean plannedFlight,boolean overPuddles) {
        if (original!=null && original.lateralSquared(b.x,b.z)>Guide.MAX_DEVIATION*Guide.MAX_DEVIATION) return false;
        // Also inspect below the airborne footprint: never cut over a lava
        // seam, web, avoided cell, or unknown chunk even if the jump clears it.
        int bottom = block(Math.min(floor,Math.min(y,b.y))-1e-5);
        int top = block(Math.max(y,b.y)+1.8f-1e-5);
        int x0=block(Math.min(x,b.x)-HALF), x1=block(Math.max(x,b.x)+HALF);
        int z0=block(Math.min(z,b.z)-HALF), z1=block(Math.max(z,b.z)+HALF);
        // Leave an extra eighth of a block between the swept body and
        // lava. Apply the same margin at every simulated braking tick.
        double margin=HALF+.125;
        for (int i=block(Math.min(x,b.x)-margin); i<=block(Math.max(x,b.x)+margin); i++) {
            for (int j=block(Math.min(z,b.z)-margin); j<=block(Math.max(z,b.z)+margin); j++) {
                if (i<x0 || i>x1 || j<z0 || j>z1) {
                    for (int h=bottom;h<=top;h++) if (world.at(i,h,j)==LAVA) return false;
                    continue;
                }
                for (int h=bottom; h<=top; h++) {
                    if (overPuddles && world.at(i,h,j)==WATER && world.liquidState(i,h,j)==0 && Math.min(y,b.y)>=h+1-1e-5) continue;
                    if (!allowed(i,h,j)) {
                        if (h!=bottom || world.at(i,h,j)!=WATER) return false;
                        if (plannedFlight ? Math.min(y,b.y)<h+1-1e-5 || !overCurrent(i,h,j)
                                : !dryBank(x,y,z,b,h)) return false;
                    }
                    // Falling onto tilled soil can turn it into dirt on
                    // the server. Crossing it on foot keeps it intact.
                    // Jumping off it or over it is fine, only coming down on it isn't.
                    if (h==bottom && world.at(i,h,j)==FARMLAND && b.y<h+1.05 &&
                            (Math.max(floor,y)>h+1.25 || b.fallDistance>0.4 || b.ground && y-b.y>0.1)) return false;
                }
            }
        }
        return true;
    }

    // The side of a grounded player's box can overhang water below the
    // soles. Rejecting the starting footprint also vetoes steering back
    // onto the bank. Require continuous dry support under the entire
    // center sweep, including both side columns on a diagonal.
    private boolean dryBank(double x,double y,double z,Body b,int h) {
        if (!b.ground || b.water || y!=h+1 || b.y!=y) return false;
        for (int i=block(Math.min(x,b.x));i<=block(Math.max(x,b.x));i++) {
            for (int j=block(Math.min(z,b.z));j<=block(Math.max(z,b.z));j++) {
                if (world.at(i,h,j)!=STONE) return false;
            }
        }
        return true;
    }

    public static boolean dry(Material m) {
        return switch (m) {
            case AIR, STONE, ICE, BLUE_ICE, PACKED_ICE, SOUL_SAND, SOUL_SOIL, SLAB, STAIRS, SLIME, HONEY,
                    FENCE, WALL, PANE, DIRT_PATH, FARMLAND, CARPET, SNOW_1, SNOW_2 -> true;
            default -> false;
        };
    }

    public boolean wading(Body b) {
        return passages!=null && passages.contact(b);
    }

    public boolean wading(Body b,double previousX,double previousY,double previousZ) {
        return wading(b) || passages!=null && passages.leftBank(previousX,previousY,previousZ,b);
    }

    /**
     * A bank is too tall to walk up. Favor forward strokes as soon as the
     * current momentum will carry the player clear of it. An early stroke
     * can put the player back in the water just before the bank. Rerun
     * from measured velocity so Depth Strider, slowing and drift all count.
     */
    public boolean needsStroke(Body actual, Frame frame) {
        if (!actual.water || !wading(actual)) return false;
        if (frame.distance()<2.05 && frame.verticalError(actual)>0.01) return true;
        if (frame.count<2 || frame.speed<0.02) return false;
        int shore=1;
        while (shore<=frame.count && frame.y[shore]==frame.y[0]) shore++;
        if (shore>frame.count || frame.y[shore]!=frame.y[0]+1 || frame.y[shore]<=actual.y
                || Math.hypot(frame.x[shore]-actual.x,frame.z[shore]-actual.z)>4) return false;
        Body b=actual.copy();
        sim.reset(b);
        Keys stroke=Action.BOUND.keys(frame,b);
        Keys coast=new Keys(1,0,false,stroke.sprint(),false,stroke.yaw(),0);
        for (int t=0;t<18;t++) {
            sim.step(b.water ? stroke : coast);
            if (b.horizontal || b.swim || b.lava || b.water && !wading(b)) return false;
            if (!b.water && b.y>=frame.y[shore] && Math.hypot(frame.x[shore]-b.x,frame.z[shore]-b.z)<0.77) {
                return true;
            }
        }
        return false;
    }

    public boolean onLadder(Body b) {
        return passages!=null && passages.aboveRung(b);
    }

    private boolean onShaft(double x,double y,double z) {
        return world.at(block(x),block(y)-1,block(z))==LADDER;
    }

    private boolean allowed(int x,int y,int z) {
        Material m=world.at(x,y,z);
        // A shoulder can brush a vine without climbing it. MotionSim tests
        // the feet cell separately and project() still vetoes climbing.
        return dry(m) || m==VINE || passages!=null && (m==WATER && passages.water(x,y,z) || m==LADDER && passages.rung(x,y,z));
    }

    // Only the original, checked edges can authorize drops or open air.
    // The same test bounds both the live controls and the visible forecast.
    boolean supported(Guide guide,Body b,double floor) {
        return b.y>=floor-MAX_DROP && floorNear(b.x,b.z,floor)
                || plannedDrop(guide,b,floor)
                || b.y>=floor-2.0001 && secondStep(guide,b.x,b.z,floor)
                || secondTread(guide,b,floor)
                || b.y>=floor-MAX_DROP && crossing(guide,b.x,b.z);
    }

    boolean floorNear(double x, double z, double y) {
        for (int h=block(y+1); h>=block(y-MAX_DROP-1e-5); h--) {
            Material m=world.at(block(x),h,block(z));
            if (!allowed(block(x),h,block(z))) return false;
            if (m != AIR && surface(x,z,h,y-MAX_DROP,y+1.063)) return true;
        }
        return false;
    }

    // A safe drop from the takeoff height can still strand us below an
    // intervening rise. Keep planned landings (including isolated parkour
    // blocks). For an off-route stop require a dry way out of the cell.
    private boolean recoverable(Body b, Guide guide) {
        int x=block(b.x), z=block(b.z);
        for (int i=Math.max(guide.index()-1,0); i<=Math.min(guide.index()+Frame.LOOK,guide.last()); i++) {
            if (block(guide.x(i))==x && block(guide.z(i))==z && Math.abs(b.y-guide.y(i))<=0.51) return true;
        }
        if (stepOut(b,x-1,z) || stepOut(b,x+1,z) || stepOut(b,x,z-1) || stepOut(b,x,z+1)) return true;
        // A side current may leave us on the far side of a channel.
        // Require a straight walk along the checked, level bed to dry
        // ground. Do not assume we can fight an upstream current.
        int y=block(b.y);
        return passages!=null && passages.current() && y==b.y && passages.water(x,y,z)
                && (bank(x,y,z,-1,0) || bank(x,y,z,1,0) || bank(x,y,z,0,-1) || bank(x,y,z,0,1));
    }

    private boolean bank(int x,int y,int z,int dx,int dz) {
        int level=world.liquidState(x,y,z);
        if (level<=0) return false;
        for (int i=0;i<8;i++) {
            x+=dx;
            z+=dz;
            if (world.at(x,y,z)==AIR) {
                return world.at(x,y-1,z)==STONE && world.at(x,y+1,z)==AIR && world.at(x,y+2,z)==AIR;
            }
            if (!passages.water(x,y,z)) return false;
            int next=world.liquidState(x,y,z);
            if (next<level) return false;
            level=next;
        }
        return false;
    }

    private boolean stepOut(Body b, int x, int z) {
        // Check the first surface from above. Looking below an intervening
        // wall would mistake the block inside it for a walkable step.
        for (int h=block(b.y+1.001); h>=block(b.y-MAX_DROP-1e-5); h--) {
            Material m=world.at(x,h,z);
            if (m==AIR) continue;
            if (!dry(m) || world.at(x,h+1,z)!=AIR || world.at(x,h+2,z)!=AIR) return false;
            if (h+1>b.y+b.step && world.at(block(b.x),h+2,block(b.z))!=AIR) return false;
            return surface(x+0.5,z+0.5,h,b.y-MAX_DROP,b.y+1.001);
        }
        return false;
    }

    private boolean stable(double x, double y, double z) {
        // A stair can support the front of the footprint while the center
        // is above the previous tread. A safe step down is sufficient.
        for (int h=block(y-1e-5); h>=block(y-MAX_DROP-1e-5); h--) {
            if (!allowed(block(x),h,block(z))) return false;
            if (surface(x,z,h,y-MAX_DROP,y+1e-4)) return true;
        }
        return false;
    }

    private boolean surface(double x, double z, int h, double min, double max) {
        boxes.clear();
        int ix=block(x), iz=block(z);
        // Honey has a 1/16-block inset. Its seams are narrower than the
        // footprint, so adjacent honey blocks can support a rest point.
        if (world.at(ix,h,iz)==HONEY && h+0.9375>=min && h+0.9375<=max) {
            int dx=x-ix<0.0625 ? -1 : x-ix>0.9375 ? 1 : 0;
            int dz=z-iz<0.0625 ? -1 : z-iz>0.9375 ? 1 : 0;
            if (world.at(ix+dx,h,iz)==HONEY && world.at(ix,h,iz+dz)==HONEY) return true;
        }
        world.boxes(ix,h,iz,boxes);
        // Thin supports need actual footprint overlap, not support under a
        // point on either side of a 2/16 pane. Keep 0.1 blocks of overlap.
        double reach=world.at(ix,h,iz).thin() ? 0.2 : 0;
        for (int i=0; i<boxes.size(); i++) {
            if (boxes.get(i,4) >= min && boxes.get(i,4) <= max && boxes.get(i,0) <= x+reach
                    && boxes.get(i,3) > x-reach && boxes.get(i,2) <= z+reach && boxes.get(i,5) > z-reach) return true;
        }
        return false;
    }

    private static boolean launching(Guide guide) {
        int i=guide.index();
        return Math.abs(guide.x(i+1)-guide.x(i))>1.5 || Math.abs(guide.z(i+1)-guide.z(i))>1.5;
    }

    // The planner can request a two- or three-block walk-off. Never infer
    // one from a missing support. Limit the landing to the named lower
    // ledge and its level runout, and check the air column before launch.
    private boolean plannedDrop(Guide route, Body b, double floor) {
        if (plannedDropLimit<2) return false;
        int ix=block(b.x), iz=block(b.z);
        for (int i=Math.max(1,route.index()-5);i<=Math.min(route.last(),route.index()+2);i++) {
            double y=route.y(i), drop=floor-y;
            if (route.y(i-1)!=floor || drop<2 || drop>plannedDropLimit || Math.floor(y)!=y) continue;
            int h=block(y);
            if (b.y<y-1e-5 || world.at(ix,h-1,iz)!=STONE) continue;
            for (int j=i;j<=Math.min(route.last(),i+5) && route.y(j)==y;j++) {
                if (block(route.x(j))!=ix || block(route.z(j))!=iz) continue;
                for (int x=block(b.x-HALF);x<=block(b.x+HALF);x++) {
                    for (int z=block(b.z-HALF);z<=block(b.z+HALF);z++) {
                        for (int k=h-1;k<floor;k++) {
                            Material m=world.at(x,k,z);
                            if (m==WATER && k==h && passages!=null && passages.current()) {
                                if (passages.water(x,k,z)) continue;
                                // The back of the box still overlaps the
                                // upper bank. A source under its solid cap
                                // cannot flow through the takeoff block.
                                if (drop==2 && x==block(route.x(i-1)) && z==block(route.z(i-1))
                                        && world.at(x,k+1,z)==STONE) continue;
                            }
                            if (!dry(m) || x==ix && z==iz && k>=h && !m.clearFeet()) return false;
                        }
                    }
                }
                return true;
            }
        }
        return false;
    }

    // The center can cross the next edge on the tick the back half
    // of the player lands. Require a real collision with the checked
    // second tread and solid ground one step lower under the center.
    private boolean secondTread(Guide guide, Body b, double floor) {
        if (!allowSecondStep || !b.ground || !b.supported || b.y!=floor-2 || b.y!=b.supportY+1
                || Math.abs(b.x-b.supportX-.5)>.65 || Math.abs(b.z-b.supportZ-.5)>.65
                || world.at(b.supportX,b.supportY,b.supportZ)!=STONE
                || world.at(block(b.x),b.supportY-1,block(b.z))!=STONE) return false;
        if (!secondStep(guide,b.supportX+.5,b.supportZ+.5,floor)) return false;
        for (int i=Math.max(1,guide.index()-1);i<=Math.min(guide.last(),guide.index()+4);i++) {
            if (guide.y(i)==b.y-1 && guide.y(i-1)==b.y
                    && block(guide.x(i-1))==b.supportX && block(guide.z(i-1))==b.supportZ
                    && block(guide.x(i))==block(b.x) && block(guide.z(i))==block(b.z)) return true;
        }
        return false;
    }

    // At a run, two adjacent descents can be one continuous fall. Only
    // allow the extra block over an actual planned, supported lower tread.
    private boolean secondStep(Guide guide, double x, double z, double floor) {
        if (!allowSecondStep) return false;
        for (int i=Math.max(2,guide.index()-1); i<=Math.min(guide.last(),guide.index()+3); i++) {
            double y = guide.y(i);
            if (y >= floor-MAX_DROP || y < floor-2.0001 || Math.abs(guide.x(i)-x)>0.5
                    || Math.abs(guide.z(i)-z)>0.5) continue;
            int step = i > 2 && guide.y(i-1)==y ? i-1 : i;
            if (guide.y(step-1)-y>1.0001 || guide.y(step-1)<=y
                    || guide.y(step-2)-guide.y(step-1)>1.0001 || guide.y(step-2)<=guide.y(step-1)) continue;
            int h=block(y-1e-5);
            if (dry(world.at(block(x),h,block(z))) && surface(x,z,h,y-1e-5,y+1e-5)) return true;
        }
        return false;
    }

    private static boolean crossing(Guide guide, double x, double z) {
        // The executor adds only straight, level, pre-approved gaps.
        for (int i=Math.max(0,guide.index()-1); i<Math.min(guide.index()+Frame.LOOK,guide.last()); i++) {
            if (guide.shallow(i+1)) continue; // a removed lower floor is never a permitted gap
            double dx=guide.x(i+1)-guide.x(i), dz=guide.z(i+1)-guide.z(i);
            double u=x-guide.x(i), v=z-guide.z(i);
            if (Math.abs(dx)>1.5 && dz==0 && Math.abs(v)<0.32 && u/dx>=0 && u/dx<=1
                    || Math.abs(dz)>1.5 && dx==0 && Math.abs(u)<0.32 && v/dz>=0 && v/dz<=1) return true;
        }
        return false;
    }

    private static int block(double n) { return (int)Math.floor(n); }
}
