package adris.altoclef.ui.gui.mc;

import adris.altoclef.ui.gui.mc.McpProtocol.Failure;
import com.google.gson.JsonObject;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;

// A bridge belongs to exactly one launch. The client only publishes events and drains ready
// work. HTTP workers do all the waiting, including when a world is loading or the game hangs.
final class AiBridge implements McpServer.Handler {
    private static final int HISTORY = 128;
    private final ArrayDeque<Map<String, Object>> events = new ArrayDeque<>();
    private final ArrayBlockingQueue<FutureTask<Map<String, ?>>> pending = new ArrayBlockingQueue<>(8);
    private final McpProtocol.Tools game;
    private volatile boolean closed;
    private int waiting;
    private long cursor;

    AiBridge(McpProtocol.Tools game) {
        this.game = game;
    }

    @Override
    public Map<String, ?> call(String name, JsonObject args, BooleanSupplier connected) throws InterruptedException {
        if ("wait_events".equals(name)) {
            return await(args.get("after").getAsLong(),
                    args.has("timeoutSeconds") ? args.get("timeoutSeconds").getAsInt() : 20);
        }
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        var job = new FutureTask<Map<String, ?>>(() -> {
            if (closed || !connected.getAsBoolean() || System.nanoTime() - deadline >= 0) {
                throw new Failure("Request expired before reaching the game.");
            }
            return game.call(name, args);
        });
        synchronized (this) {
            if (closed) throw new Failure("AI Mode is off.");
            if (!pending.offer(job)) throw new Failure("Game queue is full. Check status before trying again.");
        }
        try {
            return job.get(5, TimeUnit.SECONDS);
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof Failure f) throw f;
            throw new Failure("Game action failed. Check status and ask the player before retrying.");
        } catch (CancellationException | TimeoutException expired) {
            throw new Failure("Game response unavailable. Check status and ask the player before retrying.");
        } finally {
            job.cancel(false);
            pending.remove(job);
        }
    }

    void tick() {
        for (int i = 0; i < 2 && !closed; i++) {
            var job = pending.poll();
            if (job == null) break;
            job.run();
        }
    }

    synchronized long cursor() {
        return cursor;
    }

    synchronized void publish(String world, long task, String type, String message) {
        if (closed) return;
        if (events.size() == HISTORY) events.removeFirst();
        events.addLast(Map.of("cursor", ++cursor, "worldSession", world, "taskId", task,
                "type", type, "message", message));
        notifyAll();
    }

    synchronized Map<String, ?> await(long after, int seconds) throws InterruptedException {
        // Reserve capacity for status, pause and stop even while multiple agents are listening.
        if (waiting >= 3) throw new Failure("Too many event waits. Share one cursor per agent.");
        if (after > cursor) throw new Failure("Unknown cursor. Get a new cursor from status.");
        waiting++;
        try {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
            while (!closed && cursor == after) {
                long left = deadline - System.nanoTime();
                if (left <= 0) break;
                TimeUnit.NANOSECONDS.timedWait(this, left);
            }
            if (closed) throw new Failure("AI Mode is off.");
            List<Map<String, Object>> page = events.stream().filter(e -> (long) e.get("cursor") > after).limit(32).toList();
            return Map.of("cursor", page.isEmpty() ? cursor : page.getLast().get("cursor"),
                    "missed", after < cursor - events.size(), "events", page);
        } finally {
            waiting--;
        }
    }

    synchronized void close() {
        closed = true;
        events.clear();
        pending.forEach(job -> job.cancel(false));
        pending.clear();
        notifyAll();
    }
}
