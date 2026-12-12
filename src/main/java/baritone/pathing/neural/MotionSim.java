/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import baritone.pathing.sim.BoxList;
import baritone.pathing.sim.SweptCollision;

import static baritone.pathing.neural.Material.*;

/**
 * A client movement tick on static block geometry. State lives across ticks:
 * input edges, support, pose, fluid contacts and the delayed stuck multiplier
 * all affect the next action. No Minecraft classes are loaded by the simulator.
 */
public final class MotionSim {
    private static final float HALF = 0.3f;
    private static final float RAD = (float)(Math.PI / 180);
    private static final double ANGLE_UNITS = 65536 / (Math.PI * 2);
    private static final float[] SINE = new float[65536];
    static {
        for (int i=0; i<SINE.length; i++) SINE[i] = (float)Math.sin(i / ANGLE_UNITS);
    }

    private final MotionWorld world;
    private final SweptCollision collision;
    private final BoxList supportBoxes = new BoxList();
    private final FluidCurrent waterCurrent = new FluidCurrent(), lavaCurrent = new FluidCurrent();
    private Body b;
    private int supportX, supportY, supportZ;
    private boolean supported, eyesWet;
    private double liquidHeight;
    private Material stuck = AIR;
    private float inputLeft, inputForward, sin, cos;

    public MotionSim(MotionWorld world) {
        this.world = world;
        this.collision = new SweptCollision(world);
    }

    public void reset(Body body) {
        b = body;
        liquidHeight = 0;
        world.pose(b.y,b.fallDistance,b.leatherBoots,b.previousSneak);
        b.climbing = feet().climbable();
        stuck = AIR;
        eyesWet = false;
        supported = b.ground && findSupport(b.x, b.z);
    }

    private static int floor(double n) { return (int)Math.floor(n); }
    private static float sin(float degrees) {
        double a = degrees * RAD;
        float value = SINE[(int)(Math.abs(a) * ANGLE_UNITS + 0.5) & 65535];
        return a < 0 ? -value : value;
    }
    private static float cos(float degrees) {
        return SINE[(int)(Math.abs(degrees * RAD) * ANGLE_UNITS + 16384.5) & 65535];
    }

    private Material feet() { return world.at(floor(b.x), floor(b.y), floor(b.z)); }

    private Material under(float distance) {
        int y = floor(b.y - distance);
        // A short probe above a fence or wall still belongs to its supporting cell.
        return supported ? world.at(supportX,Math.min(y,supportY),supportZ) : world.at(floor(b.x),y,floor(b.z));
    }

    public void step(Keys k) { step(k, k.yaw()); }

