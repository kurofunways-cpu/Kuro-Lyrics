package io.github.kurofunways.orbit;

import android.app.*;
import android.content.*;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import static android.view.WindowManager.LayoutParams.*;
import static io.github.kurofunways.orbit.Ui.*;

public final class OrbitService extends Service {
    static volatile boolean running;
    private static final String STOP = "io.github.kurofunways.orbit.STOP";
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Point screen = new Point();
    private WindowManager wm;
    private SharedPreferences prefs;
    private Ui u;
    private Bridge bridge;
    private ImageView bubble;
    private WindowManager.LayoutParams position;
    private Panel panel;
    private boolean right;
    private float fraction;
    private int size;
    private boolean watching;
    private final AppOpsManager.OnOpChangedListener overlay = (op, pkg) ->
            ui.post(() -> { if (!Settings.canDrawOverlays(this)) disable(); });
    private final BroadcastReceiver screenOff = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { collapse(); }
    };

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        wm = getSystemService(WindowManager.class);
        u = new Ui(this);
        prefs = Startup.prefs(this);
        bridge = new Bridge(this, () -> { if (panel != null) panel.refresh(); });
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenOff, filter, RECEIVER_NOT_EXPORTED);
        else registerReceiver(screenOff, filter);
    }

    private Notification notification() {
        String channel = "bubble";
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(channel, "Bolha flutuante",
                NotificationManager.IMPORTANCE_LOW));
        PendingIntent settings = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, OrbitService.class)
                .setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, channel).setSmallIcon(R.drawable.status)
                .setContentTitle("Bolha ativa").setContentText("Toque para configurar o Kuro Orbit")
                .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(settings)
                .addAction(new Notification.Action.Builder((android.graphics.drawable.Icon) null,
                        "Desativar", stop).build()).build();
    }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        if ((intent != null && STOP.equals(intent.getAction())) || !Settings.canDrawOverlays(this)
                || (intent == null && !prefs.getBoolean("enabled", false))) {
            disable();
            return START_NOT_STICKY;
        }
        try {
            startForeground(29, notification());
            if (bubble == null) {
                makeBubble();
                getSystemService(AppOpsManager.class).startWatchingMode(
                        AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, getPackageName(), overlay);
                watching = true;
            }
            running = true;
            prefs.edit().putBoolean("enabled", true).putBoolean("running", true).apply();
            return START_STICKY;
        } catch (RuntimeException e) {
            Toast.makeText(this, "O Android não permitiu exibir a bolha.", Toast.LENGTH_LONG).show();
            disable();
            return START_NOT_STICKY;
        }
    }

    private void disable() {
        prefs.edit().putBoolean("enabled", false).apply();
        stopSelf();
    }

    // Drag invokes performClick() for taps. Coordinates are physical screen pixels.
    @android.annotation.SuppressLint({"ClickableViewAccessibility", "RtlHardcoded"})
    private void makeBubble() {
        size = u.dp(54);
        right = prefs.getBoolean("right", true);
        fraction = prefs.getFloat("height", .4f);
        bubble = new ImageView(this);
        bubble.setContentDescription("Abrir painel do Kuro Orbit");
        bubble.setImageResource(R.drawable.orbit);
        bubble.setBackground(u.shape(0xff191c32, 40));
        bubble.setElevation(u.dp(7));
        bubble.setAlpha(.94f);
        bubble.setOnClickListener(v -> expand());
        bubble.setOnTouchListener(new Drag());
        position = new WindowManager.LayoutParams(size, size, TYPE_APPLICATION_OVERLAY,
                FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT);
        position.gravity = Gravity.TOP | Gravity.LEFT;
        position.setTitle("Kuro Orbit");
        place();
        wm.addView(bubble, position);
    }

    private int travel() { return Math.max(1, screen.y - size - u.dp(36)); }
    private void place() {
        wm.getDefaultDisplay().getSize(screen);
        position.x = right ? Math.max(0, screen.x - size - u.dp(4)) : u.dp(4);
        position.y = u.dp(12) + Math.round(fraction * travel());
        if (bubble.isAttachedToWindow()) updatePosition();
    }
    private void updatePosition() {
        try { wm.updateViewLayout(bubble, position); }
        catch (RuntimeException e) { disable(); }
    }

    private final class Drag implements View.OnTouchListener {
        private float startX, startY;
        private int x, y;
        private boolean moved;
        private final int slop = ViewConfiguration.get(OrbitService.this).getScaledTouchSlop();

        @Override public boolean onTouch(View v, MotionEvent e) {
            float dx = e.getRawX() - startX, dy = e.getRawY() - startY;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    startX = e.getRawX(); startY = e.getRawY();
                    x = position.x; y = position.y;
                    moved = false;
                    v.setAlpha(1f);
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (Math.hypot(dx, dy) > slop) moved = true;
                    if (moved) {
                        position.x = (int) Policy.clamp(x + dx, 0, screen.x - size);
                        position.y = (int) Policy.clamp(y + dy, u.dp(12), u.dp(12) + travel());
                        updatePosition();
                    }
                    break;
                case MotionEvent.ACTION_UP:
                    v.setAlpha(.94f);
                    if (!moved) v.performClick();
                    else {
                        right = position.x + size / 2 >= screen.x / 2;
                        fraction = Policy.clamp((position.y - u.dp(12)) / (float) travel(), 0, 1);
                        prefs.edit().putBoolean("right", right).putFloat("height", fraction).apply();
                        place();
                    }
                    break;
                case MotionEvent.ACTION_CANCEL:
                    v.setAlpha(.94f);
                    place();
                    break;
            }
            return true;
        }
    }

    private void expand() {
        if (panel != null || getSystemService(KeyguardManager.class).isKeyguardLocked()) return;
        try {
            bridge.connect();
            panel = new Panel(this, u, screen, bridge, worker, this::collapse);
            WindowManager.LayoutParams p = new WindowManager.LayoutParams(FILL, FILL,
                    TYPE_APPLICATION_OVERLAY, (BuildConfig.DEBUG ? 0 : FLAG_SECURE) | FLAG_ALT_FOCUSABLE_IM, PixelFormat.TRANSLUCENT);
            p.gravity = Gravity.CENTER;
            p.setTitle("Painel Kuro Orbit");
            wm.addView(panel, p);
            bubble.setVisibility(View.GONE);
            panel.refresh();
        } catch (RuntimeException e) {
            collapse();
            Toast.makeText(this, "Não foi possível abrir o painel.", Toast.LENGTH_SHORT).show();
        }
    }

    private void remove(View view) {
        if (view == null) return;
        try { wm.removeViewImmediate(view); } catch (IllegalArgumentException ignored) {}
    }
    private void collapse() {
        if (panel == null) return;
        panel.close();
        remove(panel);
        panel = null;
        if (bubble != null) bubble.setVisibility(View.VISIBLE);
    }
    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        collapse();
        if (bubble != null) place();
    }
    @Override public void onDestroy() {
        running = false;
        prefs.edit().putBoolean("running", false).apply();
        collapse();
        remove(bubble);
        bridge.close();
        worker.shutdownNow();
        if (watching) getSystemService(AppOpsManager.class).stopWatchingMode(overlay);
        unregisterReceiver(screenOff);
        ui.removeCallbacksAndMessages(null);
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }
}
