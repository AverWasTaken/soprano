package baritone.pathing.neural;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.Settings;
import baritone.api.event.events.ChatEvent;
import baritone.api.utils.input.Input;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.StringJoiner;

/** Disposable server only. Launch the player, then watch what the production #autoClutch does about it. */
public final class AutoClutchLab {
    private enum Launch { IMPULSE, RUNUP, HOP, GAP, STEP, DROP, WALKOFF, TURN }
    private enum Group { CORE, ADVANCED, NAMED } // NAMED only runs when somebody asks for it by name
    private enum Phase { SETUP, STAND, LAUNCH, AIR, REST, PROBE, PROOF, DEAD }

    // The names are what goes after "autoclutch," in SOPRANO_COURSES. check_auto.py has the expectations.
    private enum Trial {
        IMPULSEOFF(Group.CORE, Launch.IMPULSE, false, "cobblestone", 8),
        IMPULSE(Group.CORE, Launch.IMPULSE, true, "cobblestone", 8),
        JUMPOFF(Group.CORE, Launch.RUNUP, false, "cobblestone", 8),
        JUMP(Group.CORE, Launch.RUNUP, true, "cobblestone", 8),
        FIGHT(Group.CORE, Launch.RUNUP, true, "cobblestone", 8),
        FORCE(Group.CORE, Launch.RUNUP, true, "cobblestone", 8),
        TOGGLE(Group.CORE, Launch.IMPULSE, true, "cobblestone", 8),
        MENU(Group.CORE, Launch.IMPULSE, true, "cobblestone", 8),
        BRAKE(Group.CORE, Launch.IMPULSE, true, "cobblestone", 8),
        OFFSET(Group.CORE, Launch.IMPULSE, true, "cobblestone", 8),
        ANGLE15(Group.CORE, Launch.IMPULSE, true, "cobblestone", 8),
        ANGLE30(Group.CORE, Launch.IMPULSE, true, "cobblestone", 8),
        ANGLE45(Group.CORE, Launch.IMPULSE, true, "cobblestone", 8),
        FALLBACK(Group.CORE, Launch.IMPULSE, true, "cobblestone", 8),
        HOP(Group.CORE, Launch.HOP, true, "cobblestone", 8),
        STEP(Group.CORE, Launch.STEP, true, "cobblestone", 8),
        GAP(Group.CORE, Launch.GAP, true, "cobblestone", 8),
        LOW(Group.CORE, Launch.DROP, true, "cobblestone", 8),
        NOITEM(Group.CORE, Launch.DROP, true, null, 0),
        POOL(Group.CORE, Launch.DROP, true, "water_bucket", 1),
        WATEROFF(Group.CORE, Launch.DROP, false, "water_bucket", 1),
        WATER(Group.CORE, Launch.DROP, true, "water_bucket", 1),
        GRASS(Group.CORE, Launch.DROP, true, "water_bucket", 1),
        PATH(Group.CORE, Launch.DROP, true, "water_bucket", 1),
        KNOCKBACK(Group.ADVANCED, Launch.DROP, true, "cobblestone", 8),
        SNOW(Group.ADVANCED, Launch.DROP, true, "water_bucket", 1),
        SLAB(Group.ADVANCED, Launch.DROP, true, "water_bucket", 1),
        FENCE(Group.ADVANCED, Launch.DROP, true, "water_bucket", 1),
        GRASSLADDER(Group.ADVANCED, Launch.DROP, true, "ladder", 3),
        GRASSVINE(Group.ADVANCED, Launch.DROP, true, "vine", 3),
        TABLE(Group.ADVANCED, Launch.DROP, true, "water_bucket", 1),
        TOPSTAIR(Group.ADVANCED, Launch.DROP, true, "water_bucket", 1),
        RESUME(Group.ADVANCED, Launch.DROP, true, "water_bucket", 1),
        LADDER(Group.CORE, Launch.DROP, true, "ladder", 3),
        PLAINLADDER(Group.CORE, Launch.DROP, true, "ladder", 3),
        VINE(Group.CORE, Launch.DROP, true, "vine", 3),
        BOAT(Group.ADVANCED, Launch.DROP, true, "oak_boat", 1),
        PEARL(Group.ADVANCED, Launch.DROP, true, "ender_pearl", 1),
        HIGHWATER(Group.ADVANCED, Launch.DROP, true, "water_bucket", 1),
        HIGHLADDER(Group.ADVANCED, Launch.DROP, true, "ladder", 3),
        HIGHVINE(Group.ADVANCED, Launch.DROP, true, "vine", 3),
        SLABJUMP(Group.NAMED, Launch.RUNUP, true, "cobblestone", 8),
        SLABWALK(Group.NAMED, Launch.RUNUP, true, "cobblestone", 8),
        PATHJUMP(Group.NAMED, Launch.RUNUP, true, "cobblestone", 8),
        PATHWALK(Group.NAMED, Launch.RUNUP, true, "cobblestone", 8),
        GLIDE(Group.NAMED, Launch.DROP, true, "ender_pearl", 1),
        WINGS(Group.NAMED, Launch.DROP, true, "cobblestone", 8),
        STRAIGHT(Group.NAMED, Launch.TURN, true, "cobblestone", 8),
        LASTBLOCK(Group.NAMED, Launch.TURN, true, "cobblestone", 1),
        WALLBLOCK(Group.NAMED, Launch.DROP, true, "cobblestone", 8),
        RAVINE(Group.NAMED, Launch.WALKOFF, true, "cobblestone", 8),
        TURNOFF(Group.NAMED, Launch.TURN, false, "cobblestone", 8),
        TURNLAST(Group.NAMED, Launch.TURN, true, "cobblestone", 1),
        TURNJUMP(Group.NAMED, Launch.TURN, true, "cobblestone", 8);