    /** Soprano may override movement yaw while view yaw still controls the glancing-collision test. */
    public void step(Keys k, float viewYaw) {
        world.pose(b.y,b.fallDistance,b.leatherBoots,b.previousSneak);
        boolean wasUnderwater = eyesWet;
        if (world.hasEffects()) sampleFluids();
        b.swim = b.sprint && (b.swim ? b.water : eyesWet && feet() == WATER);
        boolean forcedLow = b.height < 1.8f && !fits(1.8f);
        b.crouch = !b.swim && (b.previousSneak || forcedLow) && fits(1.5f);
        boolean slow = b.crouch || b.height == 0.6f && !b.water;
        boolean canRun = b.food > 6 && !b.blind && b.sprintAllowed && (!b.water || wasUnderwater);
        if (b.sprintTriggerTime > 0) b.sprintTriggerTime--;
        if (b.previousSneak || b.itemBlocksSprint || k.forward() < 0) b.sprintTriggerTime = 0;
        if (!b.sprint && k.forward() > 0 && canRun && !b.itemBlocksSprint && (!slow || eyesWet)) {
            if (!b.previousForward) {
                if (b.sprintTriggerTime > 0) b.sprint = true;
                else b.sprintTriggerTime = b.sprintWindow;
            }
            if (k.sprint()) b.sprint = true;
        }
        if (b.swim) {
            if (b.food <= 6 || b.blind || !b.water || k.forward() <= 0 && !b.ground && !k.sneak()) b.sprint = false;
        } else if (!canRun || k.forward() <= 0 || b.horizontal && !b.minor) {
            b.sprint = false;
        }
        if (b.water && k.sneak()) b.vy -= 0.04f;
        if (b.jumpDelay > 0) b.jumpDelay--;
        if (b.vx*b.vx + b.vz*b.vz < 9e-6) b.vx = b.vz = 0;
        if (Math.abs(b.vy) < 0.003) b.vy = 0;
        input(k, slow);
        Material ground = under(0.500001f);
        if (!k.jump()) {
            b.jumpDelay = 0;
        } else if (liquidHeight > (b.ground ? 0.4 : 0)) {
            b.vy += 0.04f;
        } else if (b.ground && b.jumpDelay == 0) {
            float up = b.jumpPower(feet() == HONEY ? HONEY : ground);
            if (up > 1e-5f) {
                b.vy = Math.max(b.vy, up);
                if (b.sprint) {
                    b.vx -= sin * 0.2;
                    b.vz += cos * 0.2;
                }
            }
            b.jumpDelay = 10;
        }
        if (b.swim) {
            double look = -sin(k.pitch());
            if (look <= 0 || k.jump() || world.at(floor(b.x),floor(b.y + 0.9),floor(b.z)).liquid()) {
                b.vy += (look - b.vy) * (look < -0.2 ? 0.085 : 0.06);
            }
        }
        world.pose(b.y,b.fallDistance,b.leatherBoots,k.sneak());
        double oldX = b.x, oldY = b.y, oldZ = b.z;
        if (b.water || b.lava) fluid(k, viewYaw);
        else air(k, viewYaw, ground);
        if (b.ground && under(0.2f) == SLIME && !k.sneak() && Math.abs(b.vy) < 0.1) {
            double drag = 0.4 + Math.abs(b.vy)*0.2;
            b.vx *= drag;
            b.vz *= drag;
        }
        if (world.hasEffects()) insideBlocks(oldX, oldY, oldZ);
        if (b.ground || b.climbing || b.water || b.slowFall || b.levitation > 0 || stuck != AIR) {
            b.fallDistance = 0;
        } else if (b.y < oldY) b.fallDistance += oldY - b.y;
        float desired = b.swim ? 0.6f : k.sneak() ? 1.5f : 1.8f;
        if (desired > b.height && !fits(desired)) desired = fits(1.5f) ? 1.5f : 0.6f;
        b.height = desired;
        b.previousSneak = k.sneak();
        b.previousForward = k.forward() > 0;
    }

    private boolean fits(float height) {
        return !collision.intersects(b.x-HALF+1e-7,b.y+1e-7,b.z-HALF+1e-7,
                b.x+HALF-1e-7,b.y+height-1e-7,b.z+HALF-1e-7);
    }

    private void input(Keys k, boolean slow) {
        sin = sin(k.yaw());
        cos = cos(k.yaw());
        float x = k.left(), z = k.forward();
        float length = (float)Math.sqrt(x*x + z*z);
        if (length == 0) {
            inputLeft = inputForward = 0;
            return;
        }
        x = x / length * 0.98f * b.useSpeed;
        z = z / length * 0.98f * b.useSpeed;
        if (slow) {
            x *= b.sneakSpeed;
            z *= b.sneakSpeed;
        }
        length = (float)Math.sqrt(x*x + z*z);
        if (length == 0) {
            inputLeft = inputForward = 0;
            return;
        }
        float inverse = 1f / length;
        x *= inverse;
        z *= inverse;
        float slope = Math.min(Math.abs(x),Math.abs(z)) / Math.max(Math.abs(x),Math.abs(z));
        float scaled = Math.min(1f, length * (float)Math.sqrt(1f + slope*slope));
        inputLeft = x * scaled;
        inputForward = z * scaled;
    }

    private void accelerate(float speed) {
        double x = inputLeft, z = inputForward, square = x*x + z*z;
        if (square < 1e-7) return;
        if (square > 1) {
            double length = Math.sqrt(square);
            x /= length;
            z /= length;
        }
        x *= speed;
        z *= speed;
        b.vx += x*cos - z*sin;
        b.vz += z*cos + x*sin;
    }

    private void air(Keys k, float viewYaw, Material ground) {
        float friction = b.ground ? b.friction(ground.friction()) : 1f;
        float speed = b.speed(b.sprint);
        if (!b.ground) speed = b.sprint ? 0.025999999f : 0.02f;
        else if (friction > 0.6) speed *= 0.21600002f / (friction * friction * friction);
        accelerate(speed);
        if (feet().climbable()) {
            b.vx = Math.max(-0.15f, Math.min(0.15f,b.vx));
            b.vz = Math.max(-0.15f, Math.min(0.15f,b.vz));
            b.vy = Math.max(k.sneak() ? 0 : -0.15f,b.vy);
        }
        boolean powder = feet() == POWDER_SNOW && b.leatherBoots;
        move(k, viewYaw);
        double dy = (b.horizontal || k.jump()) && (b.climbing || powder) ? 0.2 : b.vy;
        if (b.levitation > 0) dy += (0.05 * b.levitation - dy) * 0.2;
        else dy -= b.effectiveGravity();
        float drag = friction * b.airDrag(0.91f);
        b.vx *= drag;
        b.vz *= drag;
        b.vy = dy * b.airDrag(0.98f);
    }

