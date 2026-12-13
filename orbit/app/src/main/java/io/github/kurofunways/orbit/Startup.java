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
        try {
            c.startForegroundService(new Intent(c, OrbitService.class));
            return true;
        } catch (RuntimeException e) { return false; }
    }

    @Override public void onReceive(Context c, Intent i) {
        boolean reboot = Intent.ACTION_BOOT_COMPLETED.equals(i.getAction());
        if (!reboot && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(i.getAction())) return;
        SharedPreferences p = prefs(c);
        if (p.getBoolean("enabled", false) && (!reboot || p.getBoolean("boot", true))) start(c);
    }
}
