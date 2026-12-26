/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import baritone.pathing.sim.BoxList;
import static baritone.pathing.neural.Material.*;

/**
 * The input contract for Cadence-1. Populate point 0 with the source and the
 * next 1..10 points with feet positions, then call observe once. Axes rotate
 * with the next edge so there is no absolute position or compass leakage.
 */
public final class Frame {
    public static final int SCHEMA = 3;
    public static final int LOOK = 10;
    private static final double[] RANGES = {-0.6, 0.25, 1.1, 2.1, 3.25, 4.5, 6, 8};
    private static final int STATE = 72;
    public static final int SIZE = STATE + LOOK*4 + RANGES.length*7*6;
    public final float[] vector = new float[SIZE];
    final double[] x = new double[LOOK+1], y = new double[LOOK+1], z = new double[LOOK+1];
    private final BoxList boxes = new BoxList();
    int count;
    boolean terminal;
    double along, side, distance, speed, forwardSpeed, sideSpeed, remaining, stop, turn;
    double riseIn, gapIn, dropIn, ux, uz;
    double soulIn, soulOut, gapSpan;
    float yaw, lineYaw;
    int line;
    double lineDistance, lineGain, lineOffset, lineSpeed, lineCross, stopError;
    Material floor, cell;
    boolean low, unknown, lowLine, nearLava;

    public void point(int i, double px, double py, double pz) {
        x[i] = px; y[i] = py; z[i] = pz;
    }

    public boolean unknown() { return unknown; }
    public double distance() { return distance; }
    public double verticalError(Body b) { return y[1] - b.y; }
    public boolean finalEdge() { return terminal && count == 1; }

    public boolean settled(Body b) {
        return finalEdge() && distance <= 0.29 && Math.abs(verticalError(b)) <= 0.075
                && speed <= 0.055 && stopError < 0.36 && b.ground;
    }

