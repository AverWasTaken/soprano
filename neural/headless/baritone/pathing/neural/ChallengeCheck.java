/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import baritone.pathing.sim.BoxList;
import java.util.SplittableRandom;

/** Geometry invariants independent of the current teacher's skill. */
final class ChallengeCheck {
    private final Course course=new Course();
    private final BoxList boxes=new BoxList();

    public static void main(String[] args) {
        ChallengeCheck check=new ChallengeCheck();
        int checked=0;
        for (Course.Split split : new Course.Split[]{Course.Split.challenge_train,Course.Split.challenge_validation}) {
            SplittableRandom rng=new SplittableRandom(split.seed());
            for (int i=0; i<128*split.count(); i++) {
                Course.Kind kind=split.kind(i);
                Body b=check.course.build(kind,rng,split);
                check.checkRoute(b,split);
                checked++;
            }
        }
        System.out.println(checked+" challenge routes checked");
    }

    private void checkRoute(Body b, Course.Split split) {
        Guide g=course.guide;
        if ((int)(g.z(g.last())-g.z(0)-22)%3!=split.fold().ordinal()) throw new AssertionError("Wrong fold");
        space(b.x,b.y,b.z,1.8,b.ground);
        for (int i=0; i<=g.last(); i++) {
            double x=g.x(i), y=g.y(i), z=g.z(i);
            space(x,y,z,1.8,true);
            if (i==0) continue;
            double px=g.x(i-1), py=g.y(i-1), pz=g.z(i-1);
            double dx=Math.abs(x-px), dz=z-pz;
            if (dx>1 || dz<0 || dz>4 || dx+dz==0 || Math.abs(y-py)>1) throw new AssertionError(course.kind+" edge "+i);
            if (dx==1 && dz==1) {
                if (py!=y) throw new AssertionError(course.kind+" diagonal grade");
                space(px,y,z,1.8,true);
                space(x,y,pz,1.8,true);
            } else if (dz>1) {
                if (!b.canSprint() || dx!=0 || y>py) throw new AssertionError(course.kind+" takeoff");
                for (double k=pz; k<=z; k++) space(x,py,k,3.1,false);
            } else if (y>py+b.step) {
                space(px,py,pz,3.1,true);
            }
        }
    }

    private void space(double x, double y, double z, double height, boolean needSupport) {
        boxes.clear();
        for (int a=(int)Math.floor(x-0.3); a<=Math.floor(x+0.3); a++) {
            for (int d=(int)Math.floor(z-0.3); d<=Math.floor(z+0.3); d++) {
                for (int h=(int)Math.floor(y)-1; h<y+height; h++) course.world.boxes(a,h,d,boxes);
            }
        }
        boolean supported=false, blocked=false;
        for (int i=0; i<boxes.size(); i++) {
            if (boxes.get(i,0)>=x+0.3 || boxes.get(i,3)<=x-0.3 || boxes.get(i,2)>=z+0.3 || boxes.get(i,5)<=z-0.3) continue;
            supported|=boxes.get(i,4)==y;
            blocked|=boxes.get(i,4)>y && boxes.get(i,1)<y+height;
        }
        if (blocked || needSupport && !supported) {
            throw new AssertionError(course.kind+" at "+x+","+y+","+z+(blocked ? " blocked" : " unsupported"));
        }
    }
}
