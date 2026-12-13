package baritone.pathing.neural;

import baritone.pathing.neural.Trials.Loadout;

/** Training profiles specify the effective equipment and status attributes sent to a client. */
final class Loadouts {
    static void apply(Body body, Loadout kit) {
        switch (kit) {
            case NORMAL -> {}
            case HUNGRY -> body.food = 6;
            case BLIND -> body.blind = true;
            case SPEED_II -> body.walkSpeed *= 1 + 2 * (double)0.2f;
            case SLOWNESS -> body.walkSpeed *= 1 - (double)0.15f;
            case JUMP_I -> body.jumpBoost = 1;
            case JUMP_II -> body.jumpBoost = 2;
            case SLOW_FALL -> body.slowFall = true;
            case LEVITATE -> body.levitation = 1;
            case WEAVING -> body.weaving = true;
            case DOLPHIN -> body.dolphinsGrace = true;
            case LEATHER -> body.leatherBoots = true;
            case SWIFT_SNEAK_III -> body.sneakSpeed = 0.75f;
            case SOUL_SPEED_III -> {
                body.soulSpeed = 3;
                body.walkSpeed += 0.0615;
                body.efficiency = 1;
            }
            case DEPTH_STRIDER_III -> body.waterEfficiency = 1;
            case USE_ITEM -> {
                body.useSpeed = 0.2f;
                body.itemBlocksSprint = true;
            }
            case HIGH_STEP -> body.step = 1.1f;
            case LOW_GRAVITY -> body.gravity = 0.04;
            case LOW_DRAG -> {
                body.frictionModifier = 0.75f;
                body.airDragModifier = 0.5f;
            }
            case HIGH_BOUNCE -> body.bounce = 0.6;
        }
    }
}
