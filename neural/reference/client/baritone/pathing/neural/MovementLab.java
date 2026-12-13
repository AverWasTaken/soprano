/*
 * Development-client oracle. Compiled only by neural/reference/init.gradle.
 * Uses an unregistered local player. The real client owns collision, key
 * sampling, poses, attribute math, block callbacks and the tick order.
 */
package baritone.pathing.neural;

import baritone.utils.accessor.ILivingEntity;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BubbleColumnBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

import java.io.BufferedWriter;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeSet;

public final class MovementLab {
    private static final String OUTPUT = System.getProperty("soprano.lab.reference");
    private static final BlockPos ORIGIN = new BlockPos(Trials.X, Trials.Y, Trials.Z);
    private static boolean done;
    private static int ready;

    public static void tick(Minecraft mc) {
        if (OUTPUT == null || done || mc.level == null || mc.player == null
                || !mc.player.connection.hasClientLoaded() || mc.player.getY() < 199
                || Math.abs(mc.player.getX() - 312.5) > 1 || Math.abs(mc.player.getZ() - 306.5) > 1
                || !(mc.player.connection.getConnection().getRemoteAddress() instanceof InetSocketAddress addr)
                || !addr.getAddress().isLoopbackAddress()) return;
        for (int x = -16; x <= 16; x += 8) {
            for (int z = -8; z <= 32; z += 8) {
                if (!mc.level.hasChunkAt(ORIGIN.offset(x, 0, z))) return;
            }
        }
        if (++ready < 10) return;
        done = true;
        try {
            String version = SharedConstants.getCurrentVersion().id();
            if (!version.equals("26.4")) throw new IllegalStateException("Expected 26.4, got " + version);
            Path out = Path.of(OUTPUT), tmp = out.resolveSibling(out.getFileName() + ".partial");
            Files.createDirectories(out.getParent());
            try (BufferedWriter writer = Files.newBufferedWriter(tmp)) {
                writer.write("# Minecraft " + version + " LocalPlayer.commonTick + tick, sprintWindow="
                        + mc.options.sprintWindow().get() + Trials.THIN_MARKER + Trials.GROUND_MARKER + Trials.TURN_MARKER + Trials.STRAFE_MARKER + "\n");
                writer.write("trial\ttick\tx\ty\tz\tvx\tvy\tvz\tground\thorizontal\tvertical\tminor\tsprint\tdelay\tcrouch\tswim\twater\tlava\tclimb\theight\tforward\tleft\tjump\tctrl\tshift\tyaw\tpitch\tspeed\tefficiency\tsneakSpeed\twaterEfficiency\tusing\n");
                for (Trials.Trial trial : Trials.all()) run(mc, trial, writer, null);
            }
            Files.move(tmp, out, StandardCopyOption.REPLACE_EXISTING);
            if (Boolean.getBoolean("soprano.lab.approaches")) {
                ApproachLab.check(mc, out.resolveSibling("approaches.tsv"));
            }
            System.out.println("SOPRANO_REFERENCE_DONE " + Trials.all().size() + " trials");
        } catch (Throwable failure) {
            failure.printStackTrace();
            System.err.println("SOPRANO_REFERENCE_ERROR " + failure);
        }
    }

