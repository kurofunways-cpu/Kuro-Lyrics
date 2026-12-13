package dev.test.orbitfixture;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

// This separate CI-only app lets the test restart a process without opening an activity.
public final class ReturnService extends Service {
    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel("test", "Teste", NotificationManager.IMPORTANCE_LOW));
        startForeground(1, new Notification.Builder(this, "test")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Teste de retorno do Orbit").build());
    }

    @Override public int onStartCommand(Intent intent, int flags, int id) { return START_NOT_STICKY; }
}
