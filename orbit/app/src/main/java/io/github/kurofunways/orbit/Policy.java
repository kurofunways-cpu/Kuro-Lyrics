package io.github.kurofunways.orbit;

import java.util.HashMap;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Policy {
    static final String MANAGER = "moe.shizuku.privileged.api";
    static final int RANGE = 100000;
    private static final Pattern PACKAGE = Pattern.compile("[a-zA-Z]\\w*(?:\\.[a-zA-Z]\\w*)+");
    private static final Pattern ENTRY = Pattern.compile("package:(\\S+)\\s+uid:(\\d+)(?:\\s.*)?");

    static boolean target(String pkg, int uid, int caller, String self) {
        return pkg != null && pkg.length() <= 255 && PACKAGE.matcher(pkg).matches()
                && !core(pkg) && !self.equals(pkg) && !MANAGER.equals(pkg) && uid != caller
                && uid / RANGE == caller / RANGE && uid % RANGE >= 10000 && uid % RANGE <= 19999;
    }

    static Map<String, Integer> installed(String output) {
        Map<String, Integer> result = new HashMap<>();
        for (String line : output.split("\n")) {
            Matcher m = ENTRY.matcher(line.trim());
            if (m.matches()) result.put(m.group(1), Integer.valueOf(m.group(2)));
        }
        return result;
    }

    static boolean unique(Map<String, Integer> apps, String name, int uid) {
        if (!Integer.valueOf(uid).equals(apps.get(name))) return false;
        int n = 0;
        for (int id : apps.values()) if (id == uid) n++;
        return n == 1;
    }

    static int[] processes(String text, int user) {
        TreeSet<Integer> ids = new TreeSet<>();
        boolean valid = false;
        for (String line : text.split("\n")) {
            try {
                int uid = Integer.parseInt(line.trim());
                valid = true;
                if (uid / RANGE == user && uid % RANGE >= 10000 && uid % RANGE <= 19999) ids.add(uid);
            } catch (NumberFormatException ignored) { /* heading */ }
        }
        if (!valid) throw new IllegalStateException("Formato de processos incompatível");
        return ids.stream().mapToInt(Integer::intValue).toArray();
    }

    static float clamp(float value, float lo, float hi) {
        return Math.max(lo, Math.min(hi, value));
    }

    // Android only reconsiders a refused foreground request some seconds later, so keep
    // trying: 1, 2, 4… up to 60 seconds. Paused by the system while the device sleeps.
    static long retryDelay(int failures) {
        return Math.min(60_000L, 1000L << Math.min(6, Math.max(0, failures)));
    }

    static boolean core(String pkg) {
        switch (pkg) {
            case "com.android.settings":
            case "com.android.systemui":
            case "com.android.phone":
            case "com.android.packageinstaller":
            case "com.google.android.packageinstaller":
            case "com.android.permissioncontroller":
            case "com.google.android.permissioncontroller":
            case "com.google.android.gms":
                return true;
            default: return false;
        }
    }

    private Policy() {}
}
