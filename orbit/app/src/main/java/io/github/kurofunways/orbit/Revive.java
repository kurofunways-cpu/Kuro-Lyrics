package io.github.kurofunways.orbit;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.view.WindowManager;
import static android.view.WindowManager.LayoutParams.*;

// Some devices kill the process without restarting the service. While the bubble is
// meant to be on, check now and then and bring it back. Turning it off cancels this.
public final class Revive extends JobService {
    private static final int ID = 41;
    private static final long EVERY = 15 * 60_000L;

    static void schedule(Context c) {
        try {
            JobScheduler jobs = c.getSystemService(JobScheduler.class);
            if (jobs.getPendingJob(ID) == null)
                jobs.schedule(new JobInfo.Builder(ID, new ComponentName(c, Revive.class)).setPeriodic(EVERY).build());
        } catch (RuntimeException ignored) { /* The service itself still runs. */ }
    }

    static void cancel(Context c) {
        try { c.getSystemService(JobScheduler.class).cancel(ID); }
        catch (RuntimeException ignored) {}
    }

    @Override public boolean onStartJob(JobParameters params) {
        if (!Startup.prefs(this).getBoolean("enabled", false)) {
            cancel(this);
            return false;
        }
        if (OrbitService.running || !Settings.canDrawOverlays(this) || Startup.start(this)) return false;
        return startVisible(params);
    }

    // Android 15 refuses a background start unless a window of the app is already visible
    // over the others. Show one transparent pixel, ask again and remove it.
    private boolean startVisible(JobParameters params) {
        WindowManager wm = getSystemService(WindowManager.class);
        View pixel = new View(this);
        try {
            wm.addView(pixel, new WindowManager.LayoutParams(1, 1, TYPE_APPLICATION_OVERLAY,
                    FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCHABLE, PixelFormat.TRANSLUCENT));
        } catch (RuntimeException e) { return false; }
        Handler ui = new Handler(Looper.getMainLooper());
        ui.postDelayed(() -> Startup.start(this), 800);
        ui.postDelayed(() -> {
            try { wm.removeViewImmediate(pixel); } catch (RuntimeException ignored) {}
            jobFinished(params, false);
        }, 4000);
        return true;
    }
    @Override public boolean onStopJob(JobParameters params) { return false; }
}
