package adris.altoclef.ui.gui.hud;

import baritone.behavior.trip.Trip;
import baritone.behavior.trip.TripToast;

// A snapshot of one corner card. The command takes the source's long id. Trips also have a
// revision so a Stop button can never replace Yes or No under a click, even on the same trip.
public record ToastView(Key key, Kind kind, String title, String body, String item, String meta,
                        int have, int need, boolean retryable) {
    public enum Source { TRIP, FOOD, ROTTEN, NETHER, TASK }
    public enum Kind { ASK, COLLECTING, DONE, SUCCESS, FAILURE }
    public record Key(Source source, long id, int revision) {}

    public static ToastView trip(TripToast.View trip) {
        if (trip == null || trip.kind() == TripToast.Kind.NONE) return null;
        Kind kind = switch (trip.kind()) {
            case ASK -> Kind.ASK;
            case COLLECTING -> Kind.COLLECTING;
            case DONE -> Kind.DONE;
            case NONE -> throw new IllegalArgumentException("No trip card");
        };
        return new ToastView(new Key(Source.TRIP, trip.tripId(), trip.id()), kind,
                title(trip), body(trip), itemFor(trip), meta(trip), trip.have(), trip.need(), false);
    }

    public static ToastView food(long id) {
        return question(Source.FOOD, id, "Out of food", "Get some food, then return to your task?", "bread");
    }

    public static ToastView rotten(long id) {
        return question(Source.ROTTEN, id, "Eat rotten flesh?",
                "It's the only food left. I'll remember your choice. You can change it in settings.", "rotten_flesh");
    }

    public static ToastView nether(long id, String items) {
        return question(Source.NETHER, id, "Go to the Nether for this build?",
                "Choose No to skip these blocks.\n" + items, "netherrack");
    }

    private static ToastView question(Source source, long id, String title, String body, String item) {
        return new ToastView(new Key(source, id, 0), Kind.ASK, title, body, "minecraft:" + item, null, 0, 0, false);
    }

    public static ToastView result(long id, boolean success, String title, String detail, boolean retryable) {
        return new ToastView(new Key(Source.TASK, id, 0), success ? Kind.SUCCESS : Kind.FAILURE,
                title, detail, null, success ? null : "Failed", 0, 0, !success && retryable);
    }

    public boolean asking() {
        return kind == Kind.ASK;
    }

    public boolean collecting() {
        return kind == Kind.COLLECTING;
    }

    public boolean hasButtons() {
        return asking() || collecting() || retryable;
    }

    // Path questions and updates use the same names and counts as the command.

    private static String itemFor(TripToast.View v) {
        boolean pick = switch (v.kind()) {
            case ASK -> v.ask() == Trip.Ask.FASTER && v.pickaxe();
            case COLLECTING -> v.phase() == TripToast.Phase.PICKAXE;
            default -> false;
        };
        return pick ? "minecraft:stone_pickaxe" : "minecraft:dirt";
    }

    private static String title(TripToast.View v) {
        return switch (v.kind()) {
            case ASK -> v.ask() == Trip.Ask.FASTER ? "Faster path found" : "Path needs blocks";
            case COLLECTING -> v.need() > 0 ? "Collecting blocks" : "Making a stone pickaxe";
            case DONE -> v.need() > 0 ? "Got " + blocks(v.need()) + (v.pickaxe() ? " and a stone pickaxe" : "") : "Got a stone pickaxe";
            default -> "";
        };
    }

    private static String meta(TripToast.View v) {
        if (v.kind() == TripToast.Kind.ASK && v.ask() == Trip.Ask.FASTER && v.savedTicks() >= 20) {
            return "saves " + TripToast.duration(v.savedTicks());
        }
        if (v.kind() == TripToast.Kind.COLLECTING && v.need() > 0) {
            // no spaces, the status panel's "12/24" and this one are the same number
            return v.have() + "/" + v.need();
        }
        return null;
    }

    private static String body(TripToast.View v) {
        return switch (v.kind()) {
            // "24 blocks", the same words as the chat line next to it
            case ASK -> v.ask() == Trip.Ask.FASTER ? fasterBody(v) : "I need " + blocks(v.blocks()) + " for this path.\nCollect them?";
            case COLLECTING -> collectingBody(v);
            case DONE -> "Carrying on with the path.";
            default -> "";
        };
    }

    private static String fasterBody(TripToast.View v) {
        if (v.blocks() > 0 && v.pickaxe()) {
            return "It needs " + blocks(v.blocks()) + " and a stone pickaxe.\nGet them first?";
        }
        if (v.pickaxe()) {
            return "It needs a stone pickaxe.\nMake one first?";
        }
        return "It needs " + blocks(v.blocks()) + ".\nGet them first?";
    }

    private static String collectingBody(TripToast.View v) {
        TripToast.Phase phase = v.phase() == null ? TripToast.Phase.BY_HAND : v.phase();
        return switch (phase) {
            case PICKAXE -> v.need() > 0 ? "Making a stone pickaxe first, then blocks." : "Then back on the path.";
            // by hand is anything that comes out without a pickaxe, not only dirt
            case BY_HAND -> "Digging nearby, then back on the path.";
            case MINING -> "Mining nearby, then back on the path.";
        };
    }

    private static String blocks(int n) {
        return n + (n == 1 ? " block" : " blocks");
    }
}
