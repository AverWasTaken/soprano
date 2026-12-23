package adris.altoclef.ui.gui.mc;

import com.google.gson.JsonObject;
import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class AiBridgeTest {
    @Test
    public void gameJobsRunOnlyOnDrainAndClosedRequestsCannotAct() throws Exception {
        var client = Thread.currentThread();
        var calls = new AtomicInteger();
        var bridge = new AiBridge((name, args) -> {
            assertSame(client, Thread.currentThread());
            return Map.of("count", calls.incrementAndGet());
        });
        for (boolean connected : new boolean[]{true, false}) {
            var work = new FutureTask<>(() -> bridge.call("status", new JsonObject(), () -> connected));
            Thread.startVirtualThread(work);
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (!work.isDone() && System.nanoTime() < end) {
                bridge.tick();
                Thread.sleep(1);
            }
            if (connected) assertEquals(1, work.get(1, TimeUnit.SECONDS).get("count"));
            else assertTrue(assertThrows(ExecutionException.class, () -> work.get(1, TimeUnit.SECONDS))
                    .getCause() instanceof McpProtocol.Failure);
        }
        bridge.close();
        assertThrows(McpProtocol.Failure.class, () -> bridge.call("status", new JsonObject(), () -> true));
        assertEquals(1, calls.get());
    }

    @Test
    public void immediateResultsDeathsAndWorldChangesAreNotLostOrConsumed() throws Exception {
        var bridge = new AiBridge((name, args) -> Map.of());
        long before = bridge.cursor();
        bridge.publish("a", 1, "started", "get diamond");
        bridge.publish("a", 1, "death", "Player died.");
        bridge.publish("a", 1, "stopped", "Stopped.");
        bridge.publish("a", 0, "respawned", "Player respawned.");
        bridge.publish("a", 0, "disconnected", "Left world.");
        bridge.publish("b", 0, "connected", "Joined another world.");
        var page = bridge.await(before, 0);
        assertEquals(page, bridge.await(before, 0));
        assertEquals(6L, page.get("cursor"));
        assertEquals(6, ((List<?>) page.get("events")).size());
        assertEquals(List.of(), bridge.await(6, 0).get("events"));
        assertThrows(McpProtocol.Failure.class, () -> bridge.await(7, 0));
        for (int i = 0; i < 128; i++) bridge.publish("b", 2, "progress", "Collecting");
        var missed = bridge.await(before, 0);
        assertEquals(true, missed.get("missed"));
        assertEquals(38L, missed.get("cursor"));
        assertEquals(false, bridge.await(38, 0).get("missed"));
        bridge.close();
        assertThrows(McpProtocol.Failure.class, () -> bridge.await(38, 0));
    }

    @Test
    public void approvalIsRequiredForAliasesDestructiveSubcommandsAndOtherRegisteredCommands() {
        for (String line : List.of("get diamond 3 iron_pickaxe 1", "gamer", "goto ~ 64 ~", "mine 5 iron_ore",
                "stop", "pause", "resume")) {
            assertTrue(AiCommands.direct(AiCommands.label(line), line));
        }
        for (String line : List.of("gamer reset", "gamer trace", "build house.schem", "set allowBreak true",
                "custom2 supplies", "give Alex diamond", "cancel", "?", "reset all")) {
            assertFalse(AiCommands.direct(AiCommands.label(line), line));
        }
        for (String line : List.of("/say hello", "#goto 1 2", "get iron; stop", "get iron\nstop", "stop now",
                "build ..\\file", "build X:file", "explorefilter ../file.json", "set altoDeathCommand hello",
                "settings altoIdleCommand get gold", "set load private.txt", "get iron\u202estop")) {
            assertThrows(McpProtocol.Failure.class, () -> AiCommands.label(line));
        }
    }
}
