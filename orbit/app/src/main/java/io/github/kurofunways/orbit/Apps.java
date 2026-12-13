package io.github.kurofunways.orbit;

import android.app.AppOpsManager;
import android.app.admin.DevicePolicyManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.os.Process;
import android.provider.Settings;
import android.telecom.TelecomManager;
import java.text.Collator;
import java.util.*;

final class Apps {
    static boolean hasUsage(Context c) {
        try {
            AppOpsManager manager = c.getSystemService(AppOpsManager.class);
            return manager.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(), c.getPackageName()) == AppOpsManager.MODE_ALLOWED;
        } catch (RuntimeException e) { return false; }
    }

    static final class Row {
        final String pkg, name, subtitle;
        final Drawable icon;
        final int uid;
        final boolean direct;
        final long last;

        Row(ApplicationInfo info, PackageManager pm, boolean live, boolean direct, long last, long now) {
            pkg = info.packageName;
            name = info.loadLabel(pm).toString().replace('\n', ' ').trim();
            icon = info.loadIcon(pm);
            uid = info.uid;
            this.direct = direct;
            this.last = last;
            subtitle = !live ? Policy.relative(last, now)
                    : !direct ? "Protegido" : last > 0 ? Policy.relative(last, now) : "Na memória";
        }
    }

    final List<Row> rows = new ArrayList<>();
    boolean live, error, usage;

    static Set<String> protectedApps(Context c) {
        Set<String> result = new HashSet<>();
        result.add(c.getPackageName());
        result.add(Policy.MANAGER);
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        for (ResolveInfo r : c.getPackageManager().queryIntentActivities(home, 0))
            result.add(r.activityInfo.packageName);
        String input = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
        if (input != null) result.add(input.split("/")[0]);
        String accessibility = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (accessibility != null)
            for (String id : accessibility.split(":")) result.add(id.split("/")[0]);
        TelecomManager phone = c.getSystemService(TelecomManager.class);
        if (phone != null) result.add(phone.getDefaultDialerPackage());
        DevicePolicyManager policy = c.getSystemService(DevicePolicyManager.class);
        List<ComponentName> admins = policy == null ? null : policy.getActiveAdmins();
        if (admins != null) for (ComponentName admin : admins) result.add(admin.getPackageName());
        return result;
    }

    static boolean allowed(ApplicationInfo info, Context c, Set<String> protectedApps) {
        return info.enabled && (info.flags & (ApplicationInfo.FLAG_SYSTEM
                | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP | ApplicationInfo.FLAG_PERSISTENT)) == 0
                && Policy.target(info.packageName, info.uid, Process.myUid(), c.getPackageName())
                && !protectedApps.contains(info.packageName);
    }

    static boolean stop(Context c, IOrbit remote, Row row) {
        if (remote == null || !row.direct || !Bridge.granted()) return false;
        try {
            ApplicationInfo info = c.getPackageManager().getApplicationInfo(row.pkg, 0);
            return info.uid == row.uid && allowed(info, c, protectedApps(c))
                    && remote.stopApp(row.pkg, row.uid);
        } catch (Exception e) { return false; }
    }

    static Apps load(Context c, IOrbit remote) {
        Apps result = new Apps();
        long now = System.currentTimeMillis();
        int[] uids = null;
        if (remote != null && Bridge.granted()) {
            try {
                uids = remote.processUids();
                result.live = uids != null;
            } catch (Exception e) { result.error = true; }
        }
        Map<String, Long> last = new HashMap<>();
        result.usage = hasUsage(c);
        if (result.usage) {
            try {
                UsageEvents events = c.getSystemService(UsageStatsManager.class)
                        .queryEvents(now - 86400000L, now + 1);
                UsageEvents.Event e = new UsageEvents.Event();
                while (events != null && events.getNextEvent(e)) {
                    if (e.getEventType() == UsageEvents.Event.MOVE_TO_FOREGROUND)
                        last.merge(e.getPackageName(), e.getTimeStamp(), Math::max);
                }
            } catch (RuntimeException ignored) { result.usage = false; }
        }
        if (!result.live && !result.usage) return result;
        PackageManager pm = c.getPackageManager();
        Set<String> seen = new HashSet<>();
        Set<String> protect = protectedApps(c);
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo ri : pm.queryIntentActivities(launcher, 0)) {
            ApplicationInfo app = ri.activityInfo.applicationInfo;
            String name = app.packageName;
            if (!seen.add(name) || name.equals(c.getPackageName()) || name.equals(Policy.MANAGER)) continue;
            long time = last.getOrDefault(name, 0L);
            if (result.live ? Arrays.binarySearch(uids, app.uid) < 0 : time == 0) continue;
            try {
                result.rows.add(new Row(app, pm, result.live, result.live && allowed(app, c, protect), time, now));
            } catch (RuntimeException ignored) { /* app removed during scan */ }
        }
        Collator order = Collator.getInstance(new Locale("pt", "BR"));
        result.rows.sort(Comparator.comparing((Row r) -> !r.direct)
                .thenComparing(Comparator.comparingLong((Row r) -> r.last).reversed())
                .thenComparing(r -> r.name, order));
        return result;
    }
}
