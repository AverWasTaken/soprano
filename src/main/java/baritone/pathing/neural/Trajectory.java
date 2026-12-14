/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

/**
 * Disposable model forecast. The first key uses measured aim, and the
 * current maneuver uses its verified input sequence. Once per jump, on
 * an otherwise idle tick, ask the policies what comes after touchdown.
 * No output from this class can be sent to the player.
 */
public final class Trajectory {
    private static final int AHEAD=24;
    private final MotionWorld world;
    private final MotionSim sim;
    private final MotionGuard guard;
    private final Flight jump;
    private final Flight.Plan following=new Flight.Plan();
    private final Frame frame=new Frame();
    private final CadenceModel.Session ground, air, approach;
    private boolean queried;
    private Action next;
    private final double[] x=new double[Flight.PLAN_TICKS+AHEAD+1];
    private final double[] y=new double[x.length],z=new double[x.length];
    private int count;

    public Trajectory(MotionWorld world, Guide advice, CadenceModel actor, CadenceModel launch) {
        this(world,advice,actor,launch,launch,new MotionGuard(world,true,advice));
    }

    public Trajectory(MotionWorld world, Guide advice, CadenceModel actor, CadenceModel launch,MotionGuard live) {
        this(world,advice,actor,launch,launch,live);
    }

    public Trajectory(MotionWorld world, Guide advice, CadenceModel actor,
                      CadenceModel launch, CadenceModel braking, MotionGuard live) {
        this.world=world;
        sim=new MotionSim(world);
        guard=live.fork();
        jump=new Flight(world,advice);
        ground=actor.new Session();
        air=launch.new Session();
        approach=braking==launch ? air:braking.new Session();
    }

    /**
     * Load the collision solver, turn search and forecast classes on the
     * model loader thread. Never touch a real level or player from here.
     * The first live tick otherwise also pays for linking all these classes.
     */
    public static void warmup(CadenceModel actor,CadenceModel launch,CadenceModel timer) {
        MotionWorld field=new MotionWorld() {
            public Material at(int x,int y,int z) {
                return y==-1 || x==0 && y==0 && z==3 ? Material.STONE : Material.AIR;
            }
            public void boxes(int x,int y,int z,baritone.pathing.sim.BoxList out) {
                if (at(x,y,z)==Material.STONE) out.add(x,y,z,x+1,y+1,z+1);
            }
        };
        Body b=new Body();
        b.x=b.z=0.5;
        b.vy=-0.08*0.98f;
        b.ground=b.vertical=true;
        Guide line=new Guide(13);
        line.start(0.5,0,0.5);
        for (int i=1;i<=12;i++) line.add(0.5,i==3?1:0,i+0.5);
        Guide selected=new RacingLine(field,line,RacingLine.window(line,field)).choose(b,timer.new Session(),true);
        // Link the planner and simulate a turning approach off the client
        // thread. First-use class loading can consume the whole live budget.
        Guide approach=new Guide(7);
        approach.start(.5,0,.5);
        for (int i=1;i<=5;i++) approach.add(.5+i,0,.5+i);
        approach.add(6.5,0,10.5);
        new MotionPlanner(field,approach,Long.MAX_VALUE).runway(b);
        new MotionPlanner(field,line,Long.MAX_VALUE).refine(line,b,timer.new Session(),true);
        Guide route=RacingLine.corners(field,selected);
        MotionGuard guard=new MotionGuard(field,true,line,3,new Passages(field,line));
        Trajectory forecast=new Trajectory(field,line,actor,launch,guard);
        route.update(b,field,forecast.frame,true);
        new Corner(field,line).next(b,route);
        Keys keys=forecast.ground.choose(forecast.frame).keys(forecast.frame,b);
        guard.assess(b,keys,0,0,route);
        forecast.predict(b,keys,0,0,route,true,null,-1,true,false,true);
        forecast.decide(b,line,true,false,true);
    }

    public int size() { return count; }
    public double x(int i) { return x[i]; }
    public double y(int i) { return y[i]; }
    public double z(int i) { return z[i]; }

    private void add(Body b) {
        x[count]=b.x;
        y[count]=b.y;
        z[count]=b.z;
        count++;
    }

