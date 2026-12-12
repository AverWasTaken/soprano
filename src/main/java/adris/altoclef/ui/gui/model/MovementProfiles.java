package adris.altoclef.ui.gui.model;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

// Only movement settings belong here. Switching profiles must leave permissions to break or place
// blocks, inventory access, camera, chat, and the player's other preferences alone.
public final class MovementProfiles {

    // The boolean overrides in ExperimentalMovement. A saved Off is still Off underneath Fast Mode.
    public static final Set<String> FAST_SWITCHES = Set.of(
            "allowParkour", "allowParkourAscend", "allowParkourPlace", "allowLadderClutch", "allowNeos",
            "allowClimbJumps", "allowMomentumJumps", "allowDiagonalAscend", "allowDiagonalDescend",
            "sprintJumping", "headHitters", "allowGroundShortcuts", "allowGodBridge", "allowSwimming",
            "allowBoats", "elytraAutoJump", "preferFasterPathing");

    public record Profile(String name, String description, Map<String, String> values) {
        public Profile {
            values = Map.copyOf(values);
        }
    }

    public static final List<Profile> PRESETS = List.of(
            preset("Safe", "Walk, skip parkour and limit drops to two blocks.", false, false, 2, 20, 2),
            preset("Balanced", "Sprint on clear paths and use buckets for drops.", true, false, 3, 20, 2),
            preset("Speedrunner", "Fast Mode allows risky jumps and damaging falls.", true, true, 3, 20, 2),
            preset("Builder", "Avoid digging and placing blocks when possible.", false, false, 1, 200, 200));

    public static final Set<String> KEYS = PRESETS.get(0).values().keySet();

    private MovementProfiles() {
    }

    private static Profile preset(String name, String description, boolean sprint, boolean fast, int drop,
                                  double placement, double breaking) {
        Map<String, String> values = new LinkedHashMap<>();
        // Speedrunner uses the same underlying switches as Balanced. Turning off Fast Mode restores them.
        for (String key : FAST_SWITCHES) {
            values.put(key, "false");
        }
        values.put("allowParkourAscend", Boolean.toString(sprint));
        values.put("fastMode", Boolean.toString(fast));
        values.put("allowSprint", Boolean.toString(sprint));
        values.put("sprintAscends", Boolean.toString(sprint));
        values.put("sprintThroughDescends", Boolean.toString(sprint));
        values.put("sprintThroughCorners", Boolean.toString(sprint));
        values.put("allowDownward", Boolean.toString(sprint));
        values.put("walkWhileBreaking", Boolean.toString(sprint));
        values.put("allowWalkOnMagmaBlocks", "false");
        values.put("allowWaterBucketFall", Boolean.toString(sprint));
        values.put("maxFallHeightNoWater", Integer.toString(drop));
        values.put("maxFallHeightBucket", "20");
        values.put("fastModeMinHealth", "12.0");
        values.put("fallDamageCost", "20.0");
        values.put("blockPlacementPenalty", Double.toString(placement));
        values.put("blockBreakAdditionalPenalty", Double.toString(breaking));
        values.put("experimentalBlockPlacementPenalty", "5.0");
        values.put("experimentalJumpBias", "0.9");
        return new Profile(name, description, values);
    }

    public static String nameProblem(String name) {
        if (name == null || name.isBlank() || name.length() > 32 || name.chars().anyMatch(Character::isISOControl)) {
            return "Choose a profile name between 1 and 32 characters.";
        }
        if (name.equalsIgnoreCase("Custom") || PRESETS.stream().anyMatch(p -> p.name().equalsIgnoreCase(name))) {
            return "Choose a different name. That one is reserved.";
        }
        return null;
    }
}
