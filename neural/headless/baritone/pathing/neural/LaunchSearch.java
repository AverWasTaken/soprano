/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import static baritone.pathing.neural.Action.*;

/**
 * Training only. Keep the frozen actor's first action unless an alternative
 * beats it in a short simulation from exactly the same state. All branches
 * use the same cheap scripted continuation. They share the read-only blocks,
 * never the player's motion state, route cursor, equipment or random stream.
 */
final class LaunchSearch {
    private final Episode e;
    private final GridWorld world;
    private final MotionSim motion;
    private final Guide branch = new Guide(64);
    private final Frame view = new Frame();
    private final MotionGuard guard;
    private final Action[] options = new Action[Action.ALL.length];
    private int count, horizon;
    private boolean verifyStop;
    private static final double MIN_GAIN = 0.42;
    private static final double UNSAFE = -100;
    private double gain;

    LaunchSearch(Episode e) {
        this.e = e;
        world = e.course.world;
        motion = new MotionSim(world);
        guard = new MotionGuard(world);
    }

    float gain() {
        return (float) gain;
    }

    private void option(Action a) {
        for (int i=0; i<count; i++) if (options[i]==a) return;
        options[count++] = a;
    }

    private boolean select(Body b, Frame f, Action proposal) {
        if (!b.ground || !b.canSprint() || b.water || b.lava || b.climbing || b.crouch || b.previousSneak
                || b.jumpDelay!=0 || b.useSpeed!=1 || b.levitation>0 || b.height!=1.8f
                || f.remaining<3.6 || f.nearLava || f.gapIn<5.5 || f.dropIn<5.4 || b.vy>.03
                || b.gravity<.075 || e.course.pendingSpeedChange() || e.idle>2) return false;
        switch (proposal) {
            case LINE, SPRINT, LEAP, BOUND, HOP, LEFT, RIGHT -> { }
            default -> { return false; }
        }
        // On fast ground continuing to sprint often beats a long flight.
        if (b.walkSpeed>.135 && !f.lowLine && f.riseIn>3.25 && f.floor.friction()<.9 && !b.slowFall) return false;
        // Repeated head hits on ice can accelerate faster than the pilot
        // brakes. Keep the original choice once the player is up to speed.
        if (f.lowLine && f.floor.friction()>.9 && f.speed>.30) return false;

        count = 0;
        option(proposal);
        boolean clear = f.line>=2 && f.lineDistance>1.5;
        boolean launch = proposal==LEAP || proposal==BOUND || proposal==HOP;
        if (clear && !f.lowLine && f.lineDistance>8.25 && !f.terminal && Math.abs(f.lineCross)<.05
                && (f.floor.friction()>.9 || b.slowFall)) {
            option(BOUND);
            option(LINE);
        }
        if (f.riseIn<3.25 && (f.riseIn<1.9 || f.forwardSpeed>.11)) {
            option(SPRINT);
            option(LEAP);
            if (b.horizontal || launch || f.turn!=0) option(HOP);
            if (clear) option(LINE);
        }
        if (clear && (f.lowLine || f.low) && (launch || f.lineSpeed>.1 || b.horizontal)) {
            option(BOUND);
            option(LINE);
        }
        if ((f.turn!=0 || f.lineGain>.12) && (clear || f.distance<.9) && f.riseIn>1.8) {
            option(SPRINT);
            if (clear) {
                option(LINE);
                if (f.lineDistance>2.5) option(BOUND);
            } else if (f.turn!=0) option(f.turn>0 ? LEFT : RIGHT);
        }
        return count>1;
    }

    Action choose(Action proposal) {
        Body b = e.body;
        Frame f = e.frame;
        gain = 0;
        if (!select(b,f,proposal)) return proposal;
        int goal = e.guide.last();
        double left = e.guide.length()-e.guide.progress();
        // An apparently excellent split can turn into a fall on the far
        // side of a slippery goal. Score the full stop on those approaches.
        verifyStop = left<19 && world.at((int)Math.floor(e.guide.x(goal)),
                (int)Math.floor(e.guide.y(goal)-.01),(int)Math.floor(e.guide.z(goal))).friction()>.9;
        horizon = verifyStop ? 96 : (b.slowFall || b.jumpBoost>0) ? 22 : 16;
        double base = forecast(proposal), best = base;
        Action chosen = proposal;
        for (int i=1; i<count; i++) {
            Action a = options[i];
            double score = forecast(a);
            if (score<base+MIN_GAIN || score<best+.01) continue;
            Keys k = a.keys(f,b);
            if (guard.assess(b,k,k.yaw(),b.y,e.guide)==MotionGuard.Exit.REJECT) continue;
            chosen = a;
            best = score;
        }
        world.pose(b.y,b.fallDistance,b.leatherBoots,b.previousSneak);
        gain = best-base;
        return chosen;
    }

    private double forecast(Action first) {
        Body b = e.body.copy();
        motion.reset(b);
        Guide g = e.guide;
        int start = g.index();
        branch.start(g.x(start),g.y(start),g.z(start));
        for (int i=start+1; i<=g.last(); i++) branch.add(g.x(i),g.y(i),g.z(i));
        double floor = b.y, cost = 0, distance = 0;
        double soulBoost = .0405+.0105*(b.soulSpeed-1);
        boolean active = b.soulSpeed>0 && b.efficiency==1;
        double speed = b.walkSpeed-(active ? soulBoost : 0);
        int still = 0;
        Keys k = first.keys(e.frame,b);
        float yaw = k.yaw();
        for (int t=1; t<=horizon; t++) {
            if (!k.sprint()) b.sprint = false;
            motion.step(k);
            if (floor-b.y>2.01 || b.y<e.course.low-2.5 || b.water || b.lava || b.climbing) return UNSAFE;
            if (b.ground) floor = b.y;
            if (b.soulSpeed>0) {
                active = world.at((int)Math.floor(b.x),(int)Math.floor(b.y-.500001f),(int)Math.floor(b.z)).soul()
                        || active && !b.ground;
                b.walkSpeed = speed+(active ? soulBoost : 0);
                b.efficiency = active ? 1 : 0;
            }
            branch.update(b,world,view,true);
            if (view.finalEdge() && -view.along>.40 || branch.deviation()>3
                    || b.ground && view.floor==Material.UNKNOWN) return UNSAFE;
            if (b.horizontal) cost += b.minor ? .013 : .072;
            cost += .02*Math.max(0,branch.deviation()-1.);
            distance += branch.progress();
            still = view.settled(b) ? still+1 : 0;
            if (still>=3) return branch.length()+.25*(horizon-t)-cost;
            if (t==horizon) break;
            k = Teacher.choose(b,view,world).keys(view,b);
            if (k.forward()!=0) {
                cost += .018*Math.min(2,Math.abs(Math.IEEEremainder(k.yaw()-yaw,360))/90);
                yaw = k.yaw();
            }
        }
        if (verifyStop) return UNSAFE;
        // Most weight goes to progress at the end. Credit earlier progress,
        // with a small correction for retained speed or unfinished braking.
        double end = branch.progress();
        if (view.finalEdge()) end -= Math.min(2,view.distance+.5*view.stopError);
        else end += Math.max(-.3,Math.min(.52,view.lineSpeed*1.55));
        return .86*end+.28*distance/horizon-cost;
    }
}
