package adris.altoclef.tasks.resources;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public class SheepSearchTest {
    private final SheepSearch search = new SheepSearch();

    @Test
    public void walkingBetweenTwoSheepKeepsTheFirstUntilItCannotBeShorn() {
        var flock = List.of("one", "two");
        String first = SheepSearch.choose(flock, null, s -> true, s -> s.equals("one") ? 25 : 36);
        assertEquals("one", first);
        assertSame(first, SheepSearch.choose(flock, first, s -> true, s -> s.equals("one") ? 36 : 25));
        assertSame(first, SheepSearch.choose(flock, first, s -> true, s -> s.equals("one") ? 900 : 800));
        assertEquals("two", SheepSearch.choose(flock, first, s -> true, s -> s.equals("one") ? 900 : 9));
        assertEquals("two", SheepSearch.choose(flock, first, s -> !s.equals(first), s -> 25));
        assertNull(SheepSearch.choose(List.of("two"), first, s -> false, s -> 25));
    }

    @Test
    public void aCaveClimbKeepsOneGoalWhileDistantSheepComeAndGo() {
        assertEquals(65, search.climb(24, 41, false));
        assertEquals(65, search.climb(23, 55, false));
        assertEquals(65, search.climb(60, 9, false));
        assertEquals(82, search.climb(65, 17, false));
        assertEquals(79, search.climb(79, 2, false));
        assertEquals(77, search.climb(77, 5, false));
    }

    @Test
    public void aLocalSheepOrAClimbThatGoesNowhereLetsTheHuntContinue() {
        assertEquals(65, search.climb(24, 41, false));
        assertEquals(24, search.climb(24, 41, true));
        for (int i = 0; i < 2000; i++) search.climb(24, 41, false);
        assertEquals(24, search.climb(24, 41, false));
    }
}
