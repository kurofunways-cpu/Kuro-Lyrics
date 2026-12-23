package io.github.kurofunways.orbit;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.Toast;
import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

// Owned by the bubble, not by an individual panel. All reads and retries are
// serialized with the HUD's process and usage queries. UI cancellation is immediate.
final class StopMonitor {
    enum Result { STOPPED, ABSENT, PRESENT, FAILED }

    private final Context context;
    private final PackageManager pm;
    private final SharedPreferences prefs;
    private final UsageReader reader;
    private final Bridge bridge;
    private final ScheduledExecutorService worker;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ConcurrentHashMap<String, RestartRule> rules = new ConcurrentHashMap<>();
    private final AtomicLong generation = new AtomicLong();
    private boolean scheduled;

    StopMonitor(Context c, UsageReader reader, Bridge bridge, ScheduledExecutorService worker) {
        context = c;
        pm = c.getPackageManager();
        prefs = Startup.prefs(c);
        this.reader = reader;
        this.bridge = bridge;
        this.worker = worker;
    }

    int count() { return rules.size(); }
    String status(String pkg) {
        RestartRule rule = rules.get(pkg);
        if (rule == null) return null;
        int n = rule.attempts();
        return n == 0 ? "Monitorado" : "Monitorado · tentativas " + n + "/" + RestartRule.MAX_ATTEMPTS;
    }
    void release(String pkg) { rules.remove(pkg); }
    void clear() {
        generation.incrementAndGet();
        rules.clear();
    }

    private boolean enabled() {
        return !worker.isShutdown() && prefs.getBoolean("keepClosed", true)
                && Apps.hasUsage(context) && Bridge.granted();
    }

    private boolean eligible(ApplicationInfo info, int uid) {
        return info.uid == uid && Apps.restriction(info, context, Apps.protectedApps(context)) == null;
    }

    Result stop(IOrbit remote, Apps.Row row) {
        if (remote == null || !row.direct || !Bridge.granted()) return Result.FAILED;
        long version = generation.get();
        release(row.pkg);
        try {
            ApplicationInfo info = pm.getApplicationInfo(row.pkg, 0);
            if (!eligible(info, row.uid)) return Result.FAILED;
            long installed = pm.getPackageInfo(row.pkg, 0).lastUpdateTime;
            long now = System.currentTimeMillis();
            RestartRule rule = new RestartRule(row.pkg, row.uid, installed, now, SystemClock.elapsedRealtime());
            if (!remote.stopApp(row.pkg, row.uid, false)) return Result.FAILED;
            // force-stop is asynchronous on some devices. Check the actual UID
            // and package flag after giving Android time to detach processes.
            Thread.sleep(450);
            boolean present = Arrays.binarySearch(remote.processUids(), row.uid) >= 0;
            ApplicationInfo after = pm.getApplicationInfo(row.pkg, 0);
            if (after.uid != row.uid) return Result.FAILED;
            boolean stopped = (after.flags & ApplicationInfo.FLAG_STOPPED) != 0;
            if (!present || stopped) reader.stopped(row.pkg, now);
            if (enabled() && generation.get() == version && bridge.remote == remote) {
                rules.put(row.pkg, rule);
                if (generation.get() != version) rules.remove(row.pkg, rule);
                schedule(2500);
            }
            if (present) return rules.containsKey(row.pkg) ? Result.PRESENT : Result.FAILED;
            return stopped ? Result.STOPPED : Result.ABSENT;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Result.FAILED;
        } catch (Exception e) { return Result.FAILED; }
    }

    private void schedule(long ms) {
        if (scheduled || rules.isEmpty() || worker.isShutdown()) return;
        try {
            worker.schedule(this::check, ms, TimeUnit.MILLISECONDS);
            scheduled = true;
        } catch (java.util.concurrent.RejectedExecutionException ignored) { /* Bubble was turned off. */ }
    }

    private void check() {
        scheduled = false;
        if (rules.isEmpty()) return;
        IOrbit remote = bridge.remote;
        if (remote == null || !enabled()) { clear(); return; }
        try {
            // One process snapshot for the whole list, never a stop based on history alone.
            int[] uids = remote.processUids();
            long now = System.currentTimeMillis();
            Sessions sessions = reader.read(now);
            if (sessions == null) { clear(); return; }
            for (RestartRule rule : rules.values()) {
                boolean present = Arrays.binarySearch(uids, rule.uid) >= 0;
                RestartRule.Decision action = rule.observe(now, SystemClock.elapsedRealtime(),
                        sessions.get(rule.pkg), present);
                if (action == RestartRule.Decision.INSPECT) {
                    ProcessState state = Apps.state(remote, rule.uid);
                    action = rule.inspect(SystemClock.elapsedRealtime(), state);
                }
                switch (action) {
                    case RELEASE:
                        rules.remove(rule.pkg, rule);
                        break;
                    case LIMIT:
                        if (rules.remove(rule.pkg, rule)) notifyLimit(rule.pkg);
                        break;
                    case RETRY:
                        retry(rule, remote);
                        break;
                    default: break;
                }
            }
        } catch (Exception e) {
            // A lost connection is not proof of a restart.
            clear();
            return;
        }
        boolean confirming = false;
        for (RestartRule rule : rules.values()) confirming |= rule.checking(SystemClock.elapsedRealtime());
        schedule(confirming ? 2500 : 8000);
    }

    private void retry(RestartRule rule, IOrbit remote) {
        try {
            ApplicationInfo info = pm.getApplicationInfo(rule.pkg, 0);
            if (!eligible(info, rule.uid) || pm.getPackageInfo(rule.pkg, 0).lastUpdateTime != rule.installedVersion
                    || pm.getLaunchIntentForPackage(rule.pkg) == null) {
                rules.remove(rule.pkg, rule);
                return;
            }
            long now = System.currentTimeMillis();
            Sessions latest = reader.read(now);
            if (latest == null || rule.released(now, SystemClock.elapsedRealtime(), latest.get(rule.pkg))
                    || bridge.remote != remote || !enabled() || rules.get(rule.pkg) != rule) {
                rules.remove(rule.pkg, rule);
                return;
            }
            // The final state guard may refuse if the app changed since inspection.
            // Acknowledgement alone does not mean the process actually went away.
            if (remote.stopApp(rule.pkg, rule.uid, true)) {
                Thread.sleep(450);
                if (Arrays.binarySearch(remote.processUids(), rule.uid) < 0)
                    reader.stopped(rule.pkg, now);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            rules.remove(rule.pkg, rule);
        } catch (Exception e) { rules.remove(rule.pkg, rule); }
    }

    private void notifyLimit(String pkg) {
        try {
            String name = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
            ui.post(() -> {
                if (!worker.isShutdown()) Toast.makeText(context,
                        context.getString(R.string.restart_limit, name), Toast.LENGTH_LONG).show();
            });
        } catch (PackageManager.NameNotFoundException ignored) {}
    }
}
