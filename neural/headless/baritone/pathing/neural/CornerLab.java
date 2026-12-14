/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import java.io.*;
import java.nio.file.*;
import java.util.*;

import static baritone.pathing.neural.Material.*;

/** Generate mirrored approaches to level turns, beside a wall or above a drop. */
public final class CornerLab {
    private final GridWorld world=new GridWorld(-5,-5,-5,11,12,11);
    private final Guide guide=new Guide(4);
    private final Corner corner=new Corner(world,guide);
    private final Flight.Plan plan=new Flight.Plan();
    private int ux,uz,vx,vz;

    private void put(int u,int y,int v,Material m) {
        world.put(u*ux+v*vx,y,u*uz+v*vz,m);
    }

    private Body build(int side,int exit,int depth,double u,double v,double du,double dv) {
        world.clear();
        int dx=(side&1)==0?1:-1,dz=(side&2)==0?1:-1;
        ux=(side&4)==0?dx:0; uz=(side&4)==0?0:dz;
        vx=dx-ux; vz=dz-uz;
        guide.start(0.5,0,0.5);
        guide.add(0.5+dx,0,0.5+dz);
        put(0,-1,0,STONE);
        put(1,-1,1,STONE);
        put(1,-depth-1,0,STONE);
        for (int y=-1;y<=2;y++) put(0,y,1,STONE);
        if (exit!=0) {
            int a=exit%2==0?2:1,c=exit%2==0?1:2;
            int drop=exit>=3?2:0;
            guide.add(0.5+a*ux+c*vx,-drop,0.5+a*uz+c*vz);
            put(a,-drop-1,c,STONE);
        }
        Body b=new Body();
        b.x=0.5+u*ux+v*vx; b.z=0.5+u*uz+v*vz;
        b.ground=b.vertical=true;
        b.vx=du*ux+dv*vx; b.vy=-.08*.98f; b.vz=du*uz+dv*vz;
        b.previousForward=b.sprint=du>0.07;
        return b;
    }

    // Entering a narrow passage at speed from the diagonal, or coming
    // in square. The wall clips a shoulder if the turn starts too soon.
    private Body supported(SplittableRandom r,int lane) {
        world.clear();
        int side=lane%8,dx=(side&1)==0?1:-1,dz=(side&2)==0?1:-1;
        ux=(side&4)==0?dx:0; uz=(side&4)==0?0:dz;
        vx=dx-ux; vz=dz-uz;
        boolean diagonal=(lane&8)==0;
        int clearance=r.nextInt(2,5),wall=r.nextBoolean()?1:2;
        for (int u=-2;u<=3;u++) for (int v=-2;v<=3;v++) {
            put(u,-1,v,STONE);
            if (clearance<4) put(u,clearance,v,STONE);
            if (u<=0 && v>=1) for(int y=0;y<wall;y++) put(u,y,v,STONE);
        }
        if (r.nextBoolean()) for (int v=-2;v<=3;v++) put(2,0,v,STONE);
        guide.start(.5-(diagonal?vx:0),0,.5-(diagonal?vz:0));
        guide.add(.5+ux,0,.5+uz);
        guide.add(.5+dx,0,.5+dz);
        if (r.nextInt(4)!=0) guide.add(.5+dx+vx,0,.5+dz+vz);
        double u=diagonal?r.nextDouble(.22,.795):r.nextDouble(-.45,.58);
        double v=diagonal?r.nextDouble(-.575,-.05):r.nextDouble(-.175,.17);
        double du=diagonal?r.nextDouble(.05,.195):r.nextDouble(.03,.19);
        double dv=diagonal?r.nextDouble(.04,.19):r.nextDouble(-.035,.055);
        Body b=new Body();
        b.x=.5+u*ux+v*vx; b.z=.5+u*uz+v*vz;
        b.ground=b.vertical=true;
        b.vx=du*ux+dv*vx; b.vy=-.08*.98f; b.vz=du*uz+dv*vz;
        b.sprintAllowed=r.nextInt(6)!=0;
        b.previousForward=r.nextInt(6)!=0;
        b.sprint=b.previousForward && b.sprintAllowed;
        if(r.nextInt(5)==0)b.walkSpeed=r.nextBoolean()?.14f:.085f;
        guide.update(b,world,new Frame(),true);
        return b;
    }