    static void run(Minecraft mc, Trials.Trial trial, BufferedWriter writer, ApproachLab.Measurement audit) throws IOException {
        LocalPlayer primary = mc.player;
        ClientLevel level = mc.level;
        Map<BlockPos, BlockState> undo = new HashMap<>();
        TreeSet<BlockPos> thin = new TreeSet<>();
        try {
            trial.terrain().build((x,y,z,m,fluid) -> {
                BlockPos pos = ORIGIN.offset(x,y,z);
                undo.computeIfAbsent(pos, level::getBlockState);
                BlockState block=state(m);
                if (fluid<0) {
                    block=Blocks.BUBBLE_COLUMN.defaultBlockState().setValue(BubbleColumnBlock.DRAG_DOWN,
                            fluid==MotionWorld.BUBBLE_DOWN);
                } else if (fluid>0) block=block.setValue(LiquidBlock.LEVEL,fluid);
                level.getChunkAt(pos).setBlockState(pos,block,0);
                if (m.thin()) thin.add(pos);
                else if (!thin.isEmpty()) thin.remove(pos);
            });
            // Chunk writes skip neighbor updates. Let Minecraft resolve the final
            // layout, highest Y first so stacked walls see the post above.
            for (BlockPos pos : thin.descendingSet()) {
                BlockState joined = Block.updateFromNeighbourShapes(level.getBlockState(pos),level,pos);
                level.getChunkAt(pos).setBlockState(pos,joined,0);
            }
            LocalPlayer actor = new LocalPlayer(mc, level, primary.connection, primary.getStats(), primary.getRecipeBook(),
                    Input.EMPTY, false, primary.chatAbilities(), primary.itemActivation()) {
                @Override protected boolean isControlledCamera() { return true; }
                @Override public boolean isAutoJumpEnabled() { return false; }
            };
            // 26.4 requires an ID even for equality comparisons in the input mixins.
            actor.setId(2_000_000_000);
            Script keys = new Script();
            actor.input = keys;
            actor.setPos(ORIGIN.getX() + trial.x(), ORIGIN.getY() + trial.y(), ORIGIN.getZ() + trial.z());
            actor.setDeltaMovement(trial.initialVx(), trial.initialVy(), trial.initialVz());
            actor.setOnGround(trial.grounded());
            equip(actor, trial.kit());
            for (int t = 0; t < trial.ticks(); t++) {
                Keys k = trial.keys().apply(t);
                keys.sample = k;
                // CadenceDriver explicitly releases sprint before a non-sprint input.
                if (audit != null && !k.sprint()) actor.setSprinting(false);
                actor.setYRot(k.yaw());
                actor.setXRot(k.pitch());
                actor.commonTick();
                actor.tick();
                if (audit != null) {
                    audit.tick(actor, t, k);
                    continue;
                }
                Vec3 v = actor.getDeltaMovement();
                writer.write(trial.name() + "\t" + t + "\t" + (actor.getX() - ORIGIN.getX()) + "\t"
                        + (actor.getY() - ORIGIN.getY()) + "\t" + (actor.getZ() - ORIGIN.getZ()) + "\t"
                        + v.x + "\t" + v.y + "\t" + v.z + "\t" + actor.onGround() + "\t"
                        + actor.horizontalCollision + "\t" + actor.verticalCollision + "\t" + actor.minorHorizontalCollision
                        + "\t" + actor.isSprinting() + "\t" + ((ILivingEntity)actor).getNoJumpDelay() + "\t"
                        + actor.isCrouching() + "\t" + actor.isSwimming() + "\t" + actor.isInWater() + "\t"
                        + actor.isInLava() + "\t" + actor.onClimbable() + "\t" + actor.getBbHeight() + "\t"
                        + k.forward() + "\t" + k.left() + "\t" + k.jump() + "\t" + k.sprint() + "\t"
                        + k.sneak() + "\t" + k.yaw() + "\t" + k.pitch() + "\t"
                        + actor.getAttributeValue(Attributes.MOVEMENT_SPEED) + "\t"
                        + actor.getAttributeValue(Attributes.MOVEMENT_EFFICIENCY) + "\t"
                        + actor.getAttributeValue(Attributes.SNEAKING_SPEED) + "\t"
                        + actor.getAttributeValue(Attributes.WATER_MOVEMENT_EFFICIENCY) + "\t" + actor.isUsingItem() + "\n");
            }
        } catch (RuntimeException e) {
            throw new IllegalStateException("Trial " + trial.name(), e);
        } finally {
            undo.forEach((pos, block) -> level.getChunkAt(pos).setBlockState(pos, block, 0));
        }
    }

