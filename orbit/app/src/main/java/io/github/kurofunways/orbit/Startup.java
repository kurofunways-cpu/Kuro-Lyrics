package io.github.kurofunways.orbit;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.provider.Settings;

public final class Startup extends BroadcastReceiver {
    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("orbit", Context.MODE_PRIVATE);
    }

    static boolean start(Context c) {
        if (!Settings.canDrawOverlays(c)) return false;
        Intent service = new Intent(c, OrbitService.class);
        try {
            c.startForegroundService(service);
            return true;
        } catch (RuntimeException refused) {
            // Android 12+ can refuse this from the background. The service shows the
            // bubble first and asks for the foreground again once it is visible.
            try { return c.startService(service) != null; }
            catch (RuntimeException e) { return false; }
        }
    }

    @Override public void onReceive(Context c, Intent i) {
        boolean reboot = Intent.ACTION_BOOT_COMPLETED.equals(i.getAction());
        if (!reboot && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(i.getAction())) return;
        SharedPreferences p = prefs(c);
        if (!p.getBoolean("enabled", false)) return;
        if (reboot && !p.getBoolean("boot", true)) {
            p.edit().putBoolean("enabled", false).apply();
            return;
        }
        Revive.schedule(c);
        start(c);
    }
}