    private Body sample(long seed,int lane) {
        SplittableRandom r=new SplittableRandom(seed+0x9E3779B97F4A7C15L*(lane+1L));
        if (Boolean.getBoolean("corners.supported")) return supported(r,lane);
        int kind=lane%8;
        Body b=build(r.nextInt(8),r.nextInt(5),r.nextInt(2,5),
                r.nextDouble(-.45,.32),r.nextDouble(-.30,.20),
                r.nextDouble(-.04,.166),r.nextDouble(-.055,.078));
        if (kind==0) b.vx=b.vz=0;
        if (kind==1) b.sprintAllowed=b.sprint=false;
        if (kind==2) b.walkSpeed=0.14f;
        if (kind==3) b.walkSpeed=0.085f;
        if (kind==4) b.walkSpeed=0.12f;
        if (kind==5) b.walkSpeed=r.nextDouble(.08,.14);
        if (kind==6) b.previousForward=false;
        if (!b.previousForward) b.sprintTriggerTime=r.nextInt(8);
        if (r.nextBoolean()) put(-1,-1,0,STONE);
        if (r.nextBoolean()) put(0,-1,-1,STONE);
        if (r.nextBoolean()) put(1,-1,-1,STONE);
        if (r.nextBoolean()) {
            put(1,2,0,STONE);
            put(1,2,1,STONE);
        }
        if (Boolean.getBoolean("corners.ice")) {
            Material ice=switch (lane/8%3) {
                case 0 -> ICE;
                case 1 -> PACKED_ICE;
                default -> BLUE_ICE;
            };
            put(0,-1,0,ice);
            if (r.nextBoolean()) put(-1,-1,0,ice);
            if (r.nextBoolean()) for (int h=-1;h<=1;h++) put(0,h,1,ice);
        }
        return b;
    }

    private static void write(DataOutputStream output,float value) throws IOException {
        output.writeInt(Integer.reverseBytes(Float.floatToRawIntBits(value)));
    }

    private boolean labels(Body b,int lane,DataOutputStream output) throws IOException {
        Corner.Turn turn=corner.next(b,guide);
        if (turn==null) throw new AssertionError("Not a diagonal turn, lane "+lane);
        write(output,lane+(turn.supported()?2_000_000:turn.ice()?1_000_000:0));
        write(output,0);
        for (float x:corner.observe(b,turn)) write(output,x);
        boolean solved=false;
        for (int id=0;id<Corner.ACTIONS;id++) {
            double cost=corner.evaluate(b,turn,id,null);
            write(output,(float)cost);
            if (Double.isFinite(cost)) solved=true;
        }
        return solved;
    }

    private static CadenceModel weights(String path) throws IOException {
        try (var file=Files.newInputStream(Path.of(path))) { return CadenceModel.readCorner(file); }
    }

    private static void verify(String model,String data) throws IOException {
        CadenceModel network=weights(model);
        CadenceModel.Session actor=network.new Session();
        int n=0;
        double error=0;
        try (BufferedReader file=Files.newBufferedReader(Path.of(data))) {
            for (String line;(line=file.readLine())!=null;) {
                String[] fields=line.split(" ");
                if (fields.length!=Corner.INPUTS+Corner.ACTIONS) throw new AssertionError("verification width");
                float[] input=new float[Corner.INPUTS];
                for (int i=0;i<input.length;i++) input[i]=Float.parseFloat(fields[i]);
                float[] output=actor.logits(input);
                for (int i=0;i<output.length;i++) {
                    error=Math.max(error,Math.abs(output[i]-Float.parseFloat(fields[input.length+i])));
                }
                n++;
            }
        }
        if (n==0 || !(error<=0.0003)) throw new AssertionError("corner model mismatch "+error);
        System.out.println(n+" corner predictions, max error "+error+", parameters "+network.parameters());
    }

    private void run(Body b,Corner.Turn turn) {
        MotionSim sim=new MotionSim(world);
        sim.reset(b);
        for (int j=0;j<plan.length;j++) {
            Keys k=plan.inputs[j];
            if (!corner.safe(b,turn,plan,j,k,0)) throw new AssertionError("unsafe at "+j);
            if (!k.sprint()) b.sprint=false;
            sim.step(k,0);
            if (b.horizontal || plan.difference(j+1,b)>1e-6) throw new AssertionError("contact or drift");
        }
        if (!b.ground || b.y!=turn.target().y()) throw new AssertionError("missed turn");
    }

