package adris.altoclef.ui.gui.model;

import baritone.api.Settings.CadenceModelChoice;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

// what the model picker says about each Cadence-1 actor. plain words for people who never opened neural/README.md.
// no minecraft in here so the test can poke it. the timings are the in game p50-p95 range per decision on the lab
// box (i3-13100TE, 4 cores, 61 ordinary routes each, neural/results/minecraft/summary.tsv). every model finished all
// 61 routes there with travel times inside 1% of each other, so nothing in here gets to say bigger is better
public final class CadenceModelCatalog {

    public enum Load { LIGHT, MEDIUM, HEAVY }

    // INCLUDED: inside the jar. READY: the optional file is there and the size matches the release. ODD_SIZE: there,
    // but not the size we shipped, could be a half download. the loader still verifies it and falls back loudly, so
    // we let people try it. MISSING: picking it would only get you Distilled plus a warning, so the picker won't
    public enum Status { INCLUDED, READY, ODD_SIZE, MISSING }

    public record Entry(CadenceModelChoice choice, String name, String file, long parameters, int headerBytes,
                        Load load, String timing, String tagline, String about, String needs) {

        public boolean included() {
            return file == null;
        }

        public boolean recommended() {
            return choice == CadenceModelChoice.BUNDLED;
        }

        // float32 weights, nothing else is kept around once it's loaded
        public long weightBytes() {
            return parameters * Float.BYTES;
        }

        // magic, schema, inputs, width, actions (+ blocks for SNM2), then the weights, then a sha-256
        public long fileBytes() {
            return headerBytes + weightBytes() + 32;
        }

        public String memory() {
            return megabytes(weightBytes());
        }

        public String loadWord() {
            return switch (load) {
                case LIGHT -> "Light";
                case MEDIUM -> "Medium";
                case HEAVY -> "Heavy";
            };
        }
    }

    public static final String FOLDER = "baritone/cadence";
    // the optional files live here. the picker only ever opens it through vanilla's link confirmation, never downloads
    public static final String DOWNLOADS = "https://huggingface.co/SopranoMC/Cadence-1";
    public static final String OVERRIDE_PROPERTY = "soprano.cadence.model";
    public static final String MEASURED_ON = "Measured in game on a 4-core Intel i3-13100TE. A game tick is 50 ms.";

    // short on purpose: on a 320 wide screen the card is ~140 px and every word is another wrapped line
    private static final String ANY_PC = "Typical Minecraft PC. Allow 70 MB for weights.";
    private static final String BIG_PC = "Fast desktop CPU. Keep 1 GB free in Minecraft.";

    // SNM2 headers are 24 bytes, the one SNM1 (baseline, two 2048-wide layers) is 20. sizes in neural/results
    private static final List<Entry> ENTRIES = List.of(
            new Entry(CadenceModelChoice.BUNDLED, "Distilled", null, 3_899_919L, 24, Load.LIGHT, "about 2-3 ms",
                    "The built-in model",
                    "Good for everyday play. Finished all 221 test routes. Full saved just 26 ticks in total.",
                    ANY_PC),
            new Entry(CadenceModelChoice.TAKEOFF, "Takeoff", "Cadence-1-Takeoff.bin", 3_899_919L, 24, Load.LIGHT,
                    "about 2-3 ms", "Jump timing variant",
                    "A different way to time jumps. As light as Distilled, with similar travel times.",
                    ANY_PC),
            new Entry(CadenceModelChoice.MEDIUM, "Medium", "Cadence-1-Medium.bin", 26_128_399L, 24, Load.MEDIUM,
                    "about 10-17 ms", "Bigger student, 7x the size",
                    "A larger version of Takeoff. Each decision can use a third of a game tick.",
                    "Recent desktop CPU. Keep 512 MB free in Minecraft."),
            new Entry(CadenceModelChoice.FULL, "Full", "Cadence-1-Full.bin", 102_588_431L, 24, Load.HEAVY,
                    "about 24-37 ms", "Original teacher, 26x the size",
                    "The original model that taught Distilled. Can make the game stutter.",
                    BIG_PC),
            new Entry(CadenceModelChoice.TAKEOFF_FULL, "Takeoff Full", "Cadence-1-Takeoff-Full.bin", 102_588_431L, 24,
                    Load.HEAVY, "about 23-36 ms", "Takeoff teacher, 26x the size",
                    "The model that taught Takeoff and Medium. Can make the game stutter.",
                    BIG_PC),
            new Entry(CadenceModelChoice.BASELINE, "Baseline", "Cadence-1-Baseline.bin", 5_146_639L, 20, Load.LIGHT,
                    "about 2-4 ms", "Earlier walking model",
                    "The earlier walking model, kept for comparison. Try it if a newer model has trouble somewhere.",
                    ANY_PC));

    private CadenceModelCatalog() {
    }

    // DISTILLED is the bundled student read from disk, same weights. one row for both or people pick the "other one"
    public static List<Entry> entries() {
        return ENTRIES;
    }

    public static Entry entryFor(CadenceModelChoice choice) {
        CadenceModelChoice c = choice == null || choice == CadenceModelChoice.DISTILLED ? CadenceModelChoice.BUNDLED : choice;
        for (Entry e : ENTRIES) {
            if (e.choice() == c) {
                return e;
            }
        }
        return ENTRIES.get(0);
    }

    // one stat per file, no reads. the screen calls this when it opens, never per frame
    public static Status status(Entry e, Path gameDir) {
        if (e.included()) {
            return Status.INCLUDED;
        }
        if (gameDir == null) {
            return Status.MISSING;
        }
        try {
            Path p = gameDir.resolve(FOLDER).resolve(e.file());
            if (!Files.isRegularFile(p)) {
                return Status.MISSING;
            }
            return Files.size(p) == e.fileBytes() ? Status.READY : Status.ODD_SIZE;
        } catch (Exception ex) {
            // a folder we can't read is a file we can't load
            return Status.MISSING;
        }
    }

    public static Map<CadenceModelChoice, Status> scan(Path gameDir) {
        Map<CadenceModelChoice, Status> out = new EnumMap<>(CadenceModelChoice.class);
        for (Entry e : ENTRIES) {
            out.put(e.choice(), status(e, gameDir));
        }
        return out;
    }

    public static boolean usable(Status s) {
        return s != Status.MISSING;
    }

    // what the setting actually gets you. a missing optional file loads Distilled (with a chat warning), DISTILLED
    // with its file gone does the same. the override wins over all of it, that's the caller's job to check first
    public static Entry effective(CadenceModelChoice choice, Map<CadenceModelChoice, Status> scan) {
        Entry e = entryFor(choice);
        if (choice == CadenceModelChoice.DISTILLED || e.included()) {
            return e;
        }
        Status s = scan.get(e.choice());
        return s == null || s == Status.MISSING ? entryFor(CadenceModelChoice.BUNDLED) : e;
    }

    // the -D override, as a file name. read once when the jvm started, same as CadenceDriver does
    public static String overrideName(String property) {
        if (property == null || property.isBlank()) {
            return null;
        }
        try {
            Path name = Path.of(property).getFileName();
            return name == null ? property : name.toString();
        } catch (Exception e) {
            return property;
        }
    }

    // 15,599,676 bytes reads as "15 MB" and 410 million as "391 MB". MiB under the hood, nobody wants to see the i
    static String megabytes(long bytes) {
        long mib = Math.round(bytes / (1024.0 * 1024.0));
        return Math.max(1, mib) + " MB";
    }
}