    public void observe(Body b, MotionWorld world, int edges, boolean goalInView) {
        if (edges < 1 || edges > LOOK) throw new IllegalArgumentException("Invalid route window");
        count = edges;
        terminal = goalInView;
        unknown = false;
        double dx = x[1]-x[0], dz = z[1]-z[0];
        double length = Math.sqrt(dx*dx + dz*dz);
        ux = length == 0 ? 0 : dx/length;
        uz = length == 0 ? 1 : dz/length;
        dx = x[1]-b.x;
        dz = z[1]-b.z;
        distance = Math.sqrt(dx*dx + dz*dz);
        along = dx*ux + dz*uz;
        side = dx*uz - dz*ux;
        forwardSpeed = b.vx*ux + b.vz*uz;
        sideSpeed = b.vx*uz - b.vz*ux;
        speed = Math.sqrt(b.vx*b.vx + b.vz*b.vz);
        cell = world.at(block(b.x),block(b.y),block(b.z));
        floor = world.at(block(b.x),block(b.y-0.500001f),block(b.z));
        unknown = cell == UNKNOWN || floor == UNKNOWN;
        float friction = b.friction(floor.friction());
        double drag = b.water ? (b.sprint ? 0.9f : 0.8f) : (b.ground ? friction : 1f)*b.airDrag(0.91f);
        double factor = cell.speed() != 1 ? cell.speed() : floor.speed();
        if (!b.water) drag *= factor + (1-factor)*b.efficiency;
        double time = 1 / Math.max(0.04,1-drag);
        stop = forwardSpeed*time;
        stopError = Math.hypot(dx - b.vx*time,dz - b.vz*time);
        // Resolve lateral momentum before aiming, keeping the camera stable at a stop.
        double lateral = sideSpeed * Math.min(3,time);
        yaw = angle(dx-lateral*uz,dz+lateral*ux,ux,uz);
        remaining = distance;
        riseIn = gapIn = dropIn = 8;
        soulIn = floor.soul() ? 0 : 12;
        soulOut = 12;
        gapSpan = 0;
        Material next = AIR;
        double maxRise = 0, maxDrop = 0;
        turn = 0;
        for (int j=1; j<=edges; j++) {
            double delta = y[j]-y[j-1], a = x[j]-x[j-1], c = z[j]-z[j-1];
            double span = Math.sqrt(a*a + c*c);
            if (j == 2 && span > 0) turn = (a*uz - c*ux)/span;
            if (j > 1) remaining += span;
            if (span > 1.5 && remaining-span < gapIn) {
                gapIn = remaining-span;
                gapSpan = span;
            }
            Material dest = world.at(block(x[j]),block(y[j]-0.01),block(z[j]));
            if (j == 1) next = dest;
            if (dest.soul()) soulIn = Math.min(soulIn,remaining);
            else if (soulIn < 12) soulOut = Math.min(soulOut,remaining);
            maxRise = Math.max(maxRise,y[j]-y[0]);
            maxDrop = Math.max(maxDrop,y[0]-y[j]);
            unknown |= dest == UNKNOWN;
            if (delta > b.step + 1e-4 && dest != STAIRS && y[j]-b.y > b.step + 1e-4) {
                riseIn = Math.min(riseIn,remaining);
            }
            if (delta < -0.25) dropIn = Math.min(dropIn,remaining);
        }
        aimLine(b, world);
        if (!terminal) remaining = Math.max(10,remaining);
        low = nearLava = false;
        int n = STATE;
        for (int i=1; i<=LOOK; i++) {
            int j = Math.min(i,edges);
            double a = x[j]-b.x, c = z[j]-b.z;
            vector[n++] = norm((a*ux+c*uz)/4);
            vector[n++] = norm((a*uz-c*ux)/3);
            vector[n++] = norm((y[j]-b.y)/2);
            vector[n++] = bit(i<=edges);
        }
        // Samples are taken in the path frame at foot level and overhead.
        for (double ahead : RANGES) {
            for (int col=-3; col<=3; col++) {
                n = sample(world,b, b.x+ux*ahead+uz*col*0.89,b.z+uz*ahead-ux*col*0.89,n,col==0 && ahead>0);
            }
        }
        int i = 0;
        vector[i++] = norm(along);
        vector[i++] = norm(side*2);
        vector[i++] = norm(distance);
        vector[i++] = norm(verticalError(b));
        vector[i++] = norm(forwardSpeed*4);
        vector[i++] = norm(sideSpeed*6);
        vector[i++] = norm(speed*4);
        vector[i++] = norm(b.vy*3);
        vector[i++] = norm(remaining/4);
        vector[i++] = norm(remaining-stop);
        vector[i++] = norm(stop);
        vector[i++] = norm(turn);
        vector[i++] = bit(terminal);
        vector[i++] = bit(finalEdge());
        vector[i++] = norm(riseIn/3);
        vector[i++] = norm(gapIn/2);
        vector[i++] = norm(dropIn/2);
        vector[i++] = bit(low);
        vector[i++] = bit(b.ground);
        vector[i++] = bit(b.horizontal);
        vector[i++] = bit(b.minor);
        vector[i++] = bit(b.vertical);
        vector[i++] = bit(b.sprint);
        vector[i++] = bit(b.crouch);
        vector[i++] = bit(b.swim);
        vector[i++] = bit(b.water);
        vector[i++] = bit(b.lava);
        vector[i++] = bit(b.climbing);
        vector[i++] = bit(b.canSprint());
        vector[i++] = norm(b.jumpDelay/10.0);
        vector[i++] = norm(b.walkSpeed*6);
        vector[i++] = norm(b.jumpPower(floor)*1.5);
        vector[i++] = norm(b.effectiveGravity()*8);
        vector[i++] = norm(b.levitation);
        vector[i++] = norm(b.step);
        vector[i++] = norm(b.height/1.8);
        vector[i++] = norm((friction-0.6f)*2.5);
        vector[i++] = norm(factor);
        vector[i++] = norm(drag);
        vector[i++] = norm(b.efficiency);
        vector[i++] = norm(b.waterEfficiency);
        vector[i++] = norm(b.sneakSpeed);
        vector[i++] = norm(b.useSpeed);
        vector[i++] = norm(b.bounce);
        vector[i++] = bit(b.dolphinsGrace);
        vector[i++] = bit(b.slowFall);
        vector[i++] = bit(b.leatherBoots);
        vector[i++] = bit(b.weaving);
        vector[i++] = norm(lineDistance/6);
        vector[i++] = norm(lineOffset);
        vector[i++] = norm(lineGain);
        vector[i++] = norm(lineSpeed*4);
        vector[i++] = norm(lineCross*6);
        vector[i++] = norm(line/(double)LOOK);
        vector[i++] = bit(lowLine);
        vector[i++] = bit(line == count && terminal);
        vector[i++] = norm(stopError);
        vector[i++] = norm((lineDistance - lineSpeed*time)/2);
        vector[i++] = norm(remaining/10);
        vector[i++] = norm((x[count]-b.x)*uz/6 - (z[count]-b.z)*ux/6);
        // Effective speed alone cannot distinguish boots before contact, or
        // tell the actor how long the faster ground run will last.
        vector[i++] = norm(b.soulSpeed/3.0);
        vector[i++] = bit(floor.soul());
        vector[i++] = norm(soulIn/6);
        vector[i++] = norm(soulOut/6);
        vector[i++] = norm(gapSpan/4);
        vector[i++] = bit(nearLava);
        vector[i++] = norm((b.x-x[0])*ux+(b.z-z[0])*uz);
        vector[i++] = norm(maxRise/4);
        vector[i++] = norm(maxDrop/4);
        vector[i++] = norm((next.friction()-0.6f)*2.5);
        vector[i++] = norm(next.speed());
        vector[i++] = bit(next==SLIME);
        if (i != STATE || n != SIZE) throw new AssertionError("Observation layout");
    }

