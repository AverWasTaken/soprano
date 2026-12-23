/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import static baritone.pathing.neural.Material.*;

/**
 * A local time trial between the original guide, a direct line and sweeping
 * passes on either side. This only changes the guide offered to the actor.
 * All acceleration, collisions and stops are checked again at execution time.
 */
public final class RacingLine {
    private static final double[] OFFSETS={1.1,1.65,2.25,3.2,4.25,5.35,6.55,7.4,8.5,9.5,10.65,11.55,12.55,13.55,14.35};
    private static final double[] SLOPE_OFFSETS={1.65,3.2,5.35,8.5,11.55,14.35};
    private static final double MARGIN=0.405;
    private static final double LIMIT=Guide.MAX_DEVIATION-0.45;
    private final MotionWorld world;
    private final Guide original;
    private final LineTime clock=new LineTime();
    private final double x,z,ux,uz,span;
    private final int base,end;
    private static final int BLOCKED=-99, CLIMB_LOOK=6;
    // columns next to a bend, and the level the line has to stay on there
    private final Map<Long,Integer> bendLevels=new HashMap<>();
    private final boolean hills;
    private int proposals;
    private double originalTicks,bestTicks,peak;
    private Guide best;

    public RacingLine(MotionWorld world, Guide original, int end) {
        this.original=original;
        this.world=world;
        this.end=end;
        x=original.x(0);
        z=original.z(0);
        base=(int)Math.floor(original.y(0));
        boolean uneven=false;
        for (int i=1;i<=end;i++) uneven|=original.y(i)>base+1 || original.y(i)<base;
        hills=uneven || original.y(end)!=base;
        double dx=original.x(end)-x,dz=original.z(end)-z;
        span=Math.hypot(dx,dz);
        ux=dx/Math.max(1e-6,span);
        uz=dz/Math.max(1e-6,span);
        markBends();
    }

    public int proposals() { return proposals; }
    public double savedTicks() { return originalTicks-bestTicks; }
    public double peak() { return peak; }

    private static boolean room(MotionWorld world,double x,double y,double z) {
        int ix=(int)Math.floor(x),iy=(int)y,iz=(int)Math.floor(z);
        return world.at(ix,iy-1,iz)==STONE && world.at(ix,iy,iz)==AIR && world.at(ix,iy+1,iz)==AIR;
    }

    private static boolean lowerShoulder(MotionWorld world,double x,double y,double z) {
        return room(world,x,y-1,z) && world.at((int)Math.floor(x),(int)y+1,(int)Math.floor(z))==AIR;
    }

    /** A diagonal can be legal even when its center-to-center bearing
     * intersects the inner corner. Expose the open shoulder to the actor.
     * Its own clear-line observation can still skip the point at speed. */
    public static Guide corners(MotionWorld world,Guide line) {
        Guide result=null;
        for (int i=1;i<=line.last();i++) {
            double x=line.x(i),z=line.z(i),y=line.y(i),sx=line.x(i-1),sz=line.z(i-1);
            boolean hop=line.shallow(i);
            double high=line.y(i-1);
            boolean down=y==high-1;
            if (Math.abs(x-sx)==1 && Math.abs(z-sz)==1 && (y==high || down) && Math.floor(y)==y
                    && room(world,sx,high,sz)
                    && (down ? lowerShoulder(world,x,high,z) : room(world,x,y,z))) {
                boolean across=room(world,x,high,sz) || !down && Corner.vineFloor(world,x,high,sz);
                boolean along=room(world,sx,high,z) || !down && Corner.vineFloor(world,sx,high,z);
                boolean lowAcross=!across && lowerShoulder(world,x,high,sz);
                boolean lowAlong=!along && lowerShoulder(world,sx,high,z);
                // A hillside can leave the shoulder a block below us and
                // the inside corner a block above us. Give Flight a chance
                // to clear that corner instead of rubbing against its face.
                boolean split=!down && (lowAcross && room(world,sx,y+1,z) || lowAlong && room(world,x,y+1,sz));
                // In a low cave, a two-block wall can rule out jumping
                // entirely. Let the network aim past the wall over the
                // lower shoulder. This is a bearing, not a new landing.
                boolean openX=across || lowAcross;
                boolean openZ=along || lowAlong;
                // Walk across the supported side before descending beside
                // a hole. Aiming diagonally at the lower landing can leave
                // the projected stop over the void on every other tick.
                if (split || openX!=openZ && (!down || across || along)) {
                    if (result==null) {
                        result=new Guide(2*line.last()+1);
                        result.start(line.x(0),line.y(0),line.z(0));
                        for (int j=1;j<i;j++) result.add(line.x(j),line.y(j),line.z(j),line.shallow(j));
                    }
                    if (split) hop=true;
                    else result.turn(openX ? x:sx,high,openX ? sz:z);
                }
            }
            if (result!=null) result.add(x,y,z,hop);
        }
        return result==null ? line:result;
    }

