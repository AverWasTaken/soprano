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
    final int lane;
    Body body;
    int ticks, idle, stalled, jumps, sprintTicks, collisions, sequence, code;
    double travelled, overshoot, maxDeviation, closest;
    float reward;
    private int still;
    private double lastFloor;

    Episode(long seed, Course.Split split, int lane) {
        this.split=split;
        this.lane=lane;
        long key = seed ^ ((long)(split.ordinal()+1)*0x9E3779B97F4A7C15L) ^ ((lane+1L)*0xD1B54A32D192ED03L);
        rng = new SplittableRandom(key);
        sequence = lane;
    }

    void reset() {
        reset(split.fold()==Course.Split.train ? split.sample(rng) : split.kind(sequence++));
    }

    void reset(Course.Kind kind) {
        start(course.build(kind,rng,split,lane));
    }

    void start(Body initial) {
        body=initial;
        lastFloor = body.y;
        sim.reset(body);
        ticks=idle=stalled=jumps=sprintTicks=collisions=still=code=0;
        travelled=overshoot=maxDeviation=0;
        closest=Double.POSITIVE_INFINITY;
        reward=0;
        guide.update(body,course.world,frame,true);
    }

    Action expert() { return Teacher.choose(body, frame, course.world); }

    Keys step(Action action) {
        return step(action.keys(frame,body));
    }

    /** Desktop input and model decisions share the physics and finish rules. */
    Keys step(Keys k) {
        if (code != 0) throw new IllegalStateException("Episode has ended");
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
        // A deep cave floor can exist underneath a much higher shelf. Count
        // leaving the shelf even if the actor recovers on a lower gallery.
        boolean cave = course.kind.ordinal() >= Course.FIRST_CAVE;
        if (body.y < course.low-2.5 || body.lava || cave && lastFloor-body.y > 2.01) code=FALL;
        else if (cave && body.ground && frame.floor==Material.UNKNOWN) code=OFF_COURSE;
        else if (still >= 3) code=SUCCESS;
        else if (ticks >= course.limit || idle > 38) code=TIMEOUT;
        else if (guide.deviation() > 6) code=OFF_COURSE;
        if (body.ground) lastFloor = body.y;
        // Reward time saved along the route. A direct chord earns the same total
        // progress in fewer ticks. No penalty for occupying a different safe line.
        reward = (float)(0.28*(guide.progress()-oldProgress)-0.022
                - (body.horizontal && !body.climbing ? 0.035 : 0)
                - (idle > 4 ? 0.035 : 0) + (code == SUCCESS ? 8 : code == 0 ? 0 : -7));
        return k;
    }
}
