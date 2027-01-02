/*
 * This file is part of Soprano.
 *
 * Soprano is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Soprano is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Soprano.  If not, see <https://www.gnu.org/licenses/>.
 */

package adris.altoclef.resume;

import adris.altoclef.Debug;
import adris.altoclef.RoutineRunner;
import adris.altoclef.ui.gui.facade.Result;
import adris.altoclef.ui.gui.mc.McAiMode;
import adris.altoclef.ui.gui.mc.McSchematics;
import adris.altoclef.ui.gui.mc.TaskActivity;
import baritone.Baritone;
import baritone.altoclef.AltoClefBridge;
import baritone.api.BaritoneAPI;
import baritone.api.utils.Helper;
import baritone.cache.WorldData;
import baritone.command.defaults.ExecutionControlCommands;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.core.BlockPos;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

// keeps task.json in step with what TaskActivity says is running, and starts it again after a restart. the file is written
// when a task starts and not when the game closes: a crash doesn't tell anybody it's coming. client thread only
public final class TaskResume {

    // chunks, the inventory packet and whatever the server does to people who just joined
    private static final int SETTLE_TICKS = 60;
    // past this it evidently isn't the task that crashes us
    private static final int HEALTHY_TICKS = 1200;
    // the schematic list is read in the background
    private static final int RETRY_TICKS = 20;
    private static final int MAX_RETRIES = 15;

    private static SavedTask running;
    private static int ranFor;
    private static SavedTask pending;
    private static boolean looked;
    private static ClientLevel level;
    private static int settled;
    private static int retries;
    private static boolean toldDimension;
    // what the task we're starting right now already has on the clock
    private static int carriedTries;

    private TaskResume() {
    }

    // a new job has the bot, whatever was saved here before is history
    public static void started(SavedTask.Job job, String title, boolean sameDimension) {
        pending = null;
        running = null;
        ranFor = 0;
        int tries = carriedTries;
        carriedTries = 0;
        SavedTask.Where here = here();
        // an agent's job is the agent's to restart, it asks first
        if (job == null || here == null || !Baritone.settings().resumeTasks.value || McAiMode.active()) {
            delete();
            return;
        }
        running = SavedTask.of(job, title, here, sameDimension, ExecutionControlCommands.isPaused(), tries);
        save(running);
    }

    // done, failed, stopped or replaced. not called when we leave the world, see left
    public static void ended() {
        running = null;
        delete();
    }

    public static void left() {
        running = null;
        pending = null;
        looked = false;
        level = null;
    }

    // #stop. on the lobby that's not about the task waiting for us on the other side of it
    public static void forget() {
        if (pending != null && pending.fit(here()) != SavedTask.Fit.OTHER_WORLD) {
            pending = null;
            delete();
        }
    }

