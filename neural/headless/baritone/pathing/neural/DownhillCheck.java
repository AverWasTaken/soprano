/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;

import static baritone.pathing.neural.Material.*;

/** Check a continuous descent using the actual launch model and simulated mouse. */
public final class DownhillCheck {
    private final GridWorld field=new GridWorld(-5,-5,-5,11,15,27);
    private final Guide route=new Guide(21);
    private final Flight jump=new Flight(field,route);
    private final Flight.Plan plan=new Flight.Plan();
    private final MotionSim sim=new MotionSim(field);
    private final CadenceModel.Session network;
    private Body player;
    private int tests;

    private DownhillCheck(CadenceModel.Session network) {
        this.network=network;
    }

    private void build(int lip,int height,int stop) {
        field.clear();
        route.start(.5,0,.5);
        for (int z=-3;z<=16;z++) {
            int y=z<lip ? 0 : -height;
            for (int x=-4;x<=4;x++) field.put(x,y-1,z,STONE);
            if (z>0 && z<=stop) route.add(.5,y,z+.5);
        }
        Body b=player=new Body();
        b.x=b.z=.5;
        b.vz=.153;
        b.vy=-.0784;
        b.sprint=b.previousForward=b.ground=b.vertical=true;
        b.safeFallDistance=3;
    }

    private boolean choose(double offset) {
        return jump.targets(player,route,false,target->{
            if (!target.runout() || target.precise()) throw new AssertionError("wrong kind of jump");
            float[] scores=network.logits(jump.observe(player,target));
            return jump.choose(player,target,scores,true,plan,()->k->(float)(Math.rint((k.yaw()+offset)/.15)*.15));
        });
    }

    private void expect(boolean take,String label) {
        if (choose(.23)!=take) throw new AssertionError(label);
        if (take) replay();
        tests++;
    }

    private double replay() {
        Body b=player.copy();
        double start=player.y,apex=b.y;
        sim.reset(b);
        for (int i=0;i<plan.length;i++) {
            Keys k=plan.inputs[i];
            if (!k.sprint() || !jump.safe(b,plan,i,k,0,start)) throw new AssertionError("lost sprint or invalid motion "+i);
            sim.step(k);
            apex=Math.max(apex,b.y);
            if (!b.sprint || b.horizontal || b.vertical && !b.ground || b.water || b.lava || !b.safeFall(apex-b.y,i+1)
                    || b.ground && i>=plan.approach() && i<plan.length-1) throw new AssertionError("contact "+i);
        }
        if (!plan.sprintJump || !b.ground || b.y!=start-1 || !plan.inputs[plan.approach()].jump()) {
            throw new AssertionError("missed landing");
        }
        double z=b.z;
        for (int i=0;i<24;i++) {
            sim.step(Keys.NONE);
            if (b.horizontal || !b.ground || b.y!=start-1 || b.z>=route.z(route.last())-.5) {
                throw new AssertionError("unsafe coast");
            }
        }
        Body run=player.copy();
        sim.reset(run);
        Keys k=new Keys(1,0,false,true,false,0,0);
        for (int i=0;i<plan.length;i++) sim.step(k);
        if (z-run.z<.085) throw new AssertionError("no time gain "+(z-run.z));
        return z-run.z;
    }