    private void sampleFluids() {
        b.water = b.lava = eyesWet = false;
        waterCurrent.clear();
        lavaCurrent.clear();
        liquidHeight = 0;
        double eye = b.y + (b.height == 0.6f ? 0.4f : b.height == 1.5f ? 1.27f : 1.62f);
        for (int x=floor(b.x-HALF+0.001); x<=floor(b.x+HALF-0.001); x++) {
            for (int y=floor(b.y+0.001); y<=floor(b.y+b.height-0.001); y++) {
                for (int z=floor(b.z-HALF+0.001); z<=floor(b.z+HALF-0.001); z++) {
                    Material type = world.at(x,y,z);
                    if (!type.liquid()) continue;
                    double top = world.fluidTop(x,y,z,type);
                    if (top < b.y+0.001) continue;
                    b.water |= type == WATER;
                    b.lava |= type == LAVA;
                    (type==WATER ? waterCurrent : lavaCurrent).sample(world,type,x,y,z,top-b.y);
                    liquidHeight = Math.max(liquidHeight, top-b.y);
                    if (type == WATER && floor(b.x) == x && floor(b.z) == z && eye >= y && eye <= top) eyesWet = true;
                }
            }
        }
        if (b.water || b.lava) FluidCurrent.push(b,waterCurrent,lavaCurrent);
    }

    private void fluid(Keys k, float viewYaw) {
        double oldY = b.y;
        boolean falling = b.vy <= 0;
        double gravity = b.effectiveGravity();
        float drag = b.sprint ? 0.9f : 0.8f, speed = 0.02f;
        if (b.water) {
            float a = b.waterEfficiency * (b.ground ? 1f : 0.5f);
            drag += (0.54600006f - drag) * a;
            speed += (b.speed(b.sprint) - speed) * a;
            if (b.dolphinsGrace) drag = 0.96f;
        } else drag = 0.5f;
        accelerate(speed);
        move(k, viewYaw);
        if (b.water && b.horizontal && b.climbing) b.vy = 0.2;
        b.vx *= drag;
        b.vz *= drag;
        boolean deepLava = !b.water && liquidHeight > 0.4;
        b.vy *= deepLava ? 0.5f : 0.8f;
        if (!deepLava && gravity != 0 && !b.sprint) {
            double sink = gravity / 16;
            b.vy = falling && Math.abs(b.vy - 0.005) >= 0.003 && Math.abs(b.vy - sink) < 0.003
                    ? -0.003 : b.vy - sink;
        }
        if (!b.water) b.vy -= gravity / 4;
        if ((k.jump() || b.swim) && b.horizontal && freeOfFluid(b.x+b.vx, oldY+b.vy+0.6f, b.z+b.vz)) {
            b.vy = 0.3f;
        }
    }

    private boolean freeOfFluid(double x, double y, double z) {
        if (collision.intersects(x-HALF,y,z-HALF,x+HALF,y+b.height,z+HALF)) return false;
        for (int i=floor(x-HALF); i<=floor(x+HALF); i++)
            for (int j=floor(y); j<=floor(y+b.height); j++)
                for (int k=floor(z-HALF); k<=floor(z+HALF); k++)
                    if (world.at(i,j,k).liquid()) return false;
        return true;
    }