    private void checks(CadenceModel.Session actor) {
        Guide finished=new Guide(1);
        finished.start(0.5,0,0.5);
        if (corner.next(new Body(),finished)!=null) throw new AssertionError("Turn past end of route");
        int count=0;
        for (int side=0;side<8;side++) {
            // The outside shoulder is two blocks below the takeoff. One
            // snow layer doesn't change the collision plane on either end.
            for (int drop=0;drop<=1;drop++) for (Material cover:new Material[]{AIR,SNOW_1}) {
                Body b=build(side,0,2,0,0,0,0);
                put(0,0,0,cover);
                put(1,-2,0,cover);
                put(1,-1-drop,1,STONE);
                put(1,-drop,1,cover);
                guide.start(.5,0,.5);
                guide.add(.5+ux+vx,-drop,.5+uz+vz);
                var turn=corner.next(b,guide);
                if (turn==null || !corner.choose(b,turn,actor.logits(corner.observe(b,turn)),plan)) {
                    throw new AssertionError("Missed diagonal "+side+" drop="+drop+" "+cover);
                }
                for (Material m:new Material[]{AIR,UNKNOWN,LAVA,ICE}) {
                    put(1,-1-drop,1,m);
                    if (corner.next(b,guide)!=null || corner.safe(b,turn,plan,0,plan.inputs[0],0)) {
                        throw new AssertionError("Changed diagonal landing "+m);
                    }
                }
                put(1,-1-drop,1,STONE);
                put(1,-drop,1,SNOW_2);
                if (corner.next(b,guide)!=null || corner.safe(b,turn,plan,0,plan.inputs[0],0)) {
                    throw new AssertionError("Snow changed the landing height");
                }
                put(1,-drop,1,cover);
                run(b,turn);
                count++;
            }
            // Rest, an oncoming sprint and moving along a wall. Repeat
            // in both directions on both axes to expose axis-order bias.
            for (double[] start:new double[][]{{0,0,0,0},{-.055,0,.084,0},{-.26,.10,.1523,.0293},
                    {.13,.1,.0769,-.0534},{0,.13,.04,.05},{.3,.19,0,0},{.04,.12,.16,.01}}) {
                Body b=build(side,4,3,start[0],start[1],start[2],start[3]);
                Corner.Turn turn=corner.next(b,guide);
                if (turn==null || !corner.choose(b,turn,actor.logits(corner.observe(b,turn)),plan)) {
                    throw new AssertionError(side+" "+Arrays.toString(start));
                }
                put(1,-1,1,AIR);
                if (corner.safe(b,turn,plan,0,plan.inputs[0],0)) throw new AssertionError("broken landing");
                put(1,-1,1,STONE);
                for (Material m:new Material[]{LAVA,UNKNOWN,WATER,COBWEB,BERRY}) {
                    put(1,-2,0,m);
                    if (corner.next(b,guide)!=null || corner.safe(b,turn,plan,0,plan.inputs[0],0)) {
                        throw new AssertionError("turn above "+m);
                    }
                }
                put(1,-2,0,AIR);
                run(b,turn);
                count++;
            }
            // A corner in a cave can have a lower step on the outside
            // and a two-block wall on the inside. The steering hint
            // must not turn the lower floor into a landing target.
            Body incoming=build(side,1,1,-.26,-.42,.116,.093);
            Guide bent=RacingLine.corners(world,guide);
            if (bent==guide || !bent.corner(1)) throw new AssertionError("No lower shoulder");
            Corner.Turn across=corner.next(incoming,bent);
            if (across==null || !corner.choose(incoming,across,actor.logits(corner.observe(incoming,across)),plan)) {
                throw new AssertionError("Lost cave turn "+side);
            }
            put(1,-2,0,LAVA);
            if (corner.next(incoming,bent)!=null || corner.safe(incoming,across,plan,0,plan.inputs[0],0)) {
                throw new AssertionError("Accepted a newly flooded turn");
            }
            put(1,-2,0,STONE);
            run(incoming,across);
            count++;
            for (Material ice:new Material[]{ICE,PACKED_ICE,BLUE_ICE}) {
                for (double[] start:new double[][]{{0,0,0,0},{-.35,-.03,.08,0},
                        {-.10,-.026,.047,0},{.16,.19,.02,0}}) {
                    Body b=build(side,2,4,start[0],start[1],start[2],start[3]);
                    put(-1,-1,0,ice);
                    put(0,-1,0,ice);
                    for (int h=-1;h<=1;h++) put(0,h,1,ice);
                    Corner.Turn turn=corner.next(b,guide);
                    if (turn==null || !turn.ice()
                            || !corner.choose(b,turn,actor.logits(corner.observe(b,turn)),plan)) {
                        throw new AssertionError(ice+" "+side+" "+Arrays.toString(start));
                    }
                    put(1,-1,1,ice);
                    if (corner.next(b,guide)!=null || corner.safe(b,turn,plan,0,plan.inputs[0],0)) {
                        throw new AssertionError("slippery landing replaced dry block");
                    }
                    put(1,-1,1,STONE);
                    run(b,turn);
                    count++;
                }
            }
        }
        System.out.println(count+" mirrored corners passed, including ice, hazards and removed ledges");
        // A solid shoulder allows a level turn. A missing landing or an
        // obstructed path must cancel it, including after entering the turn.
        SplittableRandom random=new SplittableRandom(7426193);
        int solved=0;
        for (int lane=0;lane<128;lane++) {
            Body b=supported(random,lane);
            Corner.Turn turn=corner.next(b,guide);
            if (turn==null || !turn.supported()) throw new AssertionError("Missing level exit "+lane);
            if (!corner.choose(b,turn,actor.logits(corner.observe(b,turn)),plan)) continue;
            for (Material hazard:new Material[]{AIR,LAVA,UNKNOWN}) {
                put(1,-1,0,hazard);
                if (corner.safe(b,turn,plan,0,plan.inputs[0],0)) throw new AssertionError("Missing turn support "+lane);
                put(1,-1,0,STONE);
                put(1,-1,1,hazard);
                if (corner.next(b,guide)!=null || corner.safe(b,turn,plan,0,plan.inputs[0],0)) {
                    throw new AssertionError("Missing corner exit "+lane);
                }
                put(1,-1,1,STONE);
            }
            put(1,1,0,STONE);
            if (corner.safe(b,turn,plan,0,plan.inputs[0],0)) throw new AssertionError("Closed passage "+lane);
            put(1,1,0,AIR);
            run(b,turn);
            solved++;
        }
        if (solved<110) throw new AssertionError("Insufficient level exits "+solved);
        System.out.println(solved+" supported turns checked across all axes and both directions");
    }

