package baritone.pathing.neural;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Built tracks on a sky platform and unedited caves in the fixed 26.4 lab seed. */
enum Course {
    FLAT(0, 0, 32), SPRINT(0, 0, 32), BEND(9, 0, 20), CAVE(0, 0, 26), STEPS(0, 0, 22),
    STAIRS(0, 4, 20), ICE(0, 0, 24), BOOTS(0, 0, 25), SLAB(0, 0, 16),
    EDGE(0, 0, 18), LAVA(0, 0, 20), GAP(0, 0, 21), ICESTOP(0, 0, 19),
    LONGGAP(0, 0, 23), TUNNEL(0, 0, 30), CHAIN(0, 0, 58), HANDOFF(0, 0, 25),
    GROTTO(272,9,314,278,8,338,8), RAVINE(278,8,338,316,19,344,8),
    KARST(261,10,292,279,-2,273,-4), VEIN(279,-2,273,309,14,288,-3),
    DEEPSLATE(334,-46,322,329,-49,296,-50), BASIN(329,-49,296,344,-48,266,-52),
    CRAWL(344,-48,266,326,-45,279,-49), GALLERY(290,-38,309,275,-40,337,-44),
    SWITCHBACK(275,-40,337,270,-33,358,-41), SHAFT(340,-8,292,361,-21,313,-22);

    static final BlockPos START = origin(0, 0, 0);
    final BlockPos start, goal;
    final int bottom;
    final boolean natural;
    final String id;

    Course(int x, int y, int z) {
        natural = false;
        start = origin(0, 0, 0);
        goal = origin(x, y, z);
        bottom = start.getY();
        id = name().toLowerCase(Locale.ROOT);
    }

    Course(int x, int y, int z, int gx, int gy, int gz, int low) {
        natural = true;
        start = new BlockPos(x,y,z);
        goal = new BlockPos(gx,gy,gz);
        bottom = low;
        id = name().toLowerCase(Locale.ROOT);
    }

    private static BlockPos origin(int x, int y, int z) {
        return new BlockPos(312 + x, 280 + y, 306 + z);
    }

    double standingY() {
        return goal.getY() - (this == SLAB ? 0.5 : 0);
    }