    /**
     * Restrict the search to a continuous stretch of ordinary ground.
     * Favor returning to the same level. If that would give up eight
     * or more blocks of usable ground, compare passes between levels.
     * Leave deep drops, ice, post jumps and liquids to other models.
     */
    public static int window(Guide advice,MotionWorld world) {
        return window(advice,world,0);
    }

    private static int window(Guide advice,MotionWorld world,int start) {
        double base=advice.y(start);
        if (advice.last()-start<5 || Math.floor(base)!=base) return 0;
        int end=start,last=start;
        for (int i=start;i<=advice.last();i++) {
            double y=advice.y(i);
            if (Math.floor(y)!=y || y<base-2 || y>base+3 || i>start && Math.abs(y-advice.y(i-1))>1
                    || !room(world,advice.x(i),y,advice.z(i))) break;
            if (i>start && Math.hypot(advice.x(i)-advice.x(i-1),advice.z(i)-advice.z(i-1))>1.5) break;
            if (y==base) end=i;
            last=i;
        }
        // A blocked or special edge after a climb can require a precise
        // approach. Leave that section of the guide intact until rebasing.
        if (last==advice.last() && last-end>=8) return last;
        return end-start>=5 ? end : 0;
    }

    /** A staircase near the start should not hide a field later in the path.
     * Wait for a real landing on that level before scoring the alternatives. */
    public static int nextWindow(Guide advice,MotionWorld world,int examined) {
        for (int i=Math.max(5,examined+1);i+8<=advice.last();i++) {
            int end=window(advice,world,i);
            if (end<i+8) continue;
            double distance=0;
            for (int j=i+1;j<=end;j++) {
                if (advice.y(j)!=advice.y(i)) return i;
                distance+=Math.hypot(advice.x(j)-advice.x(j-1),advice.z(j)-advice.z(j-1));
            }
            if (distance>Math.hypot(advice.x(end)-advice.x(i),advice.z(end)-advice.z(i))+0.04) return i;
            i=end;
        }
        return Integer.MAX_VALUE;
    }

    // A* already went around this block. One high is low enough to climb, and
    // then the line hopped over the very corner it was asked to turn at. Same
    // for its neighbours, or we just hop over the block next to it. If it's
    // part of the hill the route climbs right after the bend, it's a step. A
    // lone block in front of that hill is still only in the way.
    private void markBends() {
        for (int i=1;i<=end;i++) {
            double y=original.y(i-1),sx=original.x(i-1),sz=original.z(i-1),tx=original.x(i),tz=original.z(i);
            if (original.y(i)!=y || Math.abs(tx-sx)!=1 || Math.abs(tz-sz)!=1) continue;
            Set<Long> hill=Set.of();
            for (int j=i+1;j<=Math.min(end,i+CLIMB_LOOK) && hill.isEmpty();j++) {
                if (original.y(j)>y) hill=hill((int)Math.floor(original.x(j)),(int)y,(int)Math.floor(original.z(j)));
            }
            markCorner(tx,(int)y,sz,hill);
            markCorner(sx,(int)y,tz,hill);
        }
    }

