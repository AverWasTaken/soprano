package baritone.pathing.neural;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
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
    }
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
    private final Path dir = Path.of(System.getProperty("soprano.lab.run"));
    private final Path log = dir.resolve("catches.tsv");
    private final CatchPolicy policy;
    private int trial, waiting, ready, tick, nextClick, landed, verify;

    CatchLab() throws IOException {
        policy = new CatchPolicy(dir.resolve("Catch.bin"));
        Files.writeString(log, "trial\ttick\tms\tx\ty\tvx\tvy\tground\thealth\tbuilt\tavailable\tcooldown\tray\taction\tclicked\taccepted\tserver\n");
        prepare();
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
        waiting = ready = nextClick = verify = 0;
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

    // Reject a hidden, out-of-reach or occupied target before asking the model to spend a block.
    private static BlockHitResult ray(Minecraft mc, Trial t, int n) {
        LocalPlayer p = mc.player;
        BlockPos base = t.block(n), target = t.block(n + 1);
        if (n == 2 || p.onGround() || !mc.level.isEmptyBlock(target)
                || p.getBoundingBox().intersects(new AABB(target))
                || !mc.level.getBlockState(base).is(n == 0 ? Blocks.STONE : Blocks.COBBLESTONE)) return null;
        Vec3 eye = p.getEyePosition();
        Vec3 aim = Vec3.atCenterOf(base).add(0, 0, t.sign * .5);
        Vec3 end = eye.add(aim.subtract(eye).normalize().scale(p.blockInteractionRange()));
        BlockHitResult hit = mc.level.clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
        return hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(base)
                && hit.getDirection() == (t.sign == 1 ? Direction.SOUTH : Direction.NORTH) ? hit : null;
    }

    private static boolean place(Minecraft mc, BlockHitResult hit) {
        LocalPlayer p = mc.player;
        Vec3 delta = hit.getLocation().subtract(p.getEyePosition());
        float oldYaw = p.getYRot(), oldPitch = p.getXRot();
        try {
            p.setYRot((float) Math.toDegrees(Math.atan2(-delta.x, delta.z)));
            p.setXRot((float) -Math.toDegrees(Math.atan2(delta.y, delta.horizontalDistance())));
            if (!mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, hit).consumesAction()) return false;
            p.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false);
            return true;
        } finally {
            p.setYRot(oldYaw);
            p.setXRot(oldPitch);
        }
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
        int n = built(mc, t), available = count(p), cooldown = Math.max(0, nextClick - tick);
        if (p.onGround() && landed < 0) landed = tick;
        BlockHitResult hit = ray(mc, t, n);
        int action = 0;
        boolean clicked = false, accepted = false;
        if (landed < 0) {
            action = t.learned ? policy.act(x, y, speed.z * t.sign, speed.y, n, available, cooldown, hit != null)
                    : (available > 0 && hit != null && cooldown == 0 ? 2 : 1);
            boolean brake = action == 1 || action == 2;
            mc.options.keyUp.setDown(brake);
            mc.options.keySprint.setDown(brake);
            if (brake) p.setSprinting(true);
            if (action == 2 && hit != null && cooldown == 0 && available > 0 && n < t.blocks) {
                clicked = true;
                nextClick = tick + 4;
                accepted = place(mc, hit);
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
                + "\t" + n + "\t" + available + "\t" + cooldown + "\t" + (hit != null) + "\t" + action
                + "\t" + clicked + "\t" + accepted + "\t" + server + "\n", StandardOpenOption.APPEND);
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