    // Expose a second bearing to the network. A direct line can cross an open
    // chamber even when the route hugs two walls. Avoid cutting through the
    // inside of a blocked corner. Steps and gaps retain their own approach.
    private void aimLine(Body b, MotionWorld world) {
        line = 1;
        lineYaw = yaw;
        lineDistance = distance;
        lineOffset = lineGain = 0;
        lineSpeed = forwardSpeed;
        lineCross = sideSpeed;
        lowLine = false;
        int base = block(y[0]+0.1);
        // A path is 1/16 below the block grid. Carpet and shallow snow
        // raise the feet slightly. These are still runnable straights.
        // Keep the real height in all terrain and stopping observations.
        if (y[0]<base-0.0625 || y[0]>base+0.125) return;
        int end = 0;
        double via = distance;
        for (int j=1; j<=count; j++) {
            double segment = Math.hypot(x[j]-x[j-1],z[j]-z[j-1]);
            if (y[j]<base-0.0625 || y[j]>base+0.125 || segment > 1.5 || segment < 0.5) break;
            if (j > 1) via += segment;
            end = j;
        }
        for (int j=end; j>=2; j--) {
            double dx = x[j]-b.x, dz = z[j]-b.z;
            double span = Math.hypot(dx,dz);
            if (span > 0.55 && span < 10.5 && clearLine(world,b,base,dx,dz,span)) {
                line = j;
                lineDistance = span;
                lineGain = via-span;
                double fx = dx/span, fz = dz/span;
                lineOffset = fx*uz-fz*ux;
                lineSpeed = b.vx*fx+b.vz*fz;
                lineCross = b.vx*fz-b.vz*fx;
                double correction = lineCross*Math.min(3,span*1.5);
                lineYaw = angle(dx-fz*correction,dz+fx*correction,fx,fz);
                return;
            }
            via -= Math.hypot(x[j]-x[j-1], z[j]-z[j-1]);
        }
        lowLine = false;
    }