    private void markCorner(double px,int y,double pz,Set<Long> hill) {
        int ix=(int)Math.floor(px),iz=(int)Math.floor(pz);
        if (world.at(ix,y,iz)!=STONE || hill.contains(column(ix,iz))) return;
        for (int i=-2;i<=2;i++) for (int j=-2;j<=2;j++) {
            long c=column(ix+i,iz+j);
            if (!hill.contains(c)) bendLevels.put(c,y);
        }
    }

    // everything that sticks out of the floor and touches this step
    private Set<Long> hill(int sx,int y,int sz) {
        Set<Long> found=new HashSet<>();
        ArrayDeque<int[]> todo=new ArrayDeque<>();
        todo.add(new int[]{sx,sz});
        while (!todo.isEmpty()) {
            int[] at=todo.poll();
            int ix=at[0],iz=at[1];
            if (Math.max(Math.abs(ix-sx),Math.abs(iz-sz))>CLIMB_LOOK+2 || world.at(ix,y,iz)!=STONE || !found.add(column(ix,iz))) continue;
            for (int side=-1;side<=1;side+=2) {
                todo.add(new int[]{ix+side,iz});
                todo.add(new int[]{ix,iz+side});
            }
        }
        return found;
    }

    private static long column(int ix,int iz) {
        return (long)ix<<32 | iz&0xffffffffL;
    }

    private int height(int ix,int iz,boolean steps) {
        int h=climb(ix,iz,steps);
        if (h==BLOCKED || bendLevels.isEmpty()) return h;
        Integer level=bendLevels.get(column(ix,iz));
        return level!=null && base+h>level ? BLOCKED : h;
    }

    private int climb(int ix,int iz,boolean steps) {
        int h=0;
        if (steps && hills) {
            if (world.at(ix,base,iz)==STONE) {
                // Follow a contiguous slope up. A low ceiling cannot be
                // mistaken for a platform above an air pocket.
                while (h<3 && world.at(ix,base+h,iz)==STONE) h++;
            } else {
                while (h> -2 && world.at(ix,base+h-1,iz)==AIR) h--;
            }
        } else if (steps && world.at(ix,base,iz)==STONE) {
            if (world.at(ix,base-1,iz)!=STONE) return BLOCKED;
            h=1;
        }
        int y=base+h;
        if (world.at(ix,y-1,iz)!=STONE || world.at(ix,y,iz)!=AIR
                || world.at(ix,y+1,iz)!=AIR || world.at(ix,y+2,iz)!=AIR) return BLOCKED;
        return h;
    }

    private boolean leg(Guide line,double tx,double tz,boolean steps) {
        int last=line.last();
        double sx=line.x(last),sz=line.z(last);
        double dx=tx-sx,dz=tz-sz,d=Math.hypot(dx,dz);
        if (d<1e-5) return true;
        int n=Math.max(1,(int)Math.round(d));
        int lx=Integer.MIN_VALUE,hx=0,lz=0,hz=0;
        // Sample at most a quarter block apart. Margin exceeds the body
        // radius to cover the interval between samples at diagonal corners.
        int sub=(int)Math.ceil(d*5/n);
        int previous=(int)line.y(last)-base;
        for (int i=0;i<=n*sub;i++) {
            double t=i/(double)(n*sub),px=sx+dx*t,pz=sz+dz*t;
            int x0=(int)Math.floor(px-MARGIN),x1=(int)Math.floor(px+MARGIN);
            int z0=(int)Math.floor(pz-MARGIN),z1=(int)Math.floor(pz+MARGIN);
            if (x0!=lx || x1!=hx || z0!=lz || z1!=hz) {
                int low=Integer.MAX_VALUE,high=Integer.MIN_VALUE;
                for (int ix=x0;ix<=x1;ix++) {
                    for (int iz=z0;iz<=z1;iz++) {
                        int h=height(ix,iz,steps);
                        if (h==BLOCKED) return false;
                        low=Math.min(low,h);
                        high=Math.max(high,h);
                    }
                }
                if (hills && high-low>1) return false;
                lx=x0; hx=x1; lz=z0; hz=z1;
            }
            if (i>0 && i%sub==0) {
                if (original.lateralSquared(px,pz)>LIMIT*LIMIT) return false;
                int h=height((int)Math.floor(px),(int)Math.floor(pz),steps);
                if (h==BLOCKED || Math.abs(h-previous)>1) return false;
                line.add(px,base+h,pz);
                previous=h;
            }
        }
        return true;
    }