    private void eval(CadenceModel.Session actor,long seed,int count,boolean previous) {
        int solved=0,one=0,three=0,checks=0,ticks=0;
        float[] fixed=new float[Corner.ACTIONS];
        for (int i=0;i<count;i++) {
            Body b=sample(seed,i);
            Corner.Turn turn=corner.next(b,guide);
            if (turn==null) throw new AssertionError("lost corner");
            float[] observation=corner.observe(b,turn);
            // The earlier network saw a neutral value for any dry floor.
            if (previous && turn.supported()) observation[24]=0;
            float[] scores=actor==null ? fixed : actor.logits(observation);
            if (!corner.choose(b,turn,scores,plan)) continue;
            run(b,turn);
            if (plan.rank==0) one++;
            if (plan.rank<3) three++;
            checks+=plan.rank+1;
            solved++;
            ticks+=plan.length;
        }
        System.out.println("order\tseed\tstarts\tcompleted\tfirst\tfirst_three\tchecks\tticks\tcontacts\tfalls");
        System.out.printf(Locale.ROOT,"%s\t%d\t%d\t%d\t%d\t%d\t%d\t%d\t0\t0%n",
                actor==null?"fixed":"corner",seed,count,solved,one,three,checks,ticks);
    }

    public static void main(String[] args) throws Exception {
        CornerLab lab=new CornerLab();
        if (args[0].equals("check")) {
            lab.checks(weights(args[1]).new Session());
            return;
        }
        if (args[0].equals("verify")) {
            verify(args[1],args[2]);
            return;
        }
        if (args[0].equals("eval") || args[0].equals("previous")) {
            lab.eval(args[1].equals("fixed")?null:weights(args[1]).new Session(),
                    Long.parseLong(args[2]),Integer.parseInt(args[3]),args[0].equals("previous"));
            return;
        }
        if (!args[0].equals("sample") || args.length!=4) throw new IllegalArgumentException("sample seed count file");
        long seed=Long.parseLong(args[1]);
        int count=Integer.parseInt(args[2]), solved=0;
        try (DataOutputStream output=new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(Path.of(args[3]),
                StandardOpenOption.CREATE_NEW)))) {
            for (int i=0;i<count;i++) if (lab.labels(lab.sample(seed,i),i,output)) solved++;
        }
        System.out.println("seed="+seed+" "+solved+"/"+count+" solvable");
    }
}