    private void shortSteps() {
        build(2,1,14);
        route.start(.5,0,.5);
        for (int i=1;i<=14;i++) {
            int y=-Math.min(4,i-1);
            route.add(.5,y,i+.5);
            if (i>=3) {
                for (int x=-4;x<=4;x++) {
                    field.put(x,-2,i,AIR);
                    field.put(x,y-1,i,STONE);
                }
            }
        }
        player.z=1.148;
        Frame f=new Frame();
        route.update(player,field,f,true);
        MotionGuard guard=new MotionGuard(field,true,route,3);
        float[] scores=new float[Action.ALL.length];
        scores[Action.WALK.ordinal()]=1;
        scores[Action.SPRINT.ordinal()]=.8f;
        if (guard.downhill(player,f,route,scores)!=Action.SPRINT) throw new AssertionError("steep sprint");
        scores[Action.BRAKE.ordinal()]=2;
        if (guard.downhill(player,f,route,scores)!=null) throw new AssertionError("overrode brake");
        scores[Action.BRAKE.ordinal()]=0;
        // The player is partly over the following step while still
        // standing on a collision measured at the second tread.
        Body edge=player.copy();
        edge.z=4.035;
        edge.y=-2;
        edge.support(0,-3,3);
        if (!guard.supported(route,edge,0)) throw new AssertionError("supported heel");
        if (new MotionGuard(field,false,route,1).supported(route,edge,0)) throw new AssertionError("step limit");
        edge.ground=false;
        if (guard.supported(route,edge,0)) throw new AssertionError("air over third step");
        edge.ground=true;
        edge.z=4.21;
        if (guard.supported(route,edge,0)) throw new AssertionError("barely touching");
        edge.z=4.035;
        field.put(0,-4,4,AIR);
        if (guard.supported(route,edge,0)) throw new AssertionError("missing third tread");
        field.put(0,-4,4,STONE);
        tests+=5;
        field.put(0,-2,2,LAVA);
        if (guard.downhill(player,f,route,scores)!=null) throw new AssertionError("missing step");
        tests+=3;
    }

    private void hazards() {
        shortSteps();
        build(3,1,14);
        expect(true,"clear downhill");
        field.put(0,-2,5,LAVA);
        if (jump.safe(player,plan,0,plan.inputs[0],0,0)) throw new AssertionError("changed landing");
        tests++;
        for (Material block:new Material[]{AIR,UNKNOWN,LAVA,WATER,SLIME,HONEY,ICE,FARMLAND,FENCE}) {
            build(3,1,14);
            field.put(0,-2,4,block);
            expect(false,"unsupported landing "+block);
        }
        build(3,1,14);
        field.put(0,2,2,STONE);
        expect(false,"blocked head");
        build(3,1,14);
        field.put(0,-1,4,STONE);
        expect(false,"raised landing");
        build(3,2,14);
        expect(false,"two below");
        build(3,1,5);
        expect(false,"close stop");
        build(3,1,14);
        player.downhillAllowed=false;
        expect(false,"drop limit");
        player.downhillAllowed=true;
        player.sprintAllowed=false;
        expect(false,"sprint disabled");
        player.sprintAllowed=true;
        player.food=6;
        expect(false,"hunger");
        player.food=20;
        player.safeFallDistance=2;
        expect(false,"reduced safe fall");
        player.safeFallDistance=3;
        player.walkSpeed=.14;
        expect(false,"Speed II runs faster");
        build(3,1,14);
        player.jumpBoost=2;
        player.safeFallDistance=5;
        expect(true,"Jump Boost II");
        player.jumpBoostTicks=3;
        expect(false,"effect about to expire");
    }

    private void sweep(int count) {
        Random r=new Random(20304807);
        int accepted=0,immediate=0,ticks=0;
        double gain=0,minimum=Double.POSITIVE_INFINITY;
        for (int i=0;i<count;i++) {
            build(1+r.nextInt(4),1,14);
            player.x+=r.nextDouble()*.54-.27;
            player.z+=r.nextDouble()*.56-.28;
            player.vx=r.nextDouble()*.06-.03;
            player.vz=.12+r.nextDouble()*.17;
            if (i%4==1) player.walkSpeed=.085;
            player.jumpBoost=i%4>=2 ? 1+r.nextInt(2):0;
            player.safeFallDistance+=player.jumpBoost;
            if (choose(r.nextDouble()*2-1)) {
                double advance=replay();
                gain+=advance;
                minimum=Math.min(minimum,advance);
                ticks+=plan.length;
                accepted++;
                if (plan.approach()==0) immediate++;
            }
        }
        if (accepted==0) throw new AssertionError("no descent decisions");
        System.out.printf(java.util.Locale.ROOT,
                "Descents %d checks, %d/%d faster sprint jumps, immediate %d, %d ticks, gain mean %.4f min %.4f%n",
                tests,accepted,count,immediate,ticks,gain/accepted,minimum);
    }

    public static void main(String[] args) throws Exception {
        try (var input=Files.newInputStream(Path.of(args[0]))) {
            var lab=new DownhillCheck(CadenceModel.readFlight(input).new Session());
            lab.hazards();
            lab.sweep(args.length>1 ? Integer.parseInt(args[1]):128);
        }
    }
}
