package io.github.kurofunways.orbit;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;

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
        if (!Startup.prefs(this).getBoolean("enabled", false)) cancel(this);
        else if (!OrbitService.running) Startup.start(this);
        return false;
    }
    @Override public boolean onStopJob(JobParameters params) { return false; }
}
