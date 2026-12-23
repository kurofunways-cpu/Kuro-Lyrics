package io.github.kurofunways.orbit;

import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

public class PolicyTest {
    private static final String APP = "io.github.kurofunways.orbit";
    private boolean allows(String pkg, int uid) {
        return Policy.target(pkg, uid, 10110, APP);
    }

    @Test public void acceptsOrdinaryPackage() {
        assertTrue(allows("com.example.a_game2", 10111));
    }
    @Test public void refusesInvalidArguments() {
        for (String bad : new String[]{null, "", "android", "com..example", "--user", "com.a b",
                "com.a\n", "com.example;exit", "com.2bad", "/system/bin/id"}) {
            assertFalse(allows(bad, 10111));
        }
    }
    @Test public void refusesSelfAndManager() {
        assertFalse(allows(APP, 10111));
        assertFalse(allows("com.other", 10110));
        assertFalse(allows(Policy.MANAGER, 10112));
    }
    @Test public void refusesOtherProfilesAndSystemUids() {
        for (int uid : new int[]{0, -1, 2000, 9999, 20000, 99123, 1010111})
            assertFalse(allows("com.app", uid));
        assertTrue(Policy.target("com.other", 1010111, 1010110, APP));
    }
    @Test public void readsPackagesAndChecksIdentityAgain() {
        Map<String, Integer> apps = Policy.installed("ignored\npackage:com.example uid:10035\r\n"
                + "package:com.other uid:10034\npackage:com.family uid:10034\n");
        assertTrue(Policy.unique(apps, "com.example", 10035));
        assertFalse(Policy.unique(apps, "com.example", 10034));
        assertFalse(Policy.unique(apps, "com.other", 10034));
        assertFalse(Policy.unique(apps, "com.missing", 10036));
    }
    @Test public void deduplicatesSortsAndFiltersProcesses() {
        String ps = "  UID\n0\n   10001\n1010001\n   10000\n10001\n99999\n2000\n";
        assertArrayEquals(new int[]{10000, 10001}, Policy.processes(ps, 0));
        assertArrayEquals(new int[]{1010001}, Policy.processes(ps, 10));
    }
    @Test(expected = IllegalStateException.class) public void rejectsUnknownFormat() {
        Policy.processes("USER\nu0_a12\n", 0);
    }
    @Test public void acceptsBundledAppsButKeepsCoreComponentsProtected() {
        assertTrue(allows("com.android.deskclock", 10087));
        assertTrue(allows("com.google.android.youtube", 10111));
        assertTrue(allows("com.google.android.apps.photos", 10111));
        assertTrue(allows("com.android.vending", 10111));
        assertTrue(allows("com.google.android.googlequicksearchbox", 10111));
        assertFalse(allows("com.google.android.gms", 10111));
        assertFalse(allows("com.android.systemui", 10111));
        assertFalse(allows("com.android.settings", 10111));
        assertFalse(allows("com.android.permissioncontroller", 10111));
    }
    @Test public void clampsMovementToWindow() {
        assertEquals(0, Policy.clamp(-90, 0, 200), 0);
        assertEquals(80, Policy.clamp(80, 0, 200), 0);
        assertEquals(200, Policy.clamp(500, 0, 200), 0);
    }
    @Test public void keepsRetryingWithoutHurry() {
        long total = 0;
        for (int i = 0; i < 5; i++) total += Policy.retryDelay(i);
        assertEquals(1000, Policy.retryDelay(0));
        // Android reconsiders a refused request after ten seconds.
        assertTrue(total > 10_000);
        assertEquals(60_000, Policy.retryDelay(6));
        assertEquals(60_000, Policy.retryDelay(Integer.MAX_VALUE));
    }
    @Test public void explainsOnlyUnexpectedExits() {
        assertNull(LastExit.reason(16));
        assertNull(LastExit.reason(1));
        assertEquals("o Android precisou de memória", LastExit.reason(3));
        assertNotNull(LastExit.reason(99));
    }
}