    /** Shared with the simulator. The outer two legs can have different lengths. */
    Guide trace(double side,double enter,double leave,boolean steps) {
        if (span<1 || Math.abs(side)>LIMIT || enter<0 || leave<0 || enter+leave>span+1e-5) return null;
        Guide line=new Guide((int)Math.ceil(span+Math.abs(side)*2)+6);
        line.start(x,base,z);
        if (side!=0 && (!leg(line,x+ux*enter+uz*side,z+uz*enter-ux*side,steps)
                || !leg(line,x+ux*(span-leave)+uz*side,z+uz*(span-leave)-ux*side,steps))) return null;
        if (!leg(line,original.x(end),original.z(end),steps) || line.y(line.last())!=original.y(end)) return null;
        return line;
    }

    private void consider(Guide line,Body b,CadenceModel.Session actor) {
        if (line==null) return;
        proposals++;
        double ticks=clock.estimate(line,b,actor,world);
        if (ticks<bestTicks) {
            best=line;
            bestTicks=ticks;
        }
    }

    // Between nearby crests compare staying high with dropping to the
    // bottom and climbing again. Both endpoints are real support, and trace
    // has checked every intervening column for the lower, walkable floor.
    // A shallow span never grants permission to jump over a hole.
    static Guide crests(Guide ground) {
        if (ground==null) return null;
        Guide high=new Guide(ground.last()+1);
        high.start(ground.x(0),ground.y(0),ground.z(0));
        boolean any=false;
        for (int i=1;i<=ground.last();i++) {
            boolean skip=false;
            if (ground.y(i)<ground.y(i-1)) {
                int j=i+1;
                while (j<ground.last() && ground.y(j)==ground.y(i)) j++;
                double d=Math.hypot(ground.x(j)-ground.x(i-1),ground.z(j)-ground.z(i-1));
                if (ground.y(j)==ground.y(i-1) && d>=1.6 && d<=4.05) {
                    i=j;
                    skip=any=true;
                }
            }
            high.add(ground.x(i),ground.y(i),ground.z(i),skip);
        }
        return any ? high : null;
    }

    // At different elevations a flat side pass cannot reach the end.
    // Enter by the first change of height and turn back only when there
    // is room to run out at the new level. Keep the same sweep and cap
    // as the rest of the line search. The simulator times these same passes.
    void slopes(java.util.function.Consumer<Guide> visit) {
        double first=0,tail=0;
        int finish=(int)original.y(end)-base;
        while (first<span*.46 && height((int)Math.floor(x+first*ux),(int)Math.floor(z+first*uz),true)==0)
            first+=.4;
        while (tail<span*.46 && height((int)Math.floor(x+(span-tail)*ux),(int)Math.floor(z+(span-tail)*uz),true)==finish)
            tail+=.4;
        double enter=Math.min(span*.46,Math.max(span*.2,first-.9));
        double leave=Math.min(span*.46,Math.max(span*.2,tail-.9));
        for (double offset:SLOPE_OFFSETS) {
            if (offset>span*.52) break;
            for (int sign:new int[]{1,-1}) {
                Guide pass=trace(sign*offset,enter,leave,true);
                if (pass!=null) visit.accept(pass);
            }
        }
    }

