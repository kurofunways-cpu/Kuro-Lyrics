package io.github.kurofunways.orbit;

import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.SystemClock;
import java.util.HashSet;
import java.util.Set;

// Panel and bubble share the same cursor. Never write usage events to disk.
final class UsageReader {
    private final Context context;
    private final Set<String> homes = new HashSet<>();
    private Sessions sessions = new Sessions();
    private long until, lastEvent, lastElapsed;
    private String checkedPackage, label;

    UsageReader(Context c) {
        context = c;
        Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        for (ResolveInfo r : c.getPackageManager().queryIntentActivities(intent, 0))
            homes.add(r.activityInfo.packageName);
    }

    private void clear() {
        until = lastEvent = lastElapsed = 0;
        checkedPackage = label = null;
        sessions = new Sessions();
    }

    Sessions read(long now) {
        if (!Apps.hasUsage(context)) {
            clear();
            return null;
        }
        long elapsed = SystemClock.elapsedRealtime();
        if (until != 0 && (now + 1 < until || now - until > Sessions.DAY
                || Math.abs((now + 1 - until) - (elapsed - lastElapsed)) > 5000)) clear();
        try {
            // A short overlap catches events the system published slightly late.
            long begin = until == 0 ? now - Sessions.DAY : Math.max(0, until - 5000);
            UsageEvents events = context.getSystemService(UsageStatsManager.class).queryEvents(begin, now + 1);
            if (events == null) return null;
            long previous = lastEvent;
            UsageEvents.Event e = new UsageEvents.Event();
            while (events.getNextEvent(e)) {
                long time = e.getTimeStamp();
                if (time <= previous || time > now) continue;
                switch (e.getEventType()) {
                    case UsageEvents.Event.MOVE_TO_FOREGROUND:
                        sessions.resume(e.getPackageName(), e.getClassName(), time);
                        break;
                    case UsageEvents.Event.MOVE_TO_BACKGROUND:
                        sessions.pause(e.getPackageName(), e.getClassName(), time);
                        break;
                    case UsageEvents.Event.SCREEN_NON_INTERACTIVE:
                    case UsageEvents.Event.KEYGUARD_SHOWN:
                    case UsageEvents.Event.DEVICE_SHUTDOWN:
                    case UsageEvents.Event.DEVICE_STARTUP:
                        sessions.interrupt(time);
                        break;
                    default: continue;
                }
                lastEvent = time;
            }
            until = now + 1;
            lastElapsed = elapsed;
            sessions.prune(now);
            return sessions;
        } catch (RuntimeException e) {
            clear();
            return null;
        }
    }

    void stopped(String pkg, long time) {
        sessions.stopped(pkg, time);
    }

    void screenOff(long time) {
        sessions.interrupt(time);
        lastEvent = Math.max(time, lastEvent);
    }

    static final class Display {
        final long start;
        final String message;
        Display(long start, String message) { this.start = start; this.message = message; }
    }

    Display display(long now, boolean reminders) {
        Sessions history = read(now);
        Sessions.Entry app = history == null ? null : history.current();
        if (app == null || app.pkg.equals(context.getPackageName()) || app.pkg.equals(Policy.MANAGER)
                || homes.contains(app.pkg)) return null;
        if (!app.pkg.equals(checkedPackage)) {
            PackageManager pm = context.getPackageManager();
            checkedPackage = app.pkg;
            label = null;
            try {
                if (pm.getLaunchIntentForPackage(app.pkg) != null)
                    label = pm.getApplicationLabel(pm.getApplicationInfo(app.pkg, 0)).toString();
            } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {}
        }
        if (label == null) return null;
        int minutes = history.reminder(now);
        return new Display(app.start, reminders && minutes > 0 ? Sessions.reminderText(label, minutes) : null);
    }
}