        private final Group group;
        private final Launch launch;
        private final boolean on;
        private final String item;
        private final int count;

        Trial(Group group, Launch launch, boolean on, String item, int count) {
            this.group = group;
            this.launch = launch;
            this.on = on;
            this.item = item;
            this.count = count;
        }

        String id() {
            return name().toLowerCase(Locale.ROOT);
        }

        boolean high() {
            return this == HIGHWATER || this == HIGHLADDER || this == HIGHVINE;
        }

        boolean hasWings() {
            return this == WINGS || this == GLIDE;
        }

        boolean wall() {
            return this == WALLBLOCK || this == WINGS || launch == Launch.DROP && ("ladder".equals(item) || "vine".equals(item));
        }

        // Where the feet start. 22 blocks up costs 19 of 20 health, 40 would kill.
        int top() {
            if (this == FALLBACK || this == RAVINE) return 297;
            return launch != Launch.DROP || this == LOW || this == KNOCKBACK ? 280 : high() ? 315 : this == PEARL || this == GLIDE ? 310 : 297;
        }

        double startY() {
            return switch (this) {
                case SLABJUMP, SLABWALK -> 280.5;
                case PATHJUMP, PATHWALK -> 280.9375;
                default -> top();
            };
        }

        boolean walkingJump() {
            return this == SLABWALK || this == PATHWALK;
        }

        double startZ() {
            return launch == Launch.IMPULSE || launch == Launch.DROP ? 306.5 : 302.5;
        }
    }

    /** Tells the side camera to follow a long drop. */
    public static volatile boolean tall;

    private static final BlockPos MARKER = new BlockPos(318, 279, 299);
    // The part of the arena a rescue can touch
    private static final int X0 = 309, X1 = 315, Y0 = 275, Y1 = 318, Z0 = 300, Z1 = 322;
    private static final int SLOT = 4; // Empty on purpose, the item is in slot 0
    // Degrees. Nobody's wrist does this in one tick, and going straight misses the landing completely
    private static final float TURN = 12, HEADING = -60;
    private static final Field SENT_YAW = sent("yRotLast"), SENT_PITCH = sent("xRotLast");

    private final IBaritone bot = BaritoneAPI.getProvider().getPrimaryBaritone();
    private final Path dir = Path.of(System.getProperty("soprano.lab.run"));
    private final Path log = dir.resolve("autoclutch.tsv"), timing = dir.resolve("autoclutch-timing.tsv");
    private final Settings.Setting<Boolean> toggle;
    private final Method active, technique;
    private final List<Trial> trials;
    private final BlockState[] before = new BlockState[(X1 - X0 + 1) * (Y1 - Y0 + 1) * (Z1 - Z0 + 1)];

    private Phase phase;
    private int index, waiting, ready, tick, since, absent;
    private int launched, first, changed, contact, released, toggled, calm;
    private float lowest;
    private String used, result, blocks;
    private int water, sources;
    private boolean fighting;

