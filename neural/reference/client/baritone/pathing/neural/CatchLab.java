package baritone.pathing.neural;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** Disposable server only. Compare repeatable impulses and ordinary Survival sprint jumps. */
final class CatchLab {
    private record Trial(String name, int sign, double velocity, int blocks, boolean learned) {
        boolean runup() {
            return velocity == 0;
        }

        double startZ() {
            return runup() ? 302.5 : 307 - sign * .5;
        }

        // z=307 is the edge in both directions. Index 0 is the original ledge.
        BlockPos block(int index) {
            return new BlockPos(312, 279, 307 + sign * index - (sign == 1 ? 1 : 0));
        }

        Direction face() {
            return sign == 1 ? Direction.SOUTH : Direction.NORTH;
        }
    }

    /** A look to hold for one movement tick, and the view to give back afterwards. */
    private record Aim(int block, float yaw, float pitch, float oldYaw, float oldPitch) {}
    private static final Trial[] TRIALS = {
            new Trial("brake", 1, .39, 0, false),
            new Trial("single", 1, .39, 1, false),
            new Trial("double", 1, .39, 2, true),
            new Trial("mirror", -1, .39, 2, true),
            new Trial("slower", 1, .37, 2, true),
            new Trial("faster", 1, .40, 2, true),
            new Trial("short", 1, .27, 2, true),
            new Trial("steer", 1, .11, 2, true),
            new Trial("safe", 1, .012, 2, true),
            new Trial("jumpbrake", 1, 0, 0, false),
            new Trial("jumpone", 1, 0, 1, false),
            new Trial("jumpcatch", 1, 0, 2, true)
    };
    private static final BlockPos MARKER = new BlockPos(318, 279, 299);
    private static final double BRAKE = .02548; // One air tick of sprinting back, before drag
    private static final int DELAY = 4;
    // What vanilla last put in a movement packet. The bot can swap angles in there,
    // so the player's own rotation doesn't prove the server heard about it.
    private static final Field SENT_YAW = sent("yRotLast"), SENT_PITCH = sent("xRotLast");
    private final Path dir = Path.of(System.getProperty("soprano.lab.run"));
    private final Path log = dir.resolve("catches.tsv");
    private final CatchPolicy policy;
    private int trial, waiting, ready, tick, lastClick, landed, verify;
    private Aim aim;

    CatchLab() throws IOException {
        policy = new CatchPolicy(dir.resolve("Catch.bin"));
        Files.writeString(log, "trial\ttick\tms\tx\ty\tvx\tvy\tground\thealth\tbuilt\tavailable\tcooldown\tray\taction"
                + "\taimed\taimyaw\taimpitch\tyaw\tpitch\tsentyaw\tsentpitch\teye\thit\treach\trefused\tclicked\taccepted\tserver\n");
        prepare();
    }