    private boolean clearLine(MotionWorld world, Body b, int base, double dx, double dz, double span) {
        lowLine = false;
        int steps = (int)Math.ceil(span*4);
        int lastX0=Integer.MIN_VALUE, lastZ0=0, lastX1=0, lastZ1=0;
        for (int k=0; k<=steps; k++) {
            double t = k/(double)steps;
            double px = b.x+dx*t, pz = b.z+dz*t;
            // The player can already be flush against a pillar after cutting
            // a corner. Starting the extra margin inside that pillar hides
            // every exit, including a clear line moving away from the wall.
            // Grow the steering margin from the actual footprint over half
            // a block. The live swept collision and stop checks are unchanged.
            double half = Math.min(0.36, 0.3f-1e-6 + 0.12*span*t);
            int x0=block(px-half), z0=block(pz-half), x1=block(px+half), z1=block(pz+half);
            if (x0==lastX0 && x1==lastX1 && z0==lastZ0 && z1==lastZ1) continue;
            lastX0=x0; lastX1=x1; lastZ0=z0; lastZ1=z1;
            for (int ix=x0; ix<=x1; ix++) {
                for (int iz=z0; iz<=z1; iz++) {
                    Material support = world.at(ix,base-1,iz);
                    if (support != STONE && support != ICE && support != PACKED_ICE && support != BLUE_ICE
                            && support != SOUL_SOIL && support != SLIME && support != DIRT_PATH) return false;
                    Material surface=world.at(ix,base,iz);
                    // Keep tilled soil out of sprint-jump lanes. A single
                    // snow layer is visually present but has no collision.
                    if (surface!=AIR && surface!=CARPET && surface!=SNOW_1 && surface!=SNOW_2
                            || world.at(ix,base+1,iz) != AIR) return false;
                    lowLine |= world.at(ix,base+2,iz) != AIR;
                }
            }
        }
        return true;
    }

    private int sample(MotionWorld world, Body b, double px, double pz, int n, boolean center) {
        int bx=block(px), bz=block(pz), by=block(b.y+0.001);
        double height = -2, clearance = 3;
        Material material = AIR;
        for (int sy=by-2; sy<=by+2; sy++) {
            Material m = world.at(bx,sy,bz);
            unknown |= m == UNKNOWN;
            if (m == AIR) continue;
            if (m == LAVA) {
                nearLava |= Math.abs(px-b.x)<2 && Math.abs(pz-b.z)<2;
                material = LAVA;
            }
            if (sy == by && (m.liquid() || m.climbable() || m == COBWEB || m == BERRY)) material = m;
            boxes.clear();
            world.boxes(bx,sy,bz,boxes);
            for (int j=0; j<boxes.size(); j++) {
                if (px < boxes.get(j,0) || px >= boxes.get(j,3) || pz < boxes.get(j,2) || pz >= boxes.get(j,5)) continue;
                double top = boxes.get(j,4)-b.y, bottom = boxes.get(j,1)-b.y;
                if (bottom < 1.45) {
                    if (top > height) { height = top; material = m; }
                } else clearance = Math.min(clearance,bottom);
            }
        }
        if (center && clearance < 2.95) low = true;
        vector[n++] = norm(height);
        vector[n++] = bit(height < -1.1);
        vector[n++] = norm((clearance-1.8)/1.2);
        vector[n++] = norm((material.friction()-0.6f)*2.5);
        vector[n++] = norm(material.speed());
        vector[n++] = material.liquid() ? -1 : material.climbable() ? 1
                : material == COBWEB || material == BERRY || material == POWDER_SNOW ? -0.5f : 0;
        return n;
    }

    static float angle(double x, double z, double fallbackX, double fallbackZ) {
        return (float)Math.toDegrees(x*x + z*z > 0.0025 ? Math.atan2(-x,z) : Math.atan2(-fallbackX,fallbackZ));
    }

    private static int block(double d) { return (int)Math.floor(d); }
    private static float bit(boolean value) { return value ? 1 : 0; }
    private static float norm(double d) { return (float)Math.max(-1,Math.min(1,d)); }
}
