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

import adris.altoclef.resume.SavedTask.Fit;
import adris.altoclef.resume.SavedTask.Job;
import adris.altoclef.resume.SavedTask.Kind;
import adris.altoclef.resume.SavedTask.Where;
import baritone.api.pathing.goals.GoalBlock;
import baritone.api.pathing.goals.GoalXZ;
import baritone.api.pathing.goals.GoalYLevel;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.*;

public class SavedTaskTest {
    private static final long HOUR = 3_600_000L;
    private static final Where HOME = new Where("play.example.net", "alex", "minecraft:overworld", "0, 64, 0", 500_000, 10 * HOUR);

    @Rule
    public TemporaryFolder dir = new TemporaryFolder();

    private static SavedTask task(Where where, boolean sameDimension) {
        return SavedTask.of(SavedTask.command("mine 64 iron_ore"), "Mine 64 Iron Ore", where, sameDimension, false, 0);
    }

    private static Where later(long ticks, long millis) {
        return new Where(HOME.server(), HOME.player(), HOME.dimension(), HOME.spawn(), HOME.gameTime() + ticks, HOME.millis() + millis);
    }

    @Test
    public void onlyTheSameServerAccountAndSpawnFit() {
        SavedTask t = task(HOME, true);
        assertEquals(Fit.OK, t.fit(later(1000, HOUR)));
        assertEquals(Fit.OTHER_WORLD, t.fit(null));
        assertEquals(Fit.OTHER_WORLD, t.fit(new Where("other.example.net", "alex", HOME.dimension(), HOME.spawn(), 500_000, 10 * HOUR)));
        assertEquals(Fit.OTHER_WORLD, t.fit(new Where(HOME.server(), "steve", HOME.dimension(), HOME.spawn(), 500_000, 10 * HOUR)));
        assertEquals(Fit.OTHER_WORLD, t.fit(new Where(HOME.server(), "alex", HOME.dimension(), "8, 70, 8", 500_000, 10 * HOUR)));
        assertEquals(Fit.OTHER_WORLD, t.fit(new Where("", "", HOME.dimension(), HOME.spawn(), 500_000, 10 * HOUR)));
    }

    @Test
    public void theLobbyBehindTheSameAddressHasAnotherClock() {
        SavedTask t = task(HOME, true);
        // an hour is 72000 ticks
        assertEquals(Fit.OK, t.fit(later(72_000, HOUR)));
        assertEquals(Fit.OTHER_WORLD, t.fit(later(200_000, HOUR)));
        assertEquals(Fit.OTHER_WORLD, t.fit(later(-400_000, HOUR)));
        // the server went down too and lost a few minutes, or stood still with nobody on it
        assertEquals(Fit.OK, t.fit(later(-5000, HOUR)));
        assertEquals(Fit.OK, t.fit(later(0, 100 * HOUR)));
    }

    @Test
    public void singleplayerGoesByTheFileBeingInTheSave() {
        Where save = new Where("", "", "minecraft:overworld", "0, 64, 0", 500_000, 10 * HOUR);
        // a power cut costs up to an autosave, and a backup a lot more
        assertEquals(Fit.OK, task(save, true).fit(new Where("", "", "minecraft:overworld", "1, 64, 0", 100, 10 * HOUR)));
    }

    @Test
    public void aJobAboutThisPlaceWaitsForItsDimension() {
        Where nether = new Where(HOME.server(), "alex", "minecraft:the_nether", HOME.spawn(), 500_100, 10 * HOUR + 5000);
        assertEquals(Fit.OTHER_DIMENSION, task(HOME, true).fit(nether));
        assertEquals(Fit.OK, task(HOME, false).fit(nether));
    }

    @Test
    public void onlyLinesThatMeanTheSameLaterAreSaved() {
        assertEquals(SavedTask.command("get iron_pickaxe"), SavedTask.typed(" get iron_pickaxe "));
        assertEquals(SavedTask.command("gamer"), SavedTask.typed("gamer phase nether"));
        assertNull(SavedTask.typed("goto ~ ~ ~100"));
        assertNull(SavedTask.typed("get dirt;goto 1 2"));
        assertNull(SavedTask.typed("get dirt\nstop"));
        for (String line : new String[] {null, "", "wait 60", "give Alex apple", "punk Alex", "hunt", "set allowBreak false", "stop"}) {
            assertNull(line, SavedTask.typed(line));
        }
    }

    @Test
    public void aTripIsSavedAsWhereItEndedUp() {
        assertEquals("goto 1 64 -3", SavedTask.trip(new GoalBlock(1, 64, -3)).line());
        assertEquals("goto 10 -20", SavedTask.trip(new GoalXZ(10, -20)).line());
        assertEquals("goto 12", SavedTask.trip(new GoalYLevel(12)).line());
        assertNull(SavedTask.trip(null));
    }

    @Test
    public void whatIsSavedComesBack() throws IOException {
        Path file = dir.getRoot().toPath().resolve("altoclef").resolve("task.json");
        assertNull(SavedTask.load(file));
        SavedTask t = SavedTask.of(new Job(Kind.FARM, "20 1 64 1"), "Farm crops", HOME, true, true, 2);
        t.save(file);
        assertEquals(t, SavedTask.load(file));
        t.withPaused(false).save(file);
        assertFalse(SavedTask.load(file).paused());
        assertFalse(Files.exists(file.resolveSibling("task.json.tmp")));
    }

    @Test
    public void aBrokenFileIsNoTask() throws IOException {
        Path file = dir.newFile("task.json").toPath();
        String good = task(HOME, true).toJson();
        for (String text : new String[] {"", "{}", "nope", "[]", good.substring(0, good.length() / 2), good.replace("\"COMMAND\"", "\"RITUAL\""),
                good.replace("\"schema\": 1", "\"schema\": 2")}) {
            Files.writeString(file, text);
            assertNull(text, SavedTask.load(file));
        }
    }
}