    public Guide choose(Body b,CadenceModel.Session actor,boolean jumps) {
        if (end==0 || span<4.5 || span>72 || b.slowFall || b.jumpBoost>2
                || b.walkSpeed<0.07 || b.walkSpeed>0.145 || b.useSpeed<1) return original;
        Guide baseLine=new Guide(end+1);
        baseLine.start(x,base,z);
        boolean rises=false;
        for (int i=1;i<=end;i++) {
            baseLine.add(original.x(i),original.y(i),original.z(i));
            rises|=original.y(i)!=base;
        }
        boolean slope=original.y(end)!=base;
        if (!rises && baseLine.length()-span<0.04) return original;

        // Preserve the shorter same-height comparison that can see an
        // opening near the start. Score it again with the climb included,
        // so a late bend or a steeper approach cannot hide its cost.
        Guide shortPass=original;
        if (slope) {
            int prefix=end-1;
            while (prefix>=5 && original.y(prefix)!=base) prefix--;
            if (prefix>=5) shortPass=new RacingLine(world,original,prefix).choose(b,actor,jumps);
            if (!jumps) return shortPass;
        }

        proposals=1;
        originalTicks=bestTicks=clock.estimate(baseLine,b,actor,world);
        Guide direct=trace(0,0,0,jumps);
        consider(direct,b,actor);
        if (jumps && b.canSprint()) consider(crests(direct),b,actor);
        // If the straight, flat line is free, a side pass cannot be shorter.
        // Otherwise find the first and last obstacles so that we can move
        // aside smoothly on the approach and head back as soon as it opens.
        double first=span,last=0;
        for (double t=0;!slope && t<span;t+=0.4) {
            double px=x+ux*t,pz=z+uz*t;
            if (height((int)Math.floor(px),(int)Math.floor(pz),false)!=0) {
                first=Math.min(first,t);
                last=t;
            }
        }
        if (slope) {
            if (shortPass!=original) consider(shortPass,b,actor);
            slopes(pass->{
                consider(pass,b,actor);
                if (b.canSprint()) consider(crests(pass),b,actor);
            });
        } else if (first<span || best==null) {
            double approach=Math.min(span*0.46,Math.max(0.5,first-0.9));
            double exit=Math.min(span*0.46,Math.max(0.5,span-last-0.9));
            for (int sign:new int[]{1,-1}) {
                int accepted=0,slopes=0;
                for (double offset:OFFSETS) {
                    double side=sign*offset;
                    if (offset>Math.min(LIMIT,span*0.60)) break;
                    Guide pass=trace(side,approach,exit,false);
                    if (pass==null && Math.max(approach,exit)>2) {
                        pass=trace(side,approach*0.53,exit*0.53,false);
                    }
                    if (pass==null) {
                        if (jumps && slopes<3) {
                            // A shoulder with one rise can still be faster
                            // than climbing every step or going all the way
                            // around the hill. Score it with the same actor.
                            Guide shoulder=trace(side,approach,exit,true);
                            if (shoulder!=null) {
                                slopes++;
                                consider(shoulder,b,actor);
                                if (b.canSprint()) consider(crests(shoulder),b,actor);
                            }
                        }
                        continue;
                    }
                    consider(pass,b,actor);
                    // Farther paths on the same unobstructed side add length
                    // without avoiding another obstacle.
                    if (++accepted>=2) break;
                }
            }
        }
        if (best==null || savedTicks()<0.75) return original;
        Guide result=new Guide(best.last()+original.last()-end+1);
        result.start(x,base,z);
        for (int i=1;i<=best.last();i++) {
            result.add(best.x(i),best.y(i),best.z(i),best.shallow(i));
            peak=Math.max(peak,Math.sqrt(original.lateralSquared(best.x(i),best.z(i))));
        }
        for (int i=end+1;i<=original.last();i++) result.add(original.x(i),original.y(i),original.z(i));
        return result;
    }
}
