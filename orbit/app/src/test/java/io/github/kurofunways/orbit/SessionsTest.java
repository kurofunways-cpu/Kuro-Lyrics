package io.github.kurofunways.orbit;

import org.junit.Test;
import static org.junit.Assert.*;

public class SessionsTest {
    private static final long MINUTE = 60_000L;
    private final Sessions s = new Sessions();

    @Test public void onlyForegroundTimeIsCounted() {
        s.resume("game", "Main", 100);
        assertEquals(20 * MINUTE, s.current().duration(100 + 20 * MINUTE));
        s.pause("game", "Main", 100 + 21 * MINUTE);
        assertNull(s.current());
        assertEquals(21 * MINUTE, s.get("game").duration(100 + 60 * MINUTE));
        s.resume("game", "Main", 100 + 60 * MINUTE);
        assertEquals(2000, s.current().duration(2100 + 60 * MINUTE));
    }

    @Test public void navigationWithinAppDoesNotResetClock() {
        s.resume("game", "Main", 100);
        s.pause("game", "Main", 3000);
        s.resume("game", "Play", 3100);
        s.pause("game", "Main", 3200);
        s.resume("game", "Play", 3300);
        assertEquals(100, s.current().start);
        assertEquals(20 * MINUTE, s.current().duration(100 + 20 * MINUTE));
    }

    @Test public void switchingAppsEndsOldSessionEvenWithoutPause() {
        s.resume("game", "Main", 100);
        s.resume("browser", "Home", 900);
        s.pause("game", "Main", 950);
        assertEquals("browser", s.current().pkg);
        assertEquals(800, s.get("game").duration(30000));
        s.resume("game", "Main", 1050);
        assertEquals(1050, s.current().start);
        assertEquals(150, s.get("browser").duration(30000));
    }

    @Test public void lockEndsEvenShortSessions() {
        s.resume("game", null, 100);
        s.interrupt(800);
        assertNull(s.current());
        assertEquals(700, s.get("game").duration(3900));
        s.resume("game", null, 1000);
        assertEquals(1000, s.current().start);
    }

    @Test public void sendsEachMilestoneOnceAndRestartsForNewSession() {
        s.resume("game", null, 100);
        assertEquals(0, s.reminder(100 + 20 * MINUTE - 1));
        assertEquals(20, s.reminder(100 + 20 * MINUTE));
        assertEquals(0, s.reminder(100 + 20 * MINUTE + 2000));
        assertEquals(40, s.reminder(100 + 40 * MINUTE + 1000));
        assertEquals(60, s.reminder(100 + 60 * MINUTE + 1000));
        s.interrupt(100 + 61 * MINUTE);
        assertEquals(0, s.reminder(100 + 80 * MINUTE));
        s.resume("game", null, 100 + 81 * MINUTE);
        assertEquals(20, s.reminder(100 + 101 * MINUTE));
    }

    @Test public void noRetroactiveAlertsWhenPermissionGrantedLate() {
        s.resume("game", null, 100);
        assertEquals(0, s.reminder(100 + 38 * MINUTE));
        assertEquals(40, s.reminder(100 + 40 * MINUTE));
    }

    @Test public void durationsAndReminderLanguage() {
        assertEquals("45 s", Sessions.durationText(45000));
        assertEquals("20 min", Sessions.durationText(20 * MINUTE));
        assertEquals("1 h", Sessions.durationText(60 * MINUTE));
        assertEquals("1 h 20 min", Sessions.durationText(80 * MINUTE));
        assertEquals("Você está usando Jogo há 20 minutos.", Sessions.reminderText("Jogo", 20));
        assertEquals("Você está usando Jogo há 1 hora.", Sessions.reminderText("Jogo", 60));
        assertEquals("Você está usando Jogo há 2 horas.", Sessions.reminderText("Jogo", 120));
    }

    @Test public void oldEntriesExpireAndContinuousSessionSurvivesMidnight() {
        s.resume("old", "A", 100);
        s.resume("current", "B", 300);
        s.prune(Sessions.DAY + 301);
        assertNull(s.get("old"));
        assertEquals(300, s.current().start);
        assertSame(s.current(), s.get("current"));
    }
}