    @SuppressWarnings("unchecked")
    AutoClutchLab(String selection) throws IOException {
        var setting = BaritoneAPI.getSettings().byLowerName.get("autoclutch");
        if (setting == null) throw new IllegalStateException("This jar has no autoClutch setting");
        if (!Boolean.FALSE.equals(setting.defaultValue)) throw new IllegalStateException("autoClutch must default to false");
        toggle = (Settings.Setting<Boolean>) setting;
        try {
            Class<?> owner = Class.forName("baritone.pathing.movement.movements.AutoClutch");
            active = owner.getMethod("active");
            technique = owner.getMethod("technique");
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Use the unoptimized jar with AutoClutch.active() and technique()", e);
        }
        trials = select(selection);
        // The checker reads this, so a trial that never ran can't pass quietly
        Files.writeString(dir.resolve("autoclutch-trials.txt"), String.join("\n",
                java.util.stream.IntStream.range(0, trials.size()).mapToObj(this::trialId).toList()) + "\n");
        Files.writeString(log, "trial\ttick\tms\tns\tphase\tx\ty\tz\tvx\tvy\tvz\tyaw\tpitch\tsentyaw\tsentpitch\tground\thealth\tfall"
                + "\tslot\titems\tactive\ttechnique\tenabled\tkeys\tinput\tconflict\tinwater\tclimbing\triding\tboats"
                + "\tblocks\twater\tsources\tidle\tladderclutch\tserver\tgliding\n");
        Files.writeString(timing, "trial\tresult\tlaunched\tfirst_active\tfirst_change\tcontact\treleased\ttoggled\tmin_health\ttechniques\tserver\n");
        prepare();
    }

    private String trialId(int at) {
        var trial = trials.get(at);
        int n = java.util.Collections.frequency(trials.subList(0, at + 1), trial);
        return trial.id() + (n > 1 ? "-" + n : "");
    }

