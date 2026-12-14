package adris.altoclef.ui.gui.model;

import adris.altoclef.ui.gui.facade.HistoryAccess.Entry;
import adris.altoclef.ui.gui.facade.HistoryAccess.Outcome;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

// Only a player's own task commands may have an action in History. Never retain chat,
// settings, scripts, arbitrary aliases, or the objects that ran completed tasks.
public final class TaskJournal {
    public static final int LIMIT = 40;
    private static final Set<String> REPEATABLE = Set.of("get", "mine", "goto", "follow", "food", "meat",
            "gamer", "branchmine", "equip", "hunt", "run", "locate_structure", "locatestructure", "farm", "explore", "wait");

    // Transferring items is a real job, but one slipped click should never give them away again.
    private static final Set<String> REPORT_ONLY = Set.of("give", "deposit", "stash", "punk", "hero", "selfcare",
            "idle", "coverwithblocks", "coverwithsand");

    private record Saved(Entry entry, String command, String dimension) {}
    private record Running(Object owner, long start, String title, String command, String dimension,
                           Map<String, Integer> bag) {}

    private long sequence;
    private Running current;
    private final List<Saved> recent = new ArrayList<>();
    private List<Entry> entries = List.of();

    public List<Entry> entries() {
        return entries;
    }

    public boolean running() {
        return current != null;
    }

    public String title() {
        return current == null ? null : current.title;
    }

    public long elapsedMillis(long now) {
        return current == null ? 0 : Math.max(0, (now - current.start) / 1_000_000L);
    }

    public boolean owns(Object owner) {
        return current != null && current.owner == owner;
    }

    private static String label(String line) {
        return line == null ? "" : line.trim().split("\\s+", 2)[0].toLowerCase(Locale.ROOT);
    }

    public static boolean userTask(String line) {
        String label = label(line);
        return REPEATABLE.contains(label) || REPORT_ONLY.contains(label);
    }

    public static boolean travel(String line) {
        return switch (label(line)) {
            case "goto", "come", "waypoints", "waypoint", "wp" -> true;
            default -> false;
        };
    }

    public static String repeatable(String line) {
        if (line == null || line.length() > 1024 || line.indexOf(';') >= 0 || line.indexOf('\n') >= 0
                || line.indexOf('\r') >= 0) {
            return null;
        }
        return REPEATABLE.contains(label(line)) ? line.trim() : null;
    }

    public void start(Object owner, String title, String line, String dimension, long now, Map<String, Integer> bag) {
        if (current != null) {
            finish(current.owner, Outcome.REPLACED, "", now, bag);
        }
        current = new Running(owner, now, title, repeatable(line), dimension, Map.copyOf(bag));
    }

    public Entry finish(Object owner, Outcome outcome, String reason, long now, Map<String, Integer> bag) {
        if (!owns(owner)) {
            return null;
        }
        Running run = current;
        current = null;
        Entry entry = new Entry(++sequence, run.title, outcome, duration(now - run.start),
                reason == null ? "" : reason, gains(run.bag, bag), run.command != null);
        recent.add(0, new Saved(entry, run.command, run.dimension));
        if (recent.size() > LIMIT) {
            recent.remove(LIMIT);
        }
        entries = recent.stream().map(Saved::entry).toList();
        return entry;
    }

    public String command(long id, String dimension) {
        for (Saved saved : recent) {
            if (saved.entry.id() == id && saved.dimension.equals(dimension)) {
                return saved.command;
            }
        }
        return null;
    }

    public void clear() {
        current = null;
        entries = List.of();
        recent.clear();
        // The next world must not reuse a button id from the last world.
    }

    static String duration(long nanos) {
        long seconds = Math.max(0, nanos / 1_000_000_000L);
        if (seconds < 60) {
            return seconds + "s";
        }
        long minutes = seconds / 60;
        return (minutes < 60 ? "" : minutes / 60 + "h ") + minutes % 60 + "m " + seconds % 60 + "s";
    }

    // Net additions, not every intermediary that was crafted and then used up.
    static String gains(Map<String, Integer> before, Map<String, Integer> after) {
        return after.entrySet().stream()
                .map(e -> Map.entry(e.getKey(), e.getValue() - before.getOrDefault(e.getKey(), 0)))
                .filter(e -> e.getValue() > 0)
                .sorted(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder())
                        .thenComparing(Map.Entry.comparingByKey()))
                .map(e -> "+" + e.getValue() + " " + e.getKey())
                .collect(Collectors.joining(" · "));
    }
}
