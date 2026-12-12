package baritone.pathing.path;

import baritone.api.utils.IPlayerContext;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;

// A successful boat click belongs to the player, not the path that happened to click. A task switch
// can replace even an unsafe executor between the inventory update and the boat's spawn packet.
public final class BoatLaunch {
    enum State { NONE, WAITING, OUT, PICKUP, REFUSED }

    private Object world, player;
    private State state = State.NONE;
    private int idle;
    private int held;
    private Vec3 at;
    private List<Integer> existing;
    private int id;

    void begin(Object world, Object player, Vec3 at, int held, List<Integer> existing) {
        this.world = world;
        this.player = player;
        this.at = at;
        this.held = held;
        this.existing = existing;
        state = State.WAITING;
        idle = 0;
    }

    // Observe only. No input or interaction after a stop. Expire an unanswered click, a lost drop,
    // or a crossing nobody has resumed, so none can satisfy the kit forever.
    public void tick(IPlayerContext ctx) {
        if (state == State.NONE) {
            return;
        }
        advance(ctx.world(), ctx.player());
        if (state == State.WAITING) {
            for (AbstractBoat candidate : nearby(ctx, at)) {
                if (claim(candidate.getId(), candidate.position())) {
                    break;
                }
            }
        } else if (state == State.OUT && ctx.player().getVehicle() instanceof AbstractBoat b && owns(b.getId())) {
            at = b.position();
            idle = 0;
        }
    }

    // Use the surface the boat item actually hits. While swimming this can be several blocks
    // short of the planned aim. Never claim a boat that was there before the click.
    static Vec3 clickAt(IPlayerContext ctx, Vec3 aim) {
        Vec3 eye = ctx.player().getEyePosition();
        Vec3 end = eye.add(ctx.player().getViewVector(1.0F).scale(ctx.player().blockInteractionRange()));
        HitResult hit = ctx.world().clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.ANY, ctx.player()));
        return hit.getType() == HitResult.Type.MISS ? aim : hit.getLocation();
    }

    static List<AbstractBoat> nearby(IPlayerContext ctx, Vec3 origin) {
        return ctx.world().getEntitiesOfClass(AbstractBoat.class, new AABB(origin, origin).inflate(2.5));
    }

    void advance(Object world, Object player) {
        int timeout = state == State.WAITING || state == State.PICKUP ? 60 : 200;
        if (this.world != world || this.player != player || ++idle > timeout) {
            clear();
        }
    }

    boolean claim(int candidate, Vec3 position) {
        if (state != State.WAITING || existing.contains(candidate) || position.distanceToSqr(at) > 2.5 * 2.5) {
            return false;
        }
        id = candidate;
        at = position;
        existing = null;
        state = State.OUT;
        idle = 0;
        return true;
    }

    State state() {
        return state;
    }

    AbstractBoat boat(IPlayerContext ctx) {
        return state == State.OUT && ctx.world().getEntity(id) instanceof AbstractBoat b ? b : null;
    }

    boolean owns(int candidate) {
        return state == State.OUT && candidate == id;
    }

    boolean canRecover(int candidate, boolean pickup, boolean occupied, double distance) {
        return owns(candidate) && pickup && !occupied && distance <= 6;
    }

    void pickup() {
        state = State.PICKUP;
        idle = 0;
    }

    void refuse() {
        if (state != State.NONE) {
            state = State.REFUSED;
            idle = 0;
        }
    }

    boolean near(Vec3 position) {
        return state != State.NONE && at.distanceToSqr(position) <= 8 * 8;
    }

    int held() {
        return held;
    }

    public boolean inUse(IPlayerContext ctx) {
        return state != State.NONE && inUse(ctx.world(), ctx.player(), ctx.player().position(),
                BoatTrip.countBoats(ctx.player().getInventory()));
    }

    boolean inUse(Object world, Object player, Vec3 position, int inBag) {
        return this.world == world && this.player == player && state != State.REFUSED && near(position) && inBag < held;
    }

    public void clear() {
        world = player = null;
        existing = null;
        state = State.NONE;
    }
}