    // Equipment modifiers normally arrive in server attribute updates. Exercise
    // the resulting client attributes directly, keeping the server out of the hot loop.
    private static void equip(LocalPlayer p, Trials.Loadout kit) {
        switch (kit) {
            case NORMAL -> {}
            case HUNGRY -> p.getFoodData().setFoodLevel(6);
            case BLIND -> p.addEffect(new MobEffectInstance(MobEffects.BLINDNESS, 200));
            case SPEED_II -> p.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.1f * (1 + 2 * (double)0.2f));
            case SLOWNESS -> p.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.1f * (1 - (double)0.15f));
            case JUMP_I -> p.addEffect(new MobEffectInstance(MobEffects.JUMP_BOOST, 200, 0));
            case JUMP_II -> p.addEffect(new MobEffectInstance(MobEffects.JUMP_BOOST, 200, 1));
            case SLOW_FALL -> p.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, 200));
            case LEVITATE -> p.addEffect(new MobEffectInstance(MobEffects.LEVITATION, 200));
            case WEAVING -> p.addEffect(new MobEffectInstance(MobEffects.WEAVING, 200));
            case DOLPHIN -> p.addEffect(new MobEffectInstance(MobEffects.DOLPHINS_GRACE, 200));
            case LEATHER -> p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.LEATHER_BOOTS));
            case SWIFT_SNEAK_III -> p.getAttribute(Attributes.SNEAKING_SPEED).setBaseValue(0.75);
            case SOUL_SPEED_III -> {
                p.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.1f + 0.0615);
                p.getAttribute(Attributes.MOVEMENT_EFFICIENCY).setBaseValue(1);
            }
            case DEPTH_STRIDER_III -> p.getAttribute(Attributes.WATER_MOVEMENT_EFFICIENCY).setBaseValue(1);
            case USE_ITEM -> {
                p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.SHIELD));
                p.startUsingItem(InteractionHand.MAIN_HAND);
            }
            case HIGH_STEP -> p.getAttribute(Attributes.STEP_HEIGHT).setBaseValue(1.1);
            case LOW_GRAVITY -> p.getAttribute(Attributes.GRAVITY).setBaseValue(0.04);
            case LOW_DRAG -> {
                p.getAttribute(Attributes.FRICTION_MODIFIER).setBaseValue(0.75);
                p.getAttribute(Attributes.AIR_DRAG_MODIFIER).setBaseValue(0.5);
            }
            case HIGH_BOUNCE -> p.getAttribute(Attributes.BOUNCINESS).setBaseValue(0.6);
        }
    }

    private static BlockState state(Material m) {
        if (m == Material.STAIRS) return Blocks.STONE_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.SOUTH);
        int layers = m.snowLayers();
        if (layers > 0) return Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, layers);
        return (switch (m) {
            case AIR -> Blocks.AIR;
            case STONE -> Blocks.STONE;
            case FENCE -> Blocks.OAK_FENCE;
            case WALL -> Blocks.COBBLESTONE_WALL;
            case PANE -> Blocks.GLASS_PANE;
            case DIRT_PATH -> Blocks.DIRT_PATH;
            case FARMLAND -> Blocks.FARMLAND;
            case CARPET -> Blocks.CARPET.white();
            case SLAB -> Blocks.STONE_SLAB;
            case ICE -> Blocks.ICE;
            case PACKED_ICE -> Blocks.PACKED_ICE;
            case BLUE_ICE -> Blocks.BLUE_ICE;
            case SOUL_SAND -> Blocks.SOUL_SAND;
            case SOUL_SOIL -> Blocks.SOUL_SOIL;
            case SLIME -> Blocks.SLIME_BLOCK;
            case HONEY -> Blocks.HONEY_BLOCK;
            case LADDER -> Blocks.LADDER;
            case VINE -> Blocks.VINE;
            case WATER -> Blocks.WATER;
            case LAVA -> Blocks.LAVA;
            case COBWEB -> Blocks.COBWEB;
            case BERRY -> Blocks.SWEET_BERRY_BUSH;
            case POWDER_SNOW -> Blocks.POWDER_SNOW;
            default -> throw new IllegalArgumentException(m.name());
        }).defaultBlockState();
    }

    private static final class Script extends ClientInput {
        Keys sample;
        @Override public void tick() {
            Keys k = sample;
            keyPresses = new Input(k.forward() > 0, k.forward() < 0, k.left() > 0, k.left() < 0,
                    k.jump(), k.sneak(), k.sprint());
            moveVector = new Vec2(k.left(), k.forward()).normalized();
        }
    }
}
