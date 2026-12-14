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
        assertEquals(INSPECT, rule.observe(11000, 11000, null, true));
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
            assertEquals(decisions[i], check(times[i], ProcessState.SERVICE));
        assertEquals(3, rule.attempts());
    }

    @Test public void expiresAndReleasesOnClockChanges() {
        long end = Sessions.DAY + 1000;
        assertEquals(RELEASE, rule.observe(end, end, null, true));
        assertEquals(RELEASE, rule.observe(21000, 5000, null, true));
        assertEquals(RELEASE, rule.observe(1000, 500, null, true));
    }

    private RestartRule.Decision check(long time, ProcessState state) {
        RestartRule.Decision action = rule.observe(time, time, null, true);
        return action == INSPECT ? rule.inspect(time, state) : action;
    }

    @Test public void ignoresCacheUntilAServiceStartsMinutesLater() {
        for (long t = 2000; t <= 302000; t += 2500) {
            assertEquals(WAIT, check(t, ProcessState.CACHE));
        }
        assertEquals(0, rule.attempts());
        assertEquals(RETRY, check(325000, ProcessState.SERVICE));
        assertEquals(1, rule.attempts());
        assertEquals(WAIT, rule.observe(335000, 335000, null, false));
        assertEquals(WAIT, check(490000, ProcessState.BACKGROUND));
        assertEquals(RETRY, check(493000, ProcessState.BACKGROUND));
        assertEquals(2, rule.attempts());
    }

    @Test public void topReleasesWatchEvenWhenUsageEventsAreLate() {
        assertEquals(WAIT, check(2500, ProcessState.UNKNOWN));
        assertEquals(WAIT, check(5000, ProcessState.UNKNOWN));
        assertFalse(rule.checking(5000));
        assertEquals(WAIT, check(9000, ProcessState.OTHER));
        assertFalse(rule.checking(9000));
        assertEquals(RELEASE, check(22000, ProcessState.TOP));
        assertEquals(0, rule.attempts());
    }

    @Test public void identifiesAndroidStatesByName() {
        assertEquals(ProcessState.SERVICE, ProcessState.parse("4 (FOREGROUND_SERVICE)\n"));
        assertTrue(ProcessState.parse("10 (SERVICE)").canRetry());
        assertEquals(ProcessState.BACKGROUND, ProcessState.parse("11 (RECEIVER)"));
        assertEquals(ProcessState.TOP, ProcessState.parse("2 (TOP)"));
        for (String line : new String[]{"19 (CACHED_EMPTY)", "16 (CACHED_ACTIVITY)",
                "17 (CACHED_ACTIVITY_CLIENT)", "18 (CACHED_RECENT)"}) {
            assertEquals(ProcessState.CACHE, ProcessState.parse(line));
            assertFalse(ProcessState.parse(line).canRetry());
        }
    }

    @Test public void neverStopsTopOrAmbiguousProcessesAutomatically() {
        for (String line : new String[]{"2 (TOP)", "3 (BOUND_TOP)", "12 (TOP_SLEEPING)",
                "0 (PERSISTENT)", "11", "unknown", "20 (NONEXISTENT)", "", null,
                "15 (LAST_ACTIVITY)", "10 (SERVICE)\n2 (TOP)", "4 (VENDOR_SERVICE)"})
            assertFalse(ProcessState.parse(line).canRetry());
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
