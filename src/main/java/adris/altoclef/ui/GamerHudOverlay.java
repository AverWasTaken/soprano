package adris.altoclef.ui;

import adris.altoclef.AltoClef;
import adris.altoclef.BuildInfo;
import adris.altoclef.tasks.speedrun.gamer.GamerHudState;
import adris.altoclef.tasks.speedrun.gamer.GamerHudState.DetourRow;
import adris.altoclef.tasks.speedrun.gamer.GamerHudState.FurnaceRow;
import adris.altoclef.tasks.speedrun.gamer.GamerHudState.KitRow;
import adris.altoclef.tasks.speedrun.gamer.GamerPhase;
import adris.altoclef.tasks.speedrun.gamer.GamerTask;
import adris.altoclef.tasks.speedrun.gamer.HudRules;
import adris.altoclef.ui.gui.hud.GamerPanel;
import adris.altoclef.ui.gui.hud.GamerPanel.Kind;
import adris.altoclef.ui.gui.hud.GamerPanel.Line;
import adris.altoclef.ui.gui.mc.GamerPanelHud;
import adris.altoclef.util.helpers.CombatCommit;
import baritone.Baritone;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.WinScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;

import java.util.ArrayList;
import java.util.List;

// The engine freezes its half once per tick. Combat, furnace clocks and health still move while the engine sits out.
public class GamerHudOverlay {
    private static final String BUILD_TAG = HudRules.buildTag(BuildInfo.id());
    private final GamerPanelHud hud = new GamerPanelHud();
    private long layoutTick = -1;
    private GamerPanel.Card card;
    private GamerHudState last;
    private boolean detailed;

    // the card of a run that was just won, and how long it has been up. the task that made it is gone by the time anyone looks,
    // so this is the one place that keeps it
    private GamerHudState won;
    private HudRules.Linger linger = new HudRules.Linger();
    // the connection it was won on. the respawn after the credits builds a new level but keeps the connection, leaving the world
    // does not, and the card must not follow us into the next one
    private Object wonOn;

    // GamerTask hands over its last card when the run ends DONE
    public void win(GamerHudState card) {
        won = card;
        wonOn = Minecraft.getInstance().getConnection();
        linger = new HudRules.Linger();
        layoutTick = -1;
    }

    public void clear() {
        won = null;
        wonOn = null;
        last = null;
        card = null;
        layoutTick = -1;
    }

    public void render(AltoClef mod, GuiGraphicsExtractor graphics) {
        Minecraft mc = Minecraft.getInstance();
        // f1 hides the hud, f3 is busy enough
        if (mc.level == null || mc.player == null || mc.gui.hud.isHidden() || mc.getDebugOverlay().showDebugScreen()) {
            return;
        }
        if (!Baritone.settings().altoGamerHud.value) {
            return;
        }
        // only a run that is going has a live card, the old task can sit in the chain after the runner went idle
        GamerHudState state = mod.getTaskRunner().isActive() && mod.getUserTaskChain().getCurrentTask() instanceof GamerTask run
                ? run.hudSnapshot() : null;
        if (state != null) {
            // a new run took over, the old win is history
            won = null;
            wonOn = null;
        } else {
            state = lingeringWin(mc);
        }
        if (state == null) {
            card = null;
            last = null;
            layoutTick = -1;
            return;
        }
        long tick = mc.level.getGameTime();
        boolean debug = Baritone.settings().altoHudDetailed.value;
        if (tick != layoutTick || state != last || debug != detailed) {
            card = layout(mod, mc.player, state, tick, debug);
            last = state;
            layoutTick = tick;
            detailed = debug;
        }
        hud.render(graphics, card);
    }

    // the win card while its thirty seconds last. they start with the first frame it can be seen: the credits cover the whole
    // screen for a minute or two after the dragon, and a card that timed out behind them would never have been shown
    private GamerHudState lingeringWin(Minecraft mc) {
        if (won == null) {
            return null;
        }
        if (mc.getConnection() != wonOn) {
            clear();
            return null;
        }
        long now = System.currentTimeMillis();
        boolean show = linger.visible(now, mc.gui.screen() instanceof WinScreen);
        if (linger.over(now)) {
            clear();
            return null;
        }
        return show ? won : null;
    }

    private static GamerPanel.Card layout(AltoClef mod, LocalPlayer player, GamerHudState state, long tick, boolean detailed) {
        CombatCommit.Mode mode = state.phase() == GamerPhase.DONE ? CombatCommit.Mode.NONE : mod.getMobDefenseChain().combatMode();
        String combat = null;
        String warning = null;
        if (mode == CombatCommit.Mode.RUN) {
            combat = "Run";
            int remaining = HudRules.blocksToGo(player.getX(), player.getZ(), mod.getMobDefenseChain().combatRunOriginX(),
                    mod.getMobDefenseChain().combatRunOriginZ(), CombatCommit.RUN_DISTANCE);
            warning = remaining + " blocks to go";
        } else if (mode == CombatCommit.Mode.FIGHT) {
            combat = "Fight";
            warning = mod.getMobDefenseChain().combatFightName();
        }
        // A fight ends the detour and freezes the engine's copy of it.
        DetourRow detour = combat == null ? state.detour() : null;
        List<Line> lines = new ArrayList<>(HudRules.MAX_ROWS);
        List<KitRow> rows = state.rows();
        int count = Math.min(rows.size(), HudRules.kitRowBudget(state.furnaces().size(), detour != null));
        int next = 0;
        if (!rows.isEmpty() && rows.get(0).working()) {
            lines.add(kit(rows.get(next++)));
        }
        for (FurnaceRow f : state.furnaces()) {
            int left = HudRules.secondsLeft(f.doneTick(), tick);
            lines.add(new Line(id(f.icon()), f.words(), left == 0 ? "Done" : HudRules.clock(left) + " left",
                    Kind.FURNACE, HudRules.furnaceFraction(f.startTick(), f.doneTick(), tick)));
        }
        while (next < count) {
            lines.add(kit(rows.get(next++)));
        }
        if (detour != null) {
            String name = HudRules.detourName(detour.name(), detour.blocks(), detour.dug(), detour.digCap());
            String clock = HudRules.clock(HudRules.detourSecondsLeft(detour.startTick(), detour.budgetSeconds(), tick));
            lines.add(new Line(id(detour.icon()), name, clock, Kind.DETOUR, -1));
        }
        String vitals = "HP " + (int) Math.ceil(player.getHealth()) + "    Food " + state.foodUnits() + "/" + state.foodTarget();
        return new GamerPanel.Card(state.phase(), state.secondsInPhase(), state.budgetMinutes(), state.action(), combat,
                warning, lines, vitals, "Attempt " + state.attempt(), detailed ? BUILD_TAG : null);
    }

    private static Line kit(KitRow row) {
        String count = row.counted() ? row.have() + "/" + row.want() : row.have() > 0 ? Integer.toString(row.have()) : "";
        Kind kind = row.done() ? Kind.DONE : row.working() ? Kind.WORKING : Kind.KIT;
        double progress = row.working() && row.counted() ? HudRules.fraction(row.have(), row.want()) : -1;
        return new Line(id(row.icon()), row.name(), count, kind, progress);
    }

    private static String id(Item item) {
        return item == null ? null : BuiltInRegistries.ITEM.getKey(item).toString();
    }
}
