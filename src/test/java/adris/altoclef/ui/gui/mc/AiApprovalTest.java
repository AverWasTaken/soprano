package adris.altoclef.ui.gui.mc;

import adris.altoclef.ui.gui.facade.Result;
import org.junit.After;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class AiApprovalTest {
    private int runs;
    private final List<Result> decisions = new ArrayList<>();

    @After
    public void close() {
        AiApproval.clear();
    }

    private long offer(String command) {
        AiApproval.offer(command, () -> {
            assertNull(AiApproval.pending());
            runs++;
            return Result.ok("Ran once.");
        }, decisions::add);
        return AiApproval.pending().id();
    }

    @Test
    public void anOldButtonCannotRunAnotherRequestOrRepeatItsOwn() {
        long first = offer("set smoothLook true");
        assertThrows(McpProtocol.Failure.class, () -> offer("set smoothLook false"));
        AiApproval.clear();
        assertEquals(1, decisions.size());
        assertFalse(decisions.getFirst().ok());
        long next = offer("set smoothLook false");
        assertNotEquals(first, next);
        assertFalse(AiApproval.decide(first, true).ok());
        assertEquals(0, runs);
        assertEquals(next, AiApproval.pending().id());
        assertTrue(AiApproval.decide(next, true).ok());
        assertFalse(AiApproval.decide(next, true).ok());
        assertEquals(1, runs);
        assertEquals(2, decisions.size());
        assertTrue(decisions.getLast().ok());
    }

    @Test
    public void denialAndHiddenCharactersNeverDispatch() {
        assertThrows(McpProtocol.Failure.class, () -> offer("give Alex \u202ediamond"));
        assertNull(AiApproval.pending());
        long id = offer("give Alex diamond");
        assertTrue(AiApproval.decide(id, false).ok());
        assertNull(AiApproval.pending());
        assertFalse(decisions.getFirst().ok());
        assertEquals(0, runs);
    }
}
