package io.github.kurofunways.orbit;

import android.app.AppOpsManager;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.os.Process;
import android.os.SystemClock;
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
        final String pkg, name, subtitle, reason;
        final Drawable icon;
        final int uid;
        final boolean direct;
        final long last, activeSince;
        ProcessState state = ProcessState.OTHER;

        Row(ApplicationInfo info, PackageManager pm, boolean live, String block, Sessions.Entry session, long now) {
            pkg = info.packageName;
            name = info.loadLabel(pm).toString().replace('\n', ' ').trim();
            icon = info.loadIcon(pm);
            uid = info.uid;
            direct = live && block == null;
            reason = live ? block : null;
            last = session == null ? 0 : session.last;
            boolean stopped = !live && (info.flags & ApplicationInfo.FLAG_STOPPED) != 0;
            activeSince = !stopped && session != null && session.active() ? session.start : 0;
            subtitle = stopped ? "Parado · só no histórico" : session == null ? ""
                    : activeSince != 0 ? "Em uso" : "Última sessão · " + Sessions.durationText(session.duration(now));
        }
    }

    final List<Row> rows = new ArrayList<>();
    boolean live, error, usage;

    static Map<String, String> protectedApps(Context c) {
        Map<String, String> result = new HashMap<>();
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        for (ResolveInfo r : c.getPackageManager().queryIntentActivities(home, 0))
            result.put(r.activityInfo.packageName, "Tela inicial");
        String input = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
        if (input != null) result.put(input.split("/")[0], "Teclado ativo");
        String accessibility = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (accessibility != null)
            for (String id : accessibility.split(":")) result.put(id.split("/")[0], "Acessibilidade ativa");
        TelecomManager phone = c.getSystemService(TelecomManager.class);
        if (phone != null) result.put(phone.getDefaultDialerPackage(), "Telefone padrão");
        DevicePolicyManager policy = c.getSystemService(DevicePolicyManager.class);
        List<ComponentName> admins = policy == null ? null : policy.getActiveAdmins();
        if (admins != null) for (ComponentName admin : admins) result.put(admin.getPackageName(), "Administrador ativo");
        return result;
    }

    // A preinstalled app with a launcher and its own ordinary UID can be
    // stopped like any other app. Check active roles again at tap time.
    static String restriction(ApplicationInfo info, Context c, Map<String, String> protectedApps) {
        String name = info.packageName;
        if (protectedApps.containsKey(name)) return protectedApps.get(name);
        if (!info.enabled || (info.flags & ApplicationInfo.FLAG_PERSISTENT) != 0
                || !Policy.target(name, info.uid, Process.myUid(), c.getPackageName()))
            return "Componente do sistema";
        String[] owners = c.getPackageManager().getPackagesForUid(info.uid);
        if (owners != null && owners.length > 1) return "Processo compartilhado";
        return null;
    }

    static ProcessState state(IOrbit remote, int uid) {
        try { return ProcessState.valueOf(remote.processState(uid)); }
        catch (Exception unavailable) { return ProcessState.UNKNOWN; }
    }

    static Apps load(Context c, IOrbit remote, UsageReader reader, int first, int visible) {
        Apps result = new Apps();
        int[] uids = null;
        if (remote != null && Bridge.granted()) {
            try {
                uids = remote.processUids();
                result.live = uids != null;
            } catch (Exception e) { result.error = true; }
        }
        long now = System.currentTimeMillis();
        Sessions history = reader.read(now);
        result.usage = history != null;
        if (!result.live && !result.usage) return result;
        PackageManager pm = c.getPackageManager();
        Set<String> seen = new HashSet<>();
        Map<String, String> protect = result.live ? protectedApps(c) : Collections.emptyMap();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo ri : pm.queryIntentActivities(launcher, 0)) {
            ApplicationInfo app = ri.activityInfo.applicationInfo;
            String name = app.packageName;
            if (!seen.add(name) || name.equals(c.getPackageName()) || name.equals(Policy.MANAGER)) continue;
            Sessions.Entry session = history == null ? null : history.get(name);
            if (result.live ? Arrays.binarySearch(uids, app.uid) < 0 : session == null) continue;
            try {
                String block = result.live ? restriction(app, c, protect) : null;
                result.rows.add(new Row(app, pm, result.live, block, session, now));
            } catch (RuntimeException ignored) { /* app removed during scan */ }
        }
        Collator order = Collator.getInstance(new Locale("pt", "BR"));
        result.rows.sort(Comparator.comparing((Row r) -> r.activeSince == 0)
                .thenComparing(r -> !r.direct)
                .thenComparing(Comparator.comparingLong((Row r) -> r.last).reversed())
                .thenComparing(r -> r.name, order));
        // Only query states for the visible part of the list. Never make a slow
        // device run a package-by-package scan before showing the panel.
        if (result.live) {
            long deadline = SystemClock.elapsedRealtime() + 700;
            int end = Math.min(result.rows.size(), first + Math.max(8, visible + 1));
            for (int i = first; i < end && SystemClock.elapsedRealtime() < deadline; i++) {
                Row row = result.rows.get(i);
                row.state = state(remote, row.uid);
            }
        }
        return result;
    }
}