    public static void tick() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            return;
        }
        if (mc.level != level) {
            level = mc.level;
            settled = 0;
            retries = 0;
        }
        if (running != null) {
            keep();
            return;
        }
        if (!looked) {
            Path file = file();
            if (file == null) {
                return;
            }
            looked = true;
            toldDimension = false;
            pending = SavedTask.load(file);
        }
        if (pending == null || McAiMode.active() || !Baritone.settings().resumeTasks.value) {
            return;
        }
        // before anything is compared: the world's clock and its spawn come in packets of their own, right after we do
        if (!mc.player.isAlive() || !mc.level.getChunkSource().hasChunk(mc.player.chunkPosition().x(), mc.player.chunkPosition().z())
                || ++settled < SETTLE_TICKS) {
            return;
        }
        SavedTask.Fit fit = pending.fit(here());
        if (fit == SavedTask.Fit.OTHER_WORLD) {
            return;
        }
        if (busy()) {
            // the player beat us to it with something that isn't saved. starting the old job after it would come out of nowhere
            pending = null;
            delete();
            return;
        }
        if (fit == SavedTask.Fit.OTHER_DIMENSION) {
            if (!toldDimension) {
                toldDimension = true;
                say("\"" + pending.title() + "\" was cut off in " + pending.where().dimension() + ". It carries on when you're back there, "
                        + prefix() + "stop forgets it.");
            }
            return;
        }
        resume();
    }

    // the saved one follows the running one: paused or not, and for a task that walks through portals which world it's in
    private static void keep() {
        SavedTask now = running;
        if (now.paused() != ExecutionControlCommands.isPaused()) {
            now = now.withPaused(!now.paused());
        }
        if (++ranFor == HEALTHY_TICKS && now.tries() > 0) {
            now = now.withTries(0);
        }
        if (ranFor % 20 == 0) {
            SavedTask.Where here = here();
            // a mine that got walked through a portal still belongs to the side it started on
            boolean follows = here != null && (!now.sameDimension() || here.dimension().equals(now.where().dimension()));
            if (follows && !here.samePlace(now.where())) {
                now = now.withWhere(here);
            }
        }
        if (now != running) {
            running = now;
            save(now);
        }
    }

    private static void resume() {
        SavedTask task = pending;
        if (task.tries() >= SavedTask.MAX_TRIES) {
            pending = null;
            delete();
            say("Not starting \"" + task.title() + "\" again, the game went down " + task.tries() + " times right after I did.");
            return;
        }
        if (needsPlacement(task) && !McSchematics.shared().pinnedHere().containsKey(task.job().line())) {
            // without its placement it would go up at our feet
            pending = null;
            delete();
            say("Can't carry on with \"" + task.title() + "\", its placement is gone.");
            return;
        }
        if (retries == 0) {
            // on the disk before it runs, a crash doesn't wait for us to count it
            save(task.withTries(task.tries() + 1));
            if (task.paused() && !ExecutionControlCommands.isPaused()) {
                primary().getCommandManager().execute("pause");
            }
        }
        carriedTries = task.tries() + 1;
        Result result = start(task.job());
        if (!result.ok() && task.job().kind() == SavedTask.Kind.GUI_BUILD && ++retries <= MAX_RETRIES) {
            settled = SETTLE_TICKS - RETRY_TICKS;
            return;
        }
        pending = null;
        if (!result.ok()) {
            carriedTries = 0;
            delete();
            say("Couldn't carry on with \"" + task.title() + "\": " + result.message());
            return;
        }
        say("Carrying on with \"" + task.title() + "\"" + (ExecutionControlCommands.isPaused() ? ", still paused. " + prefix() + "resume to go on, "
                : ". ") + prefix() + "stop to forget it.");
        // a gui build is still being read at this point, it reports in when it starts
        if (running == null && task.job().kind() != SavedTask.Kind.GUI_BUILD) {
            carriedTries = 0;
            delete();
        }
    }

    private static boolean needsPlacement(SavedTask task) {
        return task.job().kind() == SavedTask.Kind.GUI_BUILD || task.job().kind() == SavedTask.Kind.PLACED_BUILD;
    }

    private static Result start(SavedTask.Job job) {
        return switch (job.kind()) {
            case COMMAND -> TaskActivity.again(job.line());
            case PLACED_BUILD -> TaskActivity.again("build " + job.line());
            case GUI_BUILD -> McSchematics.shared().build(job.line());
            case FARM -> farm(job);
        };
    }

    private static Result farm(SavedTask.Job job) {
        String[] n = job.line().split(" ");
        try (TaskActivity.Request ignored = TaskActivity.command("farm")) {
            TaskActivity.resumeAs(job);
            BlockPos middle = new BlockPos(Integer.parseInt(n[1]), Integer.parseInt(n[2]), Integer.parseInt(n[3]));
            primary().getFarmProcess().farm(Integer.parseInt(n[0]), middle);
            return Result.ok("Farming");
        } catch (NumberFormatException | ArrayIndexOutOfBoundsException e) {
            return Result.fail("the saved farm doesn't make sense");
        }
    }

    private static boolean busy() {
        return AltoClefBridge.userTaskActive() || RoutineRunner.get().isRunning()
                || primary().getPathingControlManager().nonTemporaryActive();
    }

    private static Baritone primary() {
        return (Baritone) BaritoneAPI.getProvider().getPrimaryBaritone();
    }

    private static SavedTask.Where here() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            return null;
        }
        boolean local = mc.hasSingleplayerServer();
        ServerData server = mc.getCurrentServer();
        if (!local && server == null) {
            return null; // a replay
        }
        return new SavedTask.Where(local ? "" : server.ip, local ? "" : mc.player.getStringUUID(),
                mc.level.dimension().identifier().toString(), mc.level.getLevelData().getRespawnData().pos().toShortString(),
                mc.level.getGameTime(), System.currentTimeMillis());
    }

    // next to gamer.json, two up from baritone's per dimension folder. no shared fallback like the gamer has: a world without
    // a folder can't be told apart from the next one
    private static Path file() {
        WorldData world = primary().getWorldProvider().getCurrentWorld();
        if (world == null || world.directory.getParent() == null || world.directory.getParent().getParent() == null) {
            return null;
        }
        return world.directory.getParent().getParent().resolve("altoclef").resolve("task.json");
    }

    private static void save(SavedTask task) {
        Path file = file();
        if (file == null) {
            return;
        }
        try {
            task.save(file);
        } catch (IOException e) {
            Debug.logInternal("task resume: could not save " + file + " (" + e.getMessage() + ")");
        }
    }

    private static void delete() {
        Path file = file();
        if (file == null) {
            return;
        }
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            Debug.logInternal("task resume: could not delete " + file + " (" + e.getMessage() + ")");
        }
    }

    private static String prefix() {
        return Baritone.settings().prefix.value;
    }

    private static void say(String line) {
        Helper.HELPER.logDirect(line);
    }
}
