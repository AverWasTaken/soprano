package baritone.utils;

import baritone.api.pathing.movement.IMovement;
import baritone.api.utils.BetterBlockPos;
import baritone.pathing.movement.movements.MovementFall;
import baritone.pathing.movement.movements.MovementTraverse;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PathCuesTest {
    @BeforeClass
    public static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    public void onlyTheMissingBridgeBlockIsDotted() {
        BetterBlockPos a = new BetterBlockPos(0, 64, 0);
        BetterBlockPos b = new BetterBlockPos(1, 64, 0);
        BetterBlockPos c = new BetterBlockPos(2, 64, 0);
        List<IMovement> moves = List.of(new MovementTraverse(null, a, b), new MovementTraverse(null, b, c));
        PathCues cues = new PathCues(moves, Set.of(c.below()));
        assertFalse(cues.placing(0));
        assertTrue(cues.placing(1));
        assertFalse(new PathCues(moves, Set.of()).placing(1));
    }

    @Test
    public void amberStartsPastThreeBlocksAndSkipsSearchLines() {
        BetterBlockPos start = new BetterBlockPos(0, 64, 0);
        PathCues cues = new PathCues(List.of(
                new MovementFall(null, start, new BetterBlockPos(1, 61, 0)),
                new MovementFall(null, start, new BetterBlockPos(1, 60, 0))), Set.of());
        assertFalse(cues.drop(0));
        assertTrue(cues.drop(1));
        assertFalse(PathCues.NONE.drop(0));
        assertFalse(PathCues.NONE.placing(0));
    }
}