    private void move(Keys k, float viewYaw) {
        double dx = b.vx, dy = b.vy, dz = b.vz;
        if (stuck != AIR) {
            double horizontal = switch (stuck) {
                case COBWEB -> b.weaving ? 0.5 : 0.25;
                case BERRY -> 0.8f;
                default -> 0.9f;
            };
            dx *= horizontal;
            dz *= horizontal;
            dy *= switch (stuck) {
                case COBWEB -> b.weaving ? 0.25 : 0.05f;
                case BERRY -> 0.75;
                default -> 1.5;
            };
            b.vx = b.vy = b.vz = 0;
            stuck = AIR;
        }
        if (k.sneak() && dy <= 0 && (b.ground || b.fallDistance < b.step && supportAt(0,0,b.step - b.fallDistance))) {
            while (dx != 0 && !supportAt(dx,0,b.step)) dx = backOff(dx);
            while (dz != 0 && !supportAt(0,dz,b.step)) dz = backOff(dz);
            while (dx != 0 && dz != 0 && !supportAt(dx,dz,b.step)) {
                dx = backOff(dx);
                dz = backOff(dz);
            }
        }
        double[] clipped = collision.move(b.x,b.y,b.z,HALF,b.height,b.step,b.ground,dx,dy,dz);
        double cx = clipped[0], cy = clipped[1], cz = clipped[2];
        double squared = cx*cx + cy*cy + cz*cz;
        if (squared > 1e-7 || dx*dx + dy*dy + dz*dz - squared < 1e-7) {
            b.x += cx;
            b.y += cy;
            b.z += cz;
        }
        boolean hitX = Math.abs(cx - dx) >= 1e-5f;
        boolean hitZ = Math.abs(cz - dz) >= 1e-5f;
        b.horizontal = hitX || hitZ;
        b.minor = b.horizontal && glancing(cx,cz,viewYaw);
        b.vertical = dy != cy;
        b.ground = b.vertical && dy < 0;
        b.climbing = feet().climbable();
        supported = b.ground && (findSupport(b.x,b.z) || findSupport(b.x-cx,b.z-cz));
        double bounce = k.sneak() ? 0 : b.bounce;
        if (hitX) b.vx = -b.vx * bounce;
        if (hitZ) b.vz = -b.vz * bounce;
        if (b.vertical) {
            double g = b.effectiveGravity();
            if (b.ground) {
                Material landed = under(0.2f);
                if (-b.vy <= g || k.sneak() || landed == HONEY) bounce = 0;
                else if (landed == SLIME) bounce = 1;
            }
            if (bounce > 0 && b.vy != 0) {
                double fraction = cy / b.vy;
                b.vy = (fraction * g - b.vy) * (1 + fraction * (b.airDrag(0.98f) - 1.0)) * bounce;
            } else b.vy = 0;
        }
        Material cell = feet();
        float factor = cell.speed();
        if (factor == 1 && cell != WATER) factor = under(0.500001f).speed();
        factor += b.efficiency * (1f - factor);
        b.vx *= factor;
        b.vz *= factor;
    }

    private boolean glancing(double mx, double mz, float viewYaw) {
        double s = sin(viewYaw), c = cos(viewYaw);
        double x = inputLeft*c - inputForward*s;
        double z = inputForward*c + inputLeft*s;
        double intent = x*x + z*z, actual = mx*mx + mz*mz;
        return intent >= 1e-5f && actual >= 1e-5f
                && Math.acos((x*mx + z*mz) / Math.sqrt(intent*actual)) < 0.13962634f;
    }

    private static double backOff(double d) {
        return Math.abs(d) <= 0.05 ? 0 : d - Math.copySign(0.05,d);
    }

    private boolean supportAt(double dx, double dz, double drop) {
        return collision.intersects(b.x-HALF+1e-7+dx,b.y-drop-1e-7,b.z-HALF+1e-7+dz,
                b.x+HALF-1e-7+dx,b.y,b.z+HALF-1e-7+dz);
    }

    /** Ground can be under a corner after passing a rim. Use the nearest supporting cell. */
    private boolean findSupport(double x, double z) {
        // A fence or wall can reach half a block into the cell above its base.
        int low = floor(b.y - 0.500001), high = floor(b.y - 1e-6);
        int x0 = floor(x-HALF+1e-7), x1 = floor(x+HALF-1e-7);
        int z0 = floor(z-HALF+1e-7), z1 = floor(z+HALF-1e-7);
        double best = Double.POSITIVE_INFINITY;
        for (int y=low; y<=high; y++) {
            double dy = y+0.5-b.y;
            for (int iz=z0; iz<=z1; iz++) {
                for (int ix=x0; ix<=x1; ix++) {
                    double u = ix+0.5-b.x, v = iz+0.5-b.z;
                    double distance = u*u + dy*dy + v*v;
                    if (distance <= best && supports(ix,y,iz,x,z)) {
                        best = distance;
                        supportX = ix;
                        supportY = y;
                        supportZ = iz;
                    }
                }
            }
        }
        return Double.isFinite(best);
    }

