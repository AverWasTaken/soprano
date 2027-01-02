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

import baritone.api.pathing.goals.Goal;
import baritone.api.pathing.goals.GoalBlock;
import baritone.api.pathing.goals.GoalXZ;
import baritone.api.pathing.goals.GoalYLevel;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

// the task that was running, as it sits in task.json. what it had done so far isn't in here and doesn't have to be: get and
// mine count the bag, a build looks at the blocks, and the gamer keeps its own file. no game in here so a test can have it
public record SavedTask(int schema, Job job, String title, Where where, boolean sameDimension, boolean paused, int tries) {

    static final int SCHEMA = 1;
    // a task that takes the game down with it would do that on every join forever
    static final int MAX_TRIES = 3;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    // wait is over by the time we're back, give would give it all again, and hunt and punk go after players, which nobody
    // wants to find out about from the other side of a login screen
    private static final Set<String> RESUMABLE = Set.of("get", "mine", "goto", "follow", "food", "meat", "gamer", "branchmine",
            "equip", "locate_structure", "locatestructure", "deposit", "stash", "hero", "selfcare", "coverwithblocks", "coverwithsand");

    public enum Kind {
        COMMAND,
        // "range x y z", the command only takes a waypoint for the middle
        FARM,
        // a file and nothing else, it goes where its placement says
        PLACED_BUILD,
        GUI_BUILD
    }

    public record Job(Kind kind, String line) {
    }

    // server is empty in singleplayer, the file is inside the save there and that's all the proof it needs. on a server one
    // address can be a lobby and five worlds behind it, and the game stopped telling clients the seed hash. so it goes by
    // where the world spawn is and by the world's clock, see clockFits. player is for two accounts on one server
    public record Where(String server, String player, String dimension, String spawn, long gameTime, long millis) {

        // the clocks run, everything else only moves when we do
        boolean samePlace(Where o) {
            return server.equals(o.server) && player.equals(o.player) && dimension.equals(o.dimension) && spawn.equals(o.spawn);
        }
    }

    // a server that crashed comes back a bit younger than we left it
    private static final long ROLLBACK_TICKS = 6000;
    // and our clock and theirs don't have to agree to the minute
    private static final long AHEAD_TICKS = 1200;

    // a world ages 20 ticks a second at most and never gets younger, so after an hour away it can't be three days older. some
    // other world hitting that window by accident is possible, it just takes two worlds born about the same time
    static boolean clockFits(Where then, Where now) {
        long aged = now.gameTime - then.gameTime;
        long away = Math.max(0, now.millis - then.millis) / 50;
        return aged >= -ROLLBACK_TICKS && aged <= away + AHEAD_TICKS;
    }

    public enum Fit {
        OK,
        OTHER_WORLD,
        OTHER_DIMENSION
    }

    static SavedTask of(Job job, String title, Where where, boolean sameDimension, boolean paused, int tries) {
        return new SavedTask(SCHEMA, job, title, where, sameDimension, paused, tries);
    }

    SavedTask withPaused(boolean now) {
        return new SavedTask(schema, job, title, where, sameDimension, now, tries);
    }

    SavedTask withTries(int now) {
        return new SavedTask(schema, job, title, where, sameDimension, paused, now);
    }

    SavedTask withWhere(Where now) {
        return new SavedTask(schema, job, title, now, sameDimension, paused, tries);
    }

    Fit fit(Where now) {
        if (now == null || !where.server.equals(now.server) || !where.player.equals(now.player)) {
            return Fit.OTHER_WORLD;
        }
        if (!where.server.isEmpty() && (!where.spawn.equals(now.spawn) || !clockFits(where, now))) {
            return Fit.OTHER_WORLD;
        }
        return sameDimension && !where.dimension.equals(now.dimension) ? Fit.OTHER_DIMENSION : Fit.OK;
    }

    public static Job command(String line) {
        return new Job(Kind.COMMAND, line);
    }

    // null when typing the line again wouldn't be the same job
    public static Job typed(String line) {
        // a ~ means where the player stood, and that's not where they'll be standing
        if (line == null || line.length() > 1024 || line.indexOf(';') >= 0 || line.indexOf('~') >= 0
                || line.indexOf('\n') >= 0 || line.indexOf('\r') >= 0) {
            return null;
        }
        String clean = line.trim();
        String label = clean.split("\\s+", 2)[0].toLowerCase(Locale.ROOT);
        if (!RESUMABLE.contains(label)) {
            return null;
        }
        // "gamer phase nether" is a jump. the run knows what phase it got to since
        return command(label.equals("gamer") ? "gamer" : clean);
    }

    // goto, come, waypoints and click to go, all down to the coordinates they ended up as
    public static Job trip(Goal goal) {
        if (goal instanceof GoalBlock b) {
            return command("goto " + b.x + " " + b.y + " " + b.z);
        } else if (goal instanceof GoalXZ xz) {
            return command("goto " + xz.getX() + " " + xz.getZ());
        } else if (goal instanceof GoalYLevel y) {
            return command("goto " + y.level);
        }
        return null;
    }

    String toJson() {
        return GSON.toJson(this);
    }

    // null for anything that isn't a whole one of ours. a half a task is worse than none
    static SavedTask parse(String text) {
        try {
            SavedTask t = GSON.fromJson(text, SavedTask.class);
            if (t == null || t.schema != SCHEMA || t.job == null || t.job.kind == null || t.job.line == null || t.title == null
                    || t.where == null || t.where.server == null || t.where.player == null || t.where.dimension == null
                    || t.where.spawn == null) {
                return null;
            }
            return t;
        } catch (JsonParseException | IllegalStateException e) {
            return null;
        }
    }

    static SavedTask load(Path file) {
        try {
            return Files.isRegularFile(file) ? parse(Files.readString(file, StandardCharsets.UTF_8)) : null;
        } catch (IOException e) {
            return null;
        }
    }

    // forced to the disk before the move. without that a power cut can leave the new name pointing at an empty file, and a
    // power cut is half the reason this exists
    void save(Path file) throws IOException {
        Files.createDirectories(Objects.requireNonNull(file.toAbsolutePath().getParent()));
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        try (FileChannel out = FileChannel.open(tmp, StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
            ByteBuffer bytes = ByteBuffer.wrap(toJson().getBytes(StandardCharsets.UTF_8));
            while (bytes.hasRemaining()) {
                out.write(bytes);
            }
            out.force(true);
        }
        try {
            Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