    private static List<Trial> select(String selection) {
        List<String> names = Arrays.asList(selection.split(",")).subList(1, selection.split(",").length);
        if (names.isEmpty()) return Arrays.stream(Trial.values()).filter(t -> t.group == Group.CORE).toList();
        List<Trial> usual = Arrays.stream(Trial.values()).filter(t -> t.group != Group.NAMED).toList();
        if (names.equals(List.of("all"))) return usual;
        if (names.equals(List.of("stress"))) {
            var many = new ArrayList<>(usual);
            many.addAll(java.util.Collections.nCopies(9, Trial.BOAT));
            return many;
        }
        if (names.equals(List.of("advanced"))) return Arrays.stream(Trial.values()).filter(t -> t.group == Group.ADVANCED).toList();
        // Not getting rescued only means something if the same jump lands by itself, so its control always comes along
        return names.stream().map(n -> Trial.valueOf(n.toUpperCase(Locale.ROOT)))
                .flatMap(t -> t == Trial.TURNJUMP || t == Trial.TURNLAST
                        ? java.util.stream.Stream.of(Trial.TURNOFF, t) : java.util.stream.Stream.of(t))
                .distinct().toList();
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

    private boolean active() {
        try {
            return (boolean) active.invoke(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private String technique() {
        try {
            return (String) technique.invoke(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private void commands(String text) throws IOException {
        Files.writeString(dir.resolve("server/cmd.txt"), text + "\n", StandardOpenOption.APPEND);
    }

    // The same event a player's chat line fires. Nothing is sent to the server.
    private void enable(boolean on) {
        ChatEvent event = new ChatEvent("#autoClutch " + on);
        bot.getGameEventHandler().onSendChatMessage(event);
        if (!event.isCancelled() || toggle.value != on) throw new IllegalStateException("#autoClutch " + on + " did not work");
    }

    private void prepare() throws IOException {
        Trial t = trials.get(index);
        enable(false); // The staging teleport isn't a fall to rescue
        Settings s = BaritoneAPI.getSettings();
        s.allowPlace.value = s.allowWaterBucketFall.value = true;
        // That option is about planned falls. A rescue may use a ladder either way.
        s.allowLadderClutch.value = t != Trial.PLAINLADDER;
        s.cadenceMovement.value = s.cadenceInteractions.value = s.fastMode.value = s.altoRunsWhenIdle.value = false;
        String build = switch (t.launch) {
            case IMPULSE, RUNUP -> "fill 310 " + (t.top()-1) + " 302 314 " + (t.top()-1) + " 306 minecraft:stone\n";
            case HOP -> "fill 310 279 302 314 279 316 minecraft:stone\n";
            case GAP -> "fill 310 279 302 314 279 306 minecraft:stone\nfill 310 279 309 314 279 316 minecraft:stone\n";
            case STEP -> "fill 310 279 302 314 279 306 minecraft:stone\nfill 310 276 307 314 276 313 minecraft:stone\n";
            // One thick, so there is no face under the lip to extend. The only thing in reach is the far wall
            case WALKOFF -> "fill 310 296 302 314 296 306 minecraft:stone\nfill 309 275 309 315 296 312 minecraft:stone\n";
            case TURN -> "fill 310 279 302 314 279 306 minecraft:stone\nfill 313 279 309 314 279 310 minecraft:stone\n";
            case DROP -> (t.wall() ? "fill 309 275 307 315 " + (t.top() - 1) + " 307 minecraft:stone\n" : "")
                    + (t == Trial.PEARL || t == Trial.GLIDE ? "fill 307 302 312 317 302 322 minecraft:stone\n" : "")
                    + "fill 311 " + (t.top() - 1) + " 304 313 " + (t.top() - 1) + " 306 minecraft:stone\n";
        };
        commands("gamemode survival Dev\nride Dev dismount\nkill @e[type=!minecraft:player]\nclear Dev\n"
                + "effect give Dev minecraft:instant_health 1 5 true\neffect give Dev minecraft:saturation 1 5 true\n"
                + "fill 305 275 296 320 319 326 minecraft:air\nfill 305 274 296 320 274 326 minecraft:stone\n" + build
                + (t == Trial.SLABJUMP || t == Trial.SLABWALK ? "fill 310 280 302 314 280 306 minecraft:stone_slab[type=bottom]\n" : "")
                + (t == Trial.PATHJUMP || t == Trial.PATHWALK ? "fill 310 280 302 314 280 306 minecraft:dirt_path\n" : "")
                + (t == Trial.POOL ? "fill 305 275 296 320 275 326 minecraft:water\n" : "")
                + (t == Trial.GRASS || t == Trial.GRASSLADDER || t == Trial.GRASSVINE
                    ? "setblock 312 274 306 minecraft:grass_block\nsetblock 312 275 306 minecraft:short_grass\n" : "")
                + (t == Trial.SNOW ? "setblock 312 275 306 minecraft:snow[layers=1]\n" : "")
                + (t == Trial.SLAB ? "setblock 312 275 306 minecraft:stone_slab[type=bottom]\n" : "")
                + (t == Trial.FENCE ? "setblock 312 275 306 minecraft:oak_fence\n" : "")
                + (t == Trial.TABLE ? "setblock 312 274 306 minecraft:crafting_table\n" : "")
                + (t == Trial.TOPSTAIR ? "setblock 312 275 306 minecraft:stone_stairs[half=top]\n" : "")
                + (t == Trial.KNOCKBACK ? "summon minecraft:cow 312.5 280 304.5 {NoAI:1b,Silent:1b}\n" : "")
                + (t == Trial.PATH ? "setblock 312 274 306 minecraft:dirt_path\n" : "")
                + (t == Trial.RESUME ? "fill 311 296 304 313 296 322 minecraft:stone\n" : "")
                + (t == Trial.FALLBACK ? "item replace entity Dev hotbar.1 with minecraft:water_bucket\n" : "")
                + (t.hasWings() ? "item replace entity Dev armor.chest with minecraft:elytra\n" : "")
                + (t.item == null ? "" : "item replace entity Dev hotbar.0 with minecraft:" + t.item + " " + t.count + "\n")
                + "tp Dev 312.5 " + t.startY() + " " + t.startZ() + " 0 10\n"
                + "setblock 318 279 299 minecraft:gold_block");
        tall = t.top() > 280;
        phase = Phase.SETUP;
        waiting = ready = since = calm = 0;
        tick = launched = first = changed = contact = released = toggled = -1;
        lowest = 20;
        used = "";
        result = "";
        blocks = "-";
        water = sources = 0;
        fighting = false;
    }

    void release(Minecraft mc) {
        for (var key : List.of(mc.options.keyUp, mc.options.keySprint, mc.options.keyJump, mc.options.keyRight, mc.options.keyShift)) {
            key.setDown(false);
        }
    }

    private void force(boolean on) {
        bot.getInputOverrideHandler().setInputForceState(Input.MOVE_FORWARD, on);
        bot.getInputOverrideHandler().setInputForceState(Input.CLICK_LEFT, on);
    }

    // Starts with the rescue, or the push would just make it a different jump. Asked again every
    // tick, since the rescue is allowed to let go of these.
    private void fight(Minecraft mc, Trial t) {
        fighting = (t == Trial.FORCE || t == Trial.FIGHT) && active();
        if (!fighting) return;
        if (t == Trial.FORCE) force(true);
        if (t != Trial.FIGHT) return;
        mc.options.keyUp.setDown(true);
        mc.options.keySprint.setDown(true);
        mc.options.keyRight.setDown(true);
        // Queue immediate actions too. A missed or delayed delivery changes either the blocks or hotbar.
        net.minecraft.client.KeyMapping.click(mc.options.keyDrop.getDefaultKey());
        net.minecraft.client.KeyMapping.click(mc.options.keySwapOffhand.getDefaultKey());
        net.minecraft.client.KeyMapping.click(mc.options.keyHotbarSlots[2].getDefaultKey());
        mc.options.keyUse.setDown(true);
        mc.options.keyAttack.setDown(true);
    }

    private static String name(BlockState state) {
        return BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
    }

    private static String items(LocalPlayer p) {
        StringJoiner all = new StringJoiner(";");
        for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
            ItemStack stack = p.getInventory().getItem(i);
            if (!stack.isEmpty()) all.add(i + ":" + BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath() + "*" + stack.getCount());
        }
        return all.length() == 0 ? "-" : all.toString();
    }

    // Everything that differs from the staged arena. A flowing puddle is dozens of cells, so only count those.
    private void scan(Minecraft mc, Trial t, boolean save) {
        StringJoiner found = new StringJoiner(";");
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int i = 0;
        water = sources = 0;
        for (int y = Y0; y <= Y1; y++) {
            // the trapdoor layer is supposed to go missing
            boolean trap = t.launch == Launch.DROP && y == t.top() - 1;
            for (int z = Z0; z <= Z1; z++) {
                for (int x = X0; x <= X1; x++, i++) {
                    BlockState state = mc.level.getBlockState(pos.set(x, y, z));
                    if (save) before[i] = state;
                    if (state == before[i] || trap && state.isAir()) continue;
                    if (state.getFluidState().is(net.minecraft.tags.FluidTags.WATER)) {
                        water++;
                        if (state.getFluidState().isSource()) sources++;
                    } else {
                        found.add(x + "," + y + "," + z + "=" + name(state));
                    }
                }
            }
        }
        blocks = found.length() == 0 ? "-" : found.toString();
    }

    private String proof(Minecraft mc, LocalPlayer p) {
        StringBuilder cmd = new StringBuilder("execute");
        if (!blocks.equals("-")) {
            for (String cell : blocks.split(";")) {
                String[] at = cell.split("=");
                cmd.append(" if block ").append(at[0].replace(',', ' ')).append(" minecraft:").append(at[1]);
            }
        }
        BlockPos feet = p.blockPosition();
        cmd.append(" if block ").append(feet.getX()).append(' ').append(feet.getY()).append(' ').append(feet.getZ())
                .append(" minecraft:").append(name(mc.level.getBlockState(feet)));
        ItemStack stack = p.getInventory().getItem(0);
        cmd.append(stack.isEmpty() ? " unless items entity Dev hotbar.0 *" : " if items entity Dev hotbar.0 "
                + BuiltInRegistries.ITEM.getKey(stack.getItem()) + "[count=" + stack.getCount() + "]");
        cmd.append(" if data entity Dev {SelectedItemSlot:").append(p.getInventory().getSelectedSlot()).append('}');
        if (trials.get(index).hasWings()) cmd.append(" if items entity Dev armor.chest minecraft:elytra");
        cmd.append(String.format(Locale.ROOT, " if entity @a[name=Dev,x=%.3f,y=%.3f,z=%.3f,distance=..0.3]", p.getX(), p.getY(), p.getZ()));
        return cmd + " run setblock 318 279 299 minecraft:diamond_block";
    }

    /** The client drops its player for a moment while it respawns. */
    void absent() {
        if (++absent > 400) throw new IllegalStateException("Dev never came back");
    }

    private void enter(Phase next) {
        phase = next;
        since = 0;
    }

    private static boolean caught(LocalPlayer p) {
        return p.onGround() || p.isPassenger() || p.isInWater() || p.onClimbable();
    }

    private static String keys(boolean w, boolean a, boolean s, boolean d, boolean sprint, boolean jump, boolean shift) {
        String all = (w ? "W" : "") + (a ? "A" : "") + (s ? "S" : "") + (d ? "D" : "")
                + (sprint ? "+Sprint" : "") + (jump ? "+Jump" : "") + (shift ? "+Sneak" : "");
        return all.isEmpty() ? "-" : all;
    }

    private void sample(Minecraft mc, LocalPlayer p, Trial t) throws IOException {
        boolean owner = active();
        String how = technique();
        if (launched >= 0 && first < 0 && owner) first = tick;
        if (first >= 0 && changed < 0 && !(blocks.equals("-") && water == 0)) changed = tick;
        if (!how.equals("NONE") && !Arrays.asList(used.split(",")).contains(how)) used += (used.isEmpty() ? "" : ",") + how;
        lowest = Math.min(lowest, p.getHealth());
        var behavior = bot.getPathingBehavior();
        boolean idle = behavior.getCurrent() == null && behavior.getNext() == null && behavior.getInProgress().isEmpty()
                && behavior.getGoal() == null && !bot.getCustomGoalProcess().isActive();
        int boats = 0;
        for (Entity e : mc.level.entitiesForRendering()) if (e instanceof AbstractBoat) boats++;
        Vec3 v = p.getDeltaMovement();
        var o = mc.options;
        var in = p.input.keyPresses;
        try {
            Files.writeString(log, trialId(index) + "\t" + tick + "\t" + System.currentTimeMillis() + "\t" + System.nanoTime() + "\t" + phase.name().toLowerCase(Locale.ROOT)
                    + "\t" + p.getX() + "\t" + p.getY() + "\t" + p.getZ() + "\t" + v.x + "\t" + v.y + "\t" + v.z
                    + "\t" + p.getYRot() + "\t" + p.getXRot() + "\t" + SENT_YAW.getFloat(p) + "\t" + SENT_PITCH.getFloat(p)
                    + "\t" + p.onGround() + "\t" + p.getHealth() + "\t" + p.fallDistance
                    + "\t" + p.getInventory().getSelectedSlot() + "\t" + items(p) + "\t" + owner + "\t" + how + "\t" + toggle.value
                    + "\t" + keys(o.keyUp.isDown(), o.keyLeft.isDown(), o.keyDown.isDown(), o.keyRight.isDown(),
                            o.keySprint.isDown(), o.keyJump.isDown(), o.keyShift.isDown())
                    + "\t" + keys(in.forward(), in.left(), in.backward(), in.right(), in.sprint(), in.jump(), in.shift())
                    + "\t" + (fighting && phase == Phase.AIR) + "\t" + p.isInWater() + "\t" + p.onClimbable()
                    + "\t" + (p.getVehicle() instanceof AbstractBoat) + "\t" + boats
                    + "\t" + blocks + "\t" + water + "\t" + sources + "\t" + idle
                    + "\t" + BaritoneAPI.getSettings().allowLadderClutch.value + "\t" + mc.level.getBlockState(MARKER).is(Blocks.DIAMOND_BLOCK) + "\t" + p.isFallFlying() + "\n", StandardOpenOption.APPEND);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    // One bad rescue shouldn't hide the other trials, so write it down and move on. The checker decides.
    private boolean finish(Minecraft mc, Trial t, boolean server) throws IOException {
        release(mc);
        force(false);
        Files.writeString(timing, trialId(index) + "\t" + result + "\t" + launched + "\t" + first + "\t" + changed + "\t" + contact + "\t" + released
                + "\t" + toggled + "\t" + lowest + "\t" + (used.isEmpty() ? "-" : used) + "\t" + server + "\n", StandardOpenOption.APPEND);
        System.out.println("SOPRANO_AUTO_END " + t.id() + " result=" + result + " techniques=" + used + " hp=" + lowest
                + " server=" + server + " wallMs=" + System.currentTimeMillis());
        if (++index == trials.size()) {
            enable(false);
            System.out.println("SOPRANO_COURSES_DONE trials=" + index);
            return true;
        }
        prepare();
        return false;
    }

    private boolean staged(Minecraft mc, LocalPlayer p, Trial t) {
        String expected = t.item == null ? "-" : "0:" + t.item + "*" + t.count;
        if (t == Trial.FALLBACK) expected += ";1:water_bucket*1";
        if (t.hasWings()) {
            if (!p.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).is(net.minecraft.world.item.Items.ELYTRA)) return false;
            if (items(p).endsWith(":elytra*1")) expected=items(p);
        }
        return p.isAlive() && mc.gameMode.getPlayerMode() == GameType.SURVIVAL && !p.hasInfiniteMaterials()
                && p.getHealth() >= 20 && p.onGround() && !p.isPassenger() && p.getInventory().getSelectedSlot() == SLOT
                && Math.abs(p.getX() - 312.5) < .01 && Math.abs(p.getY() - t.startY()) < .01 && Math.abs(p.getZ() - t.startZ()) < .01
                && p.getDeltaMovement().horizontalDistance() < .001 && items(p).equals(expected)
                && mc.level.getBlockState(MARKER).is(Blocks.GOLD_BLOCK) && !active();
    }

    boolean tick(Minecraft mc) throws IOException {
        absent = 0;
        Trial t = trials.get(index);
        LocalPlayer p = mc.player;
        since++;
        if (phase == Phase.DEAD) {
            // Give the respawn protection time to run out as well
            if (!p.isAlive()) {
                if (since % 40 == 1) p.respawn();
                if (since > 400) throw new IllegalStateException("No respawn after " + t.id());
                calm = 0;
                return false;
            }
            return ++calm > 80 && finish(mc, t, false);
        }
        if (phase == Phase.SETUP) {
            p.getInventory().setSelectedSlot(SLOT);
            if (++waiting > 400) throw new IllegalStateException("AutoClutch setup failed " + t.id() + " " + p.position() + " " + items(p));
            if (!staged(mc, p, t)) {
                ready = 0;
                // A new floor can push the player before the teleport settles.
                // Recenter only during setup, with the watcher still disabled.
                if (waiting % 60 == 0 && mc.level.getBlockState(MARKER).is(Blocks.GOLD_BLOCK)
                        && p.onGround() && p.getDeltaMovement().horizontalDistance() < .001
                        && (Math.abs(p.getX() - 312.5) >= .01 || Math.abs(p.getZ() - t.startZ()) >= .01)) {
                    commands("tp Dev 312.5 " + t.startY() + " " + t.startZ() + " 0 10");
                }
                return false;
            }
            if (++ready < 15 || index == 0 && waiting < 60) return false;
            scan(mc, t, true);
            if (t.on) enable(true);
            if (!Boolean.getBoolean("soprano.lab.side")) {
                mc.gui.hud.setOverlayMessage(Component.literal("Auto Clutch    /    " + t.id()), false);
            }
            System.out.println("SOPRANO_AUTO_BEGIN " + t.id() + " wallMs=" + System.currentTimeMillis());
            enter(Phase.STAND);
            return false;
        }

        if (mc.gameMode.getPlayerMode() != GameType.SURVIVAL || p.hasInfiniteMaterials()) throw new IllegalStateException("Not in Survival");
        tick++;
        scan(mc, t, false);
        if (launched < 0 && !p.onGround()) launched = tick;
        if (contact < 0 && phase == Phase.AIR && caught(p)) contact = tick;
        if (released < 0 && first >= 0 && !active()) released = tick;
        if (released >= 0 && active()) released = -1; // changed its mind, so it wasn't done yet
        sample(mc, p, t);
        if (!p.isAlive()) {
            result = "dead";
            release(mc);
            force(false);
            enable(false);
            calm = 0;
            enter(Phase.DEAD);
            return false;
        }

        switch (phase) {
            case STAND -> {
                if (since >= 12) launch(mc, p, t);
            }
            case LAUNCH -> run(mc, p, t);
            case AIR -> {
                if (t == Trial.GLIDE) {
                    // Level out and glide onto the pearl control's plateau.
                    int elapsed = tick - launched;
                    if (elapsed == 5) p.setXRot(0);
                    mc.options.keyJump.setDown(elapsed == 5);
                }
                if (t == Trial.FALLBACK && active()) BaritoneAPI.getSettings().allowPlace.value = false;
                if (t == Trial.TOGGLE && toggled < 0 && active()) {
                    enable(false);
                    toggled = tick;
                }
                if (t == Trial.MENU && toggled < 0 && active()) {
                    mc.pauseGame(false);
                    if (mc.gui.screen() == null) throw new IllegalStateException("Pause screen failed to open");
                    toggled = tick;
                }
                if (t == Trial.MENU && toggled >= 0 && tick == toggled + 2) mc.gui.setScreen(null);
                if (contact >= 0) {
                    release(mc);
                    if (t == Trial.FORCE) force(false);
                    enter(Phase.REST);
                } else if (since > 200) {
                    result = "timeout";
                    release(mc);
                    force(false);
                    enter(Phase.PROOF);
                } else {
                    fight(mc, t);
                    if ((t == Trial.TURNOFF || t == Trial.TURNJUMP || t == Trial.TURNLAST) && !active()) {
                        p.setYRot(Math.max(HEADING, p.getYRot() - TURN));
                    }
                }
            }
            case REST -> {
                // Bucket pickup and sliding down a ladder both happen in here
                boolean still = (p.onGround() || p.isPassenger()) && p.getDeltaMovement().horizontalDistance() < .01;
                calm = still && !active() ? calm + 1 : 0;
                if (calm >= 20 || since > 160) {
                    result = calm >= 20 ? "settled" : "stuck";
                    // Does the player get the mouse and keyboard back? Sneaking can't knock anyone off a one-block perch.
                    p.setYRot(p.getYRot() + 7);
                    mc.options.keyShift.setDown(true);
                    enter(Phase.PROBE);
                }
            }
            case PROBE -> {
                if (since == 6) mc.options.keyShift.setDown(false);
                if (since >= 20) enter(Phase.PROOF);
            }
            case PROOF -> {
                if (since == 1) commands(proof(mc, p));
                boolean server = mc.level.getBlockState(MARKER).is(Blocks.DIAMOND_BLOCK);
                if (server || since > 60) return finish(mc, t, server);
            }
            default -> throw new IllegalStateException(phase.name());
        }
        return false;
    }

    private void launch(Minecraft mc, LocalPlayer p, Trial t) throws IOException {
        switch (t.launch) {
            case IMPULSE -> {
                // Same departure as CatchLab. The next vanilla tick lands on z=307.08, y=280.50.
                double angle = Math.toRadians(t == Trial.ANGLE15 ? 15 : t == Trial.ANGLE30 ? -30 : t == Trial.ANGLE45 ? 45 : 0);
                double out = (t == Trial.BRAKE ? .11 : .39) * Math.cos(angle) / .91, up = .27 / .98 + .08;
                double side = .39 * Math.sin(angle) / .91;
                p.setPos((t == Trial.OFFSET ? 312.92 : 312.5) - side, t.top() + .50 - up, 307.08 - out);
                p.setOnGround(false);
                p.setDeltaMovement(side, up, out);
                enter(Phase.AIR);
            }
            // The server takes the floor away, so nobody touches the player at all
            case DROP -> {
                if (t == Trial.KNOCKBACK) {
                    // A server hit applies vanilla knockback, without us setting velocity or moving the player.
                    // Peaceful rejects mob attacks. Enable the hit for this command only.
                    commands("difficulty normal\ndamage Dev 1 minecraft:mob_attack by @e[type=minecraft:cow,limit=1,sort=nearest]\ndifficulty peaceful");
                } else if (t == Trial.RESUME) {
                    bot.getCustomGoalProcess().setGoalAndPath(new baritone.api.pathing.goals.GoalXZ(312, 320));
                } else {
                    commands("fill 311 " + (t.top() - 1) + " 304 313 " + (t.top() - 1) + " 306 minecraft:air");
                }
                enter(Phase.LAUNCH);
            }
            default -> {
                mc.options.keyUp.setDown(true);
                mc.options.keySprint.setDown(t.launch != Launch.STEP && !t.walkingJump());
                enter(Phase.LAUNCH);
            }
        }
    }

    // Keyboard only. Stops touching the keys the moment the player is committed to the fall.
    private void run(Minecraft mc, LocalPlayer p, Trial t) throws IOException {
        if (since > 100) {
            release(mc);
            result = "no_takeoff";
            enter(Phase.PROOF);
            return;
        }
        if (t.launch == Launch.DROP) {
            if (t == Trial.RESUME && p.onGround() && p.getZ() >= 307.5
                    && bot.getPathingBehavior().getCurrent() != null && toggled < 0) {
                commands("fill 311 296 304 313 296 322 minecraft:air");
                toggled = tick;
            }
            if (!p.onGround() && (t != Trial.RESUME || toggled >= 0)) enter(Phase.AIR);
            return;
        }
        if (t.launch == Launch.STEP || t.launch == Launch.WALKOFF) {
            if (p.onGround()) return;
            release(mc);
            enter(Phase.AIR);
            return;
        }
        mc.options.keyJump.setDown(p.onGround() && p.getZ() >= (t.walkingJump() ? 306.8 : 306.52));
        if (t.launch != Launch.RUNUP) {
            if (!p.onGround()) enter(Phase.AIR); // still holding W, like anyone would
            return;
        }
        if (p.onGround() || p.getZ() < 307.55 && !active()) return;
        release(mc);
        fight(mc, t);
        enter(Phase.AIR);
    }
}
