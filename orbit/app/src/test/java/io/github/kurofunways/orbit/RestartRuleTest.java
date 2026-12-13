package io.github.kurofunways.orbit;

import org.junit.Test;
import static org.junit.Assert.*;
import static io.github.kurofunways.orbit.RestartRule.Decision.*;

public class RestartRuleTest {
    private final RestartRule rule = new RestartRule("game", 10100, 50, 1000, 1000);

    @Test public void noStopForHistoryOrOneSnapshot() {
        assertEquals(WAIT, rule.observe(2000, 2000, null, false));
        assertEquals(WAIT, rule.observe(3000, 3000, null, true));
        assertEquals(WAIT, rule.observe(6000, 6000, null, false));
        assertEquals(WAIT, rule.observe(9000, 9000, null, true));
        assertEquals(WAIT, rule.observe(10999, 10999, null, true));
        assertEquals(RETRY, rule.observe(11000, 11000, null, true));
    }

    @Test public void reopeningEndsWatchEvenAfterALaterSwitch() {
        Sessions history = new Sessions();
        history.resume("game", "Main", 600);
        history.stopped("game", 1000);
        assertNull(history.current());
        assertEquals(WAIT, rule.observe(1500, 1500, history.get("game"), true));
        history.resume("game", "Main", 2000);
        assertEquals(RELEASE, rule.observe(5200, 5200, history.get("game"), true));
        history.resume("other", "Other", 6000);
        assertEquals(RELEASE, rule.observe(7800, 7800, history.get("game"), true));
    }

    @Test public void boundedBackoff() {
        long[] times = {2000, 4000, 6500, 8500, 9000, 12000, 15000, 19000, 22000, 38000, 39000};
        RestartRule.Decision[] decisions = {WAIT, RETRY, WAIT, WAIT, RETRY, WAIT, WAIT, RETRY, WAIT, WAIT, LIMIT};
        for (int i = 0; i < times.length; i++)
            assertEquals(decisions[i], rule.observe(times[i], times[i], null, true));
    }

    @Test public void expiresAndReleasesOnClockChanges() {
        long end = Sessions.DAY + 1000;
        assertEquals(RELEASE, rule.observe(end, end, null, true));
        assertEquals(RELEASE, rule.observe(21000, 5000, null, true));
        assertEquals(RELEASE, rule.observe(1000, 500, null, true));
    }

    @Test public void neverStopsTopOrAmbiguousProcessesAutomatically() {
        assertTrue(RestartRule.background("4 (FOREGROUND_SERVICE)\n"));
        assertTrue(RestartRule.background("10 (SERVICE)"));
        assertTrue(RestartRule.background("19 (CACHED_EMPTY)"));
        for (String line : new String[]{"2 (TOP)", "3 (BOUND_TOP)", "12 (TOP_SLEEPING)",
                "0 (PERSISTENT)", "11", "unknown", "20 (NONEXISTENT)", ""})
            assertFalse(RestartRule.background(line));
    }

    @Test public void stoppingBackgroundAppLeavesCurrentTimerAlone() {
        Sessions history = new Sessions();
        history.resume("video", "Player", 1200);
        history.stopped("game", 1300);
        assertEquals("video", history.current().pkg);
        history.stopped("video", 1100);
        assertEquals(1200, history.current().start);
    }
}