    private boolean supports(int ix, int y, int iz, double x, double z) {
        supportBoxes.clear();
        world.boxes(ix,y,iz,supportBoxes);
        for (int j=0; j<supportBoxes.size(); j++) {
            if (supportBoxes.get(j,4) > b.y - 1e-6 && supportBoxes.get(j,1) < b.y
                    && supportBoxes.get(j,0) < x + HALF - 1e-7 && supportBoxes.get(j,3) > x - HALF + 1e-7
                    && supportBoxes.get(j,2) < z + HALF - 1e-7 && supportBoxes.get(j,5) > z - HALF + 1e-7) return true;
        }
        return false;
    }

    private void insideBlocks(double fromX, double fromY, double fromZ) {
        // Block callbacks visit the swept body, including the cell just left. Y moves
        // first, then the longer horizontal axis. Avoid the untouched diagonal corner.
        double w = HALF - 1e-5f;
        boolean xFirst = Math.abs(b.x-fromX) >= Math.abs(b.z-fromZ);
        boolean up = b.y >= fromY;
        int lo = floor(Math.min(fromY,b.y)+1e-5f), hi = floor(Math.max(fromY,b.y)+b.height-1e-5f);
        for (int x=floor(Math.min(fromX,b.x)-w); x<=floor(Math.max(fromX,b.x)+w); x++) {
            // Column forces clamp at different velocities at the surface and below it.
            // Apply them in travel order, including when the player is sinking.
            for (int y=up ? lo : hi; up ? y<=hi : y>=lo; y+=up ? 1 : -1) {
                for (int z=floor(Math.min(fromZ,b.z)-w); z<=floor(Math.max(fromZ,b.z)+w); z++) {
                    Material m = world.at(x,y,z);
                    if (m == AIR) continue;
                    boolean initialX = x+1 > fromX-w && x < fromX+w;
                    boolean initialZ = z+1 > fromZ-w && z < fromZ+w;
                    boolean lastY = y+1 > b.y+1e-5f && y < b.y+b.height-1e-5f;
                    boolean horizontal = xFirst ? initialZ || x+1 > b.x-w && x < b.x+w
                            : initialX || z+1 > b.z-w && z < b.z+w;
                    if (!(initialX && initialZ || lastY && horizontal)) continue;
                    if (m==WATER && world.liquidState(x,y,z)<0) {
                        // A short movement only triggers a column at the end of its
                        // axis step. Leaving a cell does not add a second impulse.
                        if (!columnContact(x,z,w,fromX,fromY,fromZ,initialX,initialZ,lastY,xFirst)) continue;
                        boolean top=world.at(x,y+1,z)==AIR;
                        b.vy=world.liquidState(x,y,z)==MotionWorld.BUBBLE_DOWN
                                ? Math.max(top ? -0.9 : -0.3,b.vy-0.03)
                                : Math.min(top ? 1.8 : 0.7,b.vy+(top ? 0.1 : 0.06));
                    }
                    if (m == COBWEB || m == BERRY || m == POWDER_SNOW && feet() == POWDER_SNOW) stuck = m;
                    if (m != HONEY || b.ground || b.y > y+0.9375-1e-7) continue;
                    double preDrag = b.vy / 0.98f + 0.08;
                    if (preDrag < -0.08 && Math.max(Math.abs(x+0.5-b.x),Math.abs(z+0.5-b.z)) + 1e-7 > 0.4375+HALF) {
                        if (preDrag < -0.13) {
                            b.vx *= -0.05/preDrag;
                            b.vz *= -0.05/preDrag;
                        }
                        b.vy = (-0.05-0.08) * 0.98f;
                        b.fallDistance = 0;
                    }
                }
            }
        }
    }

    private boolean columnContact(int x, int z, double w, double fromX, double fromY, double fromZ,
                                  boolean initialX, boolean initialZ, boolean lastY, boolean xFirst) {
        if (initialX && initialZ && b.y!=fromY) return lastY || Math.abs(b.y-fromY)>1-1e-5f;
        boolean finalX = x+1 > b.x-w && x < b.x+w;
        boolean finalZ = z+1 > b.z-w && z < b.z+w;
        if (xFirst && initialZ && b.x!=fromX) return finalX || Math.abs(b.x-fromX)>1-1e-5f;
        if (!xFirst && initialX && b.z!=fromZ) return finalZ || Math.abs(b.z-fromZ)>1-1e-5f;
        return finalX && finalZ || (xFirst ? Math.abs(b.z-fromZ) : Math.abs(b.x-fromX))>1-1e-5f;
    }
}