    Layout prepare(Path console, boolean enabled) throws IOException {
        Layout l = new Layout();
        if (natural) {
            // The only acknowledgment block is high in the sky, well outside the cave.
            int yaw = (int)Math.round(Math.toDegrees(Math.atan2(start.getX()-goal.getX(), goal.getZ()-start.getZ())));
            l.commands.append("clear Dev\neffect give Dev minecraft:instant_health 1 5 true\n")
                    .append("effect give Dev minecraft:night_vision 120 0 true\n")
                    .append("tp Dev ").append(start.getX()+0.5).append(' ').append(start.getY()).append(' ')
                    .append(start.getZ()+0.5).append(' ').append(yaw).append(" 10\n");
            l.fill(-4, -1, -3, -4, -1, -3, enabled ? Blocks.EMERALD_BLOCK : Blocks.GOLD_BLOCK);
            Files.writeString(console, l.commands, StandardOpenOption.APPEND);
            return l;
        }
        // Clear the previous course. Catch a missed jump well below the walking surface.
        l.commands.append("fill 307 274 302 326 289 369 minecraft:air\n")
                .append("fill 307 274 302 326 274 369 minecraft:stone\n");
        if (this == BEND) {
            l.fill(-1, -1, -3, 1, -1, 10, Blocks.STONE);
            l.fill(0, -1, 8, 9, -1, 10, Blocks.STONE);
            l.fill(8, -1, 8, 10, -1, 23, Blocks.STONE);
        } else {
            l.fill(-3, -1, -3, 3, -1, this == EDGE ? 18 : this == CHAIN ? 62 : 35, Blocks.STONE);
        }
        l.commands.append("clear Dev\n").append("effect give Dev minecraft:instant_health 1 5 true\n")
                .append("effect give Dev minecraft:night_vision 120 0 true\n");
        switch (this) {
            case CAVE -> {
                l.fill(-3, 0, 1, -3, 3, 28, Blocks.STONE);
                l.fill(3, 0, 1, 3, 3, 28, Blocks.STONE);
                l.fill(-2, 3, 1, 2, 3, 28, Blocks.STONE);
                l.fill(-2, 2, 3, 2, 2, 7, Blocks.STONE);
                l.fill(-2, 0, 8, 0, 2, 9, Blocks.STONE);
                l.fill(0, 0, 15, 2, 2, 16, Blocks.STONE);
                l.fill(-2, 2, 18, 2, 2, 22, Blocks.STONE);
            }
            case STEPS -> l.fill(-3, 0, 6, 3, 0, 13, Blocks.STONE);
            case STAIRS -> {
                for (int i = 0; i < 4; i++) {
                    l.fill(-3, i, 6 + i, 3, i, 6 + i, Blocks.STONE_STAIRS);
                    l.fill(-3, i, 7 + i, 3, i, 24, Blocks.STONE);
                }
            }
            case ICE -> {
                l.fill(-3, -1, 5, 3, -1, 11, Blocks.PACKED_ICE);
                l.fill(-3, -1, 14, 3, -1, 20, Blocks.BLUE_ICE);
            }
            case BOOTS -> {
                l.fill(-3, -1, 4, 3, -1, 19, Blocks.SOUL_SOIL);
                l.commands.append("item replace entity Dev weapon.mainhand with minecraft:diamond_boots\n")
                        .append("enchant Dev minecraft:soul_speed 3\n")
                        .append("item replace entity Dev armor.feet from entity Dev weapon.mainhand\n")
                        .append("item replace entity Dev weapon.mainhand with minecraft:air\n");
            }
            case SLAB -> l.fill(-3, -1, 15, 3, -1, 19, Blocks.STONE_SLAB);
            case LAVA -> {
                // The ordinary executor must open the gate to enter the one-wide causeway.
                l.fill(-3, 0, 6, -1, 2, 6, Blocks.STONE);
                l.fill(1, 0, 6, 3, 2, 6, Blocks.STONE);
                l.fill(0, 2, 6, 0, 2, 6, Blocks.STONE);
                l.fill(0, 0, 6, 0, 0, 6, Blocks.WARPED_FENCE_GATE);
                l.fill(-3, -2, 6, 3, -2, 14, Blocks.STONE);
                l.fill(-2, -1, 7, -1, -1, 13, Blocks.LAVA);
                l.fill(1, -1, 7, 2, -1, 13, Blocks.LAVA);
                l.fill(-3, 0, 6, -3, 3, 14, Blocks.STONE);
                l.fill(3, 0, 6, 3, 3, 14, Blocks.STONE);
            }
            case GAP -> l.fill(-3, -1, 9, 3, -1, 10, Blocks.AIR);
            case LONGGAP -> l.fill(-3, -1, 10, 3, -1, 12, Blocks.AIR);
            case ICESTOP -> l.fill(-3, -1, 0, 3, -1, 26, Blocks.BLUE_ICE);
            case TUNNEL -> {
                l.fill(-1, 0, 1, -1, 2, 29, Blocks.STONE);
                l.fill(1, 0, 1, 1, 2, 29, Blocks.STONE);
                l.fill(0, 2, 1, 0, 2, 29, Blocks.STONE);
            }
            default -> {}
        }
        l.commands.append("tp Dev 312.5 280 306.5 0 10\n");
        // Alternating acknowledgments distinguish two otherwise identical setups.
        l.fill(-4, -1, -3, -4, -1, -3, enabled ? Blocks.EMERALD_BLOCK : Blocks.GOLD_BLOCK);
        Files.writeString(console, l.commands, StandardOpenOption.APPEND);
        return l;
    }

    final class Layout {
        private final StringBuilder commands = new StringBuilder();
        private final Map<BlockPos, Block> expected = new HashMap<>();

        private static String coords(int x, int y, int z) {
            return (START.getX() + x) + " " + (START.getY() + y) + " " + (START.getZ() + z);
        }

        private void fill(int x, int y, int z, int endX, int endY, int endZ, Block block) {
            commands.append("fill ").append(coords(x, y, z))
                    .append(' ').append(coords(endX, endY, endZ))
                    .append(' ').append(BuiltInRegistries.BLOCK.getKey(block));
            if (block == Blocks.STONE_STAIRS) commands.append("[facing=south]");
            if (block == Blocks.STONE_SLAB) commands.append("[type=bottom]");
            commands.append('\n');
            for (int i = x; i <= endX; i++) {
                for (int j = y; j <= endY; j++) {
                    for (int k = z; k <= endZ; k++) expected.put(START.offset(i, j, k), block);
                }
            }
        }

        boolean ready(ClientLevel level, LocalPlayer p) {
            if (!level.hasChunkAt(goal) || !level.hasChunkAt(start)) return false;
            ItemStack boots = p.getItemBySlot(EquipmentSlot.FEET);
            if (Course.this == BOOTS ? !boots.is(Items.DIAMOND_BOOTS) || !boots.isEnchanted() : !boots.isEmpty()) {
                return false;
            }
            for (var e : expected.entrySet()) {
                if (!level.hasChunkAt(e.getKey()) || !level.getBlockState(e.getKey()).is(e.getValue())) return false;
            }
            return true;
        }
    }
}