    private static Field sent(String name) {
        try {
            Field field = LocalPlayer.class.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (NoSuchFieldException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private static float sent(Field field, LocalPlayer p) {
        try {
            return field.getFloat(p);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    private void commands(String text) throws IOException {
        Files.writeString(dir.resolve("server/cmd.txt"), text + "\n", StandardOpenOption.APPEND);
    }

    private void prepare() throws IOException {
        Trial t = TRIALS[trial];
        int first = t.sign == 1 ? 302 : 307;
        commands("gamemode survival Dev\nclear Dev\neffect give Dev minecraft:instant_health 1 5 true\n"
                + "effect give Dev minecraft:saturation 1 5 true\n"
                + "fill 305 275 299 320 287 316 minecraft:air\n"
                + "fill 305 274 299 320 274 316 minecraft:stone\n"
                + "fill 310 279 " + first + " 314 279 " + (first + 4) + " minecraft:stone\n"
                + (t.blocks > 0 ? "item replace entity Dev hotbar.0 with minecraft:cobblestone " + t.blocks + "\n" : "")
                + "tp Dev 312.5 280 " + t.startZ() + " " + (t.sign == 1 && !t.runup() ? 180 : 0) + " 58\n"
                + "setblock 318 279 299 minecraft:gold_block");
        waiting = ready = verify = 0;
        lastClick = -DELAY;
        aim = null;
        landed = tick = -1;
    }

    private static int count(LocalPlayer p) {
        var stack = p.getMainHandItem();
        return stack.is(Items.COBBLESTONE) ? stack.getCount() : 0;
    }

    private static int built(Minecraft mc, Trial t) {
        int n = 0;
        while (n < 2 && mc.level.getBlockState(t.block(n + 1)).is(Blocks.COBBLESTONE)) n++;
        return n;
    }

    // Where to look so the face is centered after one more air tick of sprinting back.
    // This only picks an angle and tells the model a click could work. It never clicks.
    private static Aim project(Minecraft mc, Trial t, int n) {
        LocalPlayer p = mc.player;
        if (n == 2 || p.onGround()) return null;
        BlockPos base = t.block(n), target = t.block(n + 1);
        Vec3 move = p.getDeltaMovement().add(0, 0, -t.sign * BRAKE);
        if (p.getY() + move.y <= 280 || !mc.level.isEmptyBlock(target)
                || p.getBoundingBox().move(move).intersects(new AABB(target))
                || !mc.level.getBlockState(base).is(n == 0 ? Blocks.STONE : Blocks.COBBLESTONE)) return null;
        Vec3 eye = p.getEyePosition().add(move);
        Vec3 delta = Vec3.atCenterOf(base).add(0, 0, t.sign * .5).subtract(eye);
        Vec3 end = eye.add(delta.normalize().scale(p.blockInteractionRange()));
        BlockHitResult hit = mc.level.clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
        if (hit.getType() != HitResult.Type.BLOCK || !hit.getBlockPos().equals(base) || hit.getDirection() != t.face()) return null;
        // Turn the short way. 180 to -180 is the same view but a full spin on film.
        float yaw = p.getYRot() + Mth.wrapDegrees((float) Math.toDegrees(Math.atan2(-delta.x, delta.z)) - p.getYRot());
        float pitch = (float) -Math.toDegrees(Math.atan2(delta.y, delta.horizontalDistance()));
        return new Aim(n, yaw, pitch, p.getYRot(), p.getXRot());
    }

    // The aim already went out with vanilla's own movement. Check everything again from
    // where the player really ended up, since the guess above could have been wrong.
    private String refusal(Minecraft mc, Trial t, HitResult look) {
        LocalPlayer p = mc.player;
        BlockPos target = t.block(aim.block + 1);
        if (mc.gameMode.getPlayerMode() != GameType.SURVIVAL || p.hasInfiniteMaterials() || !p.isAlive()) return "survival";
        if (landed >= 0 || p.onGround()) return "ground";
        if (tick - lastClick < DELAY) return "cooldown";
        if (count(p) == 0) return "inventory";
        if (built(mc, t) != aim.block || !mc.level.isEmptyBlock(target)) return "support";
        if (p.getBoundingBox().intersects(new AABB(target))) return "body";
        if (p.getYRot() != aim.yaw || p.getXRot() != aim.pitch) return "view";
        if (sent(SENT_YAW, p) != aim.yaw || sent(SENT_PITCH, p) != aim.pitch) return "unsent";
        if (!(look instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK
                || !hit.getBlockPos().equals(t.block(aim.block)) || hit.getDirection() != t.face()) return "ray";
        if (hit.getLocation().distanceTo(p.getEyePosition()) > p.blockInteractionRange()) return "reach";
        return null;
    }

    private static boolean place(Minecraft mc, BlockHitResult hit) {
        if (!mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit).consumesAction()) return false;
        mc.player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false);
        return true;
    }

    void release(Minecraft mc) {
        mc.options.keyUp.setDown(false);
        mc.options.keySprint.setDown(false);
        mc.options.keyJump.setDown(false);
    }

    // An independent server-side check after the fall rules out ghost blocks and client-only landings.
    private void confirm(Trial t, int n, boolean above) throws IOException {
        StringBuilder cmd = new StringBuilder("execute");
        for (int i = 1; i <= 2; i++) {
            cmd.append(" if block 312 279 ").append(t.block(i).getZ()).append(i <= n ? " minecraft:cobblestone" : " minecraft:air");
        }
        commands(cmd + " if entity @a[name=Dev,x=311,y=" + (above ? 280 : 275)
                + ",z=299,dx=2,dy=0,dz=17] run setblock 318 279 299 minecraft:diamond_block");
    }

    boolean tick(Minecraft mc) throws IOException {
        Trial t = TRIALS[trial];
        LocalPlayer p = mc.player;
        if (tick == -1) {
            if (++waiting > 220) throw new IllegalStateException("Catch setup failed " + t.name + " " + p.position());
            p.getInventory().setSelectedSlot(0);
            if (mc.gameMode.getPlayerMode() != GameType.SURVIVAL || p.getHealth() < 20 || !p.onGround()
                    || Math.abs(p.getZ() - t.startZ()) > .01 || Math.abs(p.getY() - 280) > .01
                    || Math.abs(p.getX() - 312.5) > .01 || p.getDeltaMovement().horizontalDistance() > .001
                    || !mc.level.getBlockState(MARKER).is(Blocks.GOLD_BLOCK) || count(p) != t.blocks
                    || built(mc, t) != 0) {
                ready = 0;
                return false;
            }
            if (++ready < 15 || trial == 0 && waiting < 60) return false;
            if (t.runup()) {
                tick = -3;
                return false;
            }
            // Give vanilla one full air tick to send the departure position to the
            // server before testing the ray. No synthetic move or hit packets.
            double out = t.velocity / .91, up = .27 / .98 + .08;
            p.setPos(312.5, 280.50 - up, 307 + t.sign * (.08 - out));
            p.setOnGround(false);
            p.setDeltaMovement(0, up, out * t.sign);
            tick = -2;
            return false;
        }
        if (tick == -3) {
            // Only keyboard input on these launches. Let the player sprint out over
            // the void before turning back to attempt a catch, even in the controls.
            if (++waiting > 220) throw new IllegalStateException("No sprint takeoff " + p.position());
            if (p.getZ() < 307.55) {
                mc.options.keySprint.setDown(true);
                mc.options.keyUp.setDown(true);
                mc.options.keyJump.setDown(p.onGround() && p.getZ() >= 306.52);
                return false;
            }
            if (p.onGround() || !p.isSprinting() || p.getY() <= 280.4) throw new IllegalStateException("Missed jump");
            mc.options.keyJump.setDown(false);
            p.setYRot(180);
            tick = -2;
        }
        if (tick == -2) {
            tick = -1;
            System.out.println("SOPRANO_CATCH_BEGIN " + t.name);
        }
        if (++tick > 110 || mc.gameMode.getPlayerMode() != GameType.SURVIVAL || p.hasInfiniteMaterials()) {
            throw new IllegalStateException("Catch timeout or wrong game mode " + t.name);
        }
        double x = (p.getZ() - 307) * t.sign, y = p.getY() - 280;
        Vec3 speed = p.getDeltaMovement();
        if (p.onGround() && landed < 0) landed = tick;
        // Same ray as the crosshair, from the real eye along the real view
        HitResult look = p.raycastHitResult(1, p);
        String view = p.getYRot() + "\t" + p.getXRot() + "\t" + sent(SENT_YAW, p) + "\t" + sent(SENT_PITCH, p) + "\t" + p.getEyeHeight()
                + "\t" + (look instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK
                ? hit.getBlockPos().toShortString().replace(" ", "") + "," + hit.getDirection().getName() : "-")
                + "\t" + look.getLocation().distanceTo(p.getEyePosition());
        String refused = "-";
        boolean clicked = false, accepted = false;
        if (aim != null) {
            String reason = refusal(mc, t, look);
            if (reason == null) {
                clicked = true;
                lastClick = tick;
                accepted = place(mc, (BlockHitResult) look);
            } else {
                refused = reason;
            }
            p.setYRot(aim.oldYaw);
            p.setXRot(aim.oldPitch);
            aim = null;
        }
        // Read these after the click. An aim set now clicks next tick, so count from there.
        int n = built(mc, t), available = count(p), cooldown = Math.max(0, lastClick + DELAY - (tick + 1));
        Aim next = landed < 0 ? project(mc, t, n) : null;
        int action = 0;
        if (landed < 0) {
            action = t.learned ? policy.act(x, y, speed.z * t.sign, speed.y, n, available, cooldown, next != null)
                    : (available > 0 && next != null && cooldown == 0 ? 2 : 1);
            boolean brake = action == 1 || action == 2;
            mc.options.keyUp.setDown(brake);
            mc.options.keySprint.setDown(brake);
            if (brake) p.setSprinting(true);
            if (action == 2 && next != null && cooldown == 0 && available > 0 && n < t.blocks) {
                aim = next;
                p.setYRot(aim.yaw);
                p.setXRot(aim.pitch);
            }
        } else {
            release(mc);
            if (tick == landed + 14) {
                confirm(t, n, y > -1);
                verify = tick;
            }
        }
        boolean server = mc.level.getBlockState(MARKER).is(Blocks.DIAMOND_BLOCK);
        Files.writeString(log, t.name + "\t" + tick + "\t" + System.currentTimeMillis() + "\t" + x + "\t" + y
                + "\t" + speed.z * t.sign + "\t" + speed.y + "\t" + p.onGround() + "\t" + p.getHealth()
                + "\t" + n + "\t" + available + "\t" + cooldown + "\t" + (next != null) + "\t" + action
                + "\t" + (aim != null) + "\t" + (aim == null ? "-\t-" : aim.yaw + "\t" + aim.pitch) + "\t" + view
                + "\t" + refused + "\t" + clicked + "\t" + accepted + "\t" + server + "\n", StandardOpenOption.APPEND);
        if (verify > 0 && tick >= verify + 10 && server) {
            System.out.println("SOPRANO_CATCH_END " + t.name + " built=" + n + " ground=" + y + " hp=" + p.getHealth());
            if (++trial == TRIALS.length) {
                System.out.println("SOPRANO_COURSES_DONE trials=" + trial);
                return true;
            }
            prepare();
        }
        return false;
    }
}
