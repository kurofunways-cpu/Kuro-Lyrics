package io.github.kurofunways.orbit;

import java.util.HashMap;
import java.util.Map;

// Only touched by the service's single worker. One foreground app at a time.
final class Sessions {
    static final long DAY = 86_400_000L;
    static final long INTERVAL = 20 * 60_000L;
    private static final long TRANSITION = 2_000L;

    static final class Entry {
        final String pkg;
        final long start;
        long last, end = -1;
        String activity;
        int notified;

        Entry(String name, long time) { pkg = name; start = last = time; }
        boolean active() { return end < 0; }
        long duration(long now) { return Math.max(0, (active() ? now : end) - start); }
    }

    private final Map<String, Entry> latest = new HashMap<>();
    private Entry current, paused;

    Entry get(String pkg) { return latest.get(pkg); }
    Entry current() { return current; }

    void resume(String pkg, String activity, long time) {
        if (pkg == null) return;
        if (current != null && !current.pkg.equals(pkg)) interrupt(time);
        if (current == null) {
            // Moving between screens in one app usually generates PAUSE then RESUME.
            if (paused != null && paused.pkg.equals(pkg) && time >= paused.end
                    && time - paused.end <= TRANSITION) {
                current = paused;
                current.end = -1;
            } else {
                current = new Entry(pkg, time);
            }
            latest.put(pkg, current);
            paused = null;
        }
        current.last = time;
        current.activity = activity;
    }

    void pause(String pkg, String activity, long time) {
        if (current == null || !current.pkg.equals(pkg) || time < current.last) return;
        if (activity != null && current.activity != null && !activity.equals(current.activity)) return;
        current.end = time;
        paused = current;
        current = null;
    }

    void interrupt(long time) {
        if (current != null) current.end = Math.max(current.start, time);
        current = paused = null;
    }

    void stopped(String pkg, long time) {
        if (current != null && current.pkg.equals(pkg) && current.last <= time) interrupt(time);
        if (paused != null && paused.pkg.equals(pkg)) paused = null;
    }

    void prune(long now) {
        latest.values().removeIf(e -> !e.active() && e.end <= now - DAY);
    }

    int reminder(long now) {
        if (current == null) return 0;
        long elapsed = current.duration(now);
        int step = (int) (elapsed / INTERVAL);
        if (step <= current.notified) return 0;
        current.notified = step;
        // Never announce an old milestone when access is first granted.
        return elapsed % INTERVAL < 30_000L ? step * 20 : 0;
    }

    static String durationText(long ms) {
        long seconds = Math.max(0, ms) / 1000;
        if (seconds < 60) return seconds + " s";
        long minutes = seconds / 60;
        if (minutes < 60) return minutes + " min";
        long hours = minutes / 60;
        return hours + " h" + (minutes % 60 == 0 ? "" : " " + (minutes % 60) + " min");
    }

    static String reminderText(String name, int minutes) {
        String time;
        if (minutes == 60) time = "1 hora";
        else if (minutes % 60 == 0) time = minutes / 60 + " horas";
        else if (minutes < 60) time = minutes + " minutos";
        else time = durationText(minutes * 60_000L);
        return "Você está usando " + name + " há " + time + ".";
    }
}