    private void decide(Body b,Guide line,boolean jumps,boolean parkour,boolean diagonal) {
        queried=true;
        if (jumps) {
            if (b.planRises && jump.sprintRise(b,line,diagonal,following,null)) return;
            // Speculate at most one takeoff. The controller can consider
            // additional, nearer landings at the actual decision point.
            boolean attempted=jump.targets(b,line,parkour,target -> {
                jump.choose(b,target,jump.scores(b,target,air,approach),diagonal,following);
                return true;
            });
            if (attempted) return;
        }
        float[] scores=ground.logits(frame.vector);
        Action pick=guard.planDescent(b,frame,line,scores,null);
        if (pick==null) pick=guard.downhill(b,frame,line,scores);
        if (pick==null) pick=Action.take(scores);
        if (pick==null) return;
        Action chase=b.catchUp && jumps ? guard.catchUp(b,frame,line,pick,diagonal) : null;
        pick=chase!=null ? chase : pick.paced(frame,b);
        Keys move=pick.keys(frame,b);
        if (move.forward()>0 && pick!=Action.SURFACE && pick!=Action.DIVE && pick!=Action.CLIMB
                && (!move.jump() || jumps && (!move.sprint() || diagonal
                || Math.abs(Math.IEEEremainder(move.yaw(),90))<=10))) {
            next=pick;
        }
    }

    private boolean step(Body b,Keys k,float camera,double floor,Guide line,boolean committed) {
        double px=b.x,py=b.y,pz=b.z;
        if (!k.sprint()) b.sprint=false;
        sim.step(k,camera);
        boolean ladder=guard.onLadder(b);
        if (b.y<floor-3.01 || b.water && !guard.wading(b,px,py,pz) || b.lava || b.climbing && !ladder
                || !guard.clear(px,py,pz,b,floor,committed)) return false;
        if (!committed && !ladder && !guard.supported(line,b,floor)) return false;
        double dx=px-b.x,dy=py-b.y,dz=pz-b.z;
        if (dx*dx+dy*dy+dz*dz<1e-8 && b.ground && !committed) return false;
        add(b);
        return !(b.horizontal && !b.minor && !ladder) && !(b.ground && Math.abs(b.y-line.y(line.last()))<0.1
                && Math.hypot(b.x-line.x(line.last()),b.z-line.z(line.last()))<0.28);
    }

    public void predict(Body actual, Keys first, float camera, double floor, Guide route, boolean goal,
                        Flight.Plan plan, int at, boolean jumps, boolean parkour, boolean diagonal) {
        Body b=actual.copy();
        sim.reset(b);
        count=0;
        add(b);
        if (at<=0) {
            queried=false;
            next=null;
            following.length=0;
        }
        if (at<0) {
            // A single ground decision has no future launch scheduled.
            // Continue its steering until the next landing, wall, or goal.
            Keys carry=first.forward()>0 ? new Keys(first.forward(),first.left(),false,first.sprint(),first.sneak(),first.yaw(),0)
                    : Keys.NONE;
            for (int i=0;i<AHEAD;i++) {
                Keys k=i==0 || (b.climbing || b.water) && first.jump() ? first : carry;
                if (!step(b,k,camera,floor,route,false)) return;
                if (b.climbing || b.ground) floor=b.y;
            }
            return;
        }
        for (int i=at;i<plan.length;i++) {
            if (!step(b,i==at ? first : plan.inputs[i],camera,floor,route,true)) return;
        }
        // The first tick already paid for takeoff inference. Cache only
        // key intentions for the rest. Re-simulate their geometry from
        // the live player on every frame, including changed obstacles.
        if (!b.ground || at==0 || count>AHEAD || plan.target.terminal()) return;
        Guide line=route.fork();
        line.update(b,world,frame,goal);
        if (frame.settled(b)) return;
        if (!queried) decide(b,line,jumps,parkour,diagonal);
        double landing=b.y;
        if (following.length>0) {
            if (!jumps || following.target.precise() && !parkour || !diagonal && following.diagonalLaunch()) return;
            if (!jump.safe(b,following,0,following.inputs[0],camera,landing)) return;
            for (int i=0;i<following.length && count<=AHEAD;i++) {
                if (!step(b,following.inputs[i],camera,landing,line,true)) break;
            }
        } else if (next!=null) {
            Keys k=next.keys(frame,b);
            if (k.jump() && !jumps || guard.assess(b,k,camera,landing,line)==MotionGuard.Exit.REJECT) return;
            Keys carry=new Keys(k.forward(),k.left(),false,k.sprint(),k.sneak(),k.yaw(),0);
            for (int i=0;count<=AHEAD;i++) {
                if (!step(b,i==0 ? k : carry,camera,landing,line,false)) break;
            }
        }
    }
}
