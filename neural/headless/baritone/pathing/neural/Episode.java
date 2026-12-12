package baritone.pathing.neural;

import java.util.SplittableRandom;

/** One independent player, including a persistent collision scratch buffer. */
final class Episode {
    static final int SUCCESS=1, FALL=2, TIMEOUT=3, OFF_COURSE=4;
    static final String[] OUTCOMES = {"running","success","fall","timeout","off_course"};
    final Course course = new Course();
    final Guide guide = course.guide;
    final MotionSim sim = new MotionSim(course.world);
    final Frame frame = new Frame();
    final SplittableRandom rng;
    final Course.Split split;
    Body body;
    int ticks, idle, stalled, jumps, sprintTicks, collisions, sequence, code;
    double travelled, overshoot, maxDeviation, closest;
    float reward;
    private int still;

    Episode(long seed, Course.Split split, int lane) {
        this.split=split;
        long key = seed ^ ((long)(split.ordinal()+1)*0x9E3779B97F4A7C15L) ^ ((lane+1L)*0xD1B54A32D192ED03L);
        rng = new SplittableRandom(key);
        sequence = lane;
    }

    void reset() {
        int i = split == Course.Split.train ? rng.nextInt(Course.KINDS.length) : sequence++ % Course.KINDS.length;
        reset(Course.KINDS[i]);
    }

    void reset(Course.Kind kind) {
        body = course.build(kind,rng,split);
        sim.reset(body);
        ticks=idle=stalled=jumps=sprintTicks=collisions=still=code=0;
        travelled=overshoot=maxDeviation=0;
        closest=Double.POSITIVE_INFINITY;
        reward=0;
        guide.update(body,course.world,frame,true);
    }

    Action expert() { return Teacher.choose(body, frame); }

    Keys step(Action action) {
        if (code != 0) throw new IllegalStateException("Episode has ended");
        Keys k = action.keys(frame,body);
        double oldProgress = guide.progress(), px=body.x, pz=body.z;
        boolean grounded = body.ground;
        if (!k.sprint()) body.sprint = false; // PathExecutor clears the latched sprint on these ticks.
        sim.step(k);
        course.updateEquipment(body);
        guide.update(body,course.world,frame,true);
        double dx=body.x-px, dz=body.z-pz;
        double moved = Math.sqrt(dx*dx + dz*dz);
        travelled += moved;
        ticks++;
        if (grounded && k.jump() && body.jumpDelay == 10) jumps++;
        if (body.sprint) sprintTicks++;
        if (body.horizontal) collisions++;
        if (moved < 0.015 && !body.climbing && !frame.settled(body)) idle++;
        else idle=0;
        if (idle == 10) stalled++;
        maxDeviation = Math.max(maxDeviation,guide.deviation());
        if (frame.finalEdge()) {
            closest = Math.min(closest,frame.distance);
            overshoot = Math.max(overshoot,-frame.along);
        }
        still = frame.settled(body) ? still+1 : 0;
        if (body.y < course.low-2.5 || body.lava) code=FALL;
        else if (still >= 3) code=SUCCESS;
        else if (ticks >= course.limit || idle > 38) code=TIMEOUT;
        else if (guide.deviation() > 6) code=OFF_COURSE;
        // Reward time saved along the route. A direct chord earns the same total
        // progress in fewer ticks. No penalty for occupying a different safe line.
        reward = (float)(0.28*(guide.progress()-oldProgress)-0.022
                - (body.horizontal && !body.climbing ? 0.035 : 0)
                - (idle > 4 ? 0.035 : 0) + (code == SUCCESS ? 8 : code == 0 ? 0 : -7));
        return k;
    }
}
