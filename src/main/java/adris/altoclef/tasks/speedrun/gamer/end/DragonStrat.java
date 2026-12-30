package adris.altoclef.tasks.speedrun.gamer.end;

// bedsLeft includes the bed on the pillar. The sword task already handles clearing crystals safely.
public enum DragonStrat {
    BEDS,
    CRYSTALS,
    SWORD;

    public static DragonStrat choose(int bedsLeft, boolean clearCrystals, boolean crystalsSeen) {
        if (clearCrystals && crystalsSeen) return CRYSTALS;
        return bedsLeft > 0 ? BEDS : SWORD;
    }

    // Compare health across the whole attempt. A bed hit can be completely healed by the timeout.
    public boolean stalledBeds(double startHealth, double lastHealth, boolean newerServer) {
        return this == BEDS && newerServer && startHealth > 0 && lastHealth >= startHealth;
    }
}
