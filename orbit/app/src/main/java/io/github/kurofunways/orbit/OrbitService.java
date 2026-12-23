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
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Executors;
import static android.view.WindowManager.LayoutParams.*;
import static io.github.kurofunways.orbit.Ui.*;

public final class OrbitService extends Service {
    static volatile boolean running;
    private static final String STOP = "io.github.kurofunways.orbit.STOP";
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
    private final Point screen = new Point();
    private WindowManager wm;
    private SharedPreferences prefs;
    private Ui u;
    private Bridge bridge;
    private FrameLayout bubble;
    private Chronometer clock;
    private UsageReader reader;
    private StopMonitor monitor;
    private long clockStart;
    private int generation;
    private boolean reading;
    private final Runnable tick = this::pollTime;
    private final SharedPreferences.OnSharedPreferenceChangeListener options = (p, key) -> {
        if ("clock".equals(key) || "reminders".equals(key)) restartClock();
        if ("keepClosed".equals(key) && !p.getBoolean("keepClosed", true)) monitor.clear();
    };
    private WindowManager.LayoutParams position;
    private Panel panel;
    private boolean right;
    private float fraction;
    private int size;
    private boolean watching, foreground, paused;
    private int failures;
    private final Runnable check = this::health;
    // A missing permission pauses the bubble. Only the user turns it off.
    private final AppOpsManager.OnOpChangedListener overlay = (op, pkg) -> ui.post(this::recheck);
    private final BroadcastReceiver screenEvents = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent intent) {
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                collapse();
                generation++;
                ui.removeCallbacks(tick);
                clearClock();
                long now = System.currentTimeMillis();
                worker.execute(() -> reader.screenOff(now));
            } else {
                recheck();
                restartClock();
            }
        }
    };

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        wm = getSystemService(WindowManager.class);
        u = new Ui(this);
        prefs = Startup.prefs(this);
        bridge = new Bridge(this, () -> {
            if (bridge.remote == null) monitor.clear();
            if (panel != null) panel.refresh();
        });
        reader = new UsageReader(this);
        monitor = new StopMonitor(this, reader, bridge, worker);
        prefs.registerOnSharedPreferenceChangeListener(options);
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenEvents, filter, RECEIVER_NOT_EXPORTED);
        else registerReceiver(screenEvents, filter);
        try {
            getSystemService(AppOpsManager.class).startWatchingMode(
                    AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, getPackageName(), overlay);
            watching = true;
        } catch (RuntimeException ignored) { /* health() also checks the permission. */ }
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
                .setContentTitle(paused ? "Bolha em pausa" : "Bolha ativa")
                .setContentText(paused ? "Permita Sobre outros apps para ela voltar"
                        : "Toque para configurar o Kuro Orbit")
                .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(settings)
                .addAction(new Notification.Action.Builder((android.graphics.drawable.Icon) null,
                        "Desativar", stop).build()).build();
    }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        if (intent != null && STOP.equals(intent.getAction())) {
            prefs.edit().putBoolean("enabled", false).apply();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent == null && !prefs.getBoolean("enabled", false)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        running = true;
        prefs.edit().putBoolean("enabled", true).putBoolean("running", true).apply();
        Revive.schedule(this);
        // A start request must be answered with startForeground(), even on a repeated start.
        foreground = false;
        recheck();
        restartClock();
        return START_STICKY;
    }

    private void recheck() {
        failures = 0;
        health();
    }

    // Puts back whatever is missing: the bubble, the foreground state or both. The bubble
    // goes first because Android 15 only accepts a background request with it visible.
    // A refusal can be temporary, so it never turns the bubble off.
    private void health() {
        ui.removeCallbacks(check);
        if (!running) return;
        boolean allowed = Settings.canDrawOverlays(this);
        if (!allowed) hideBubble();
        else if (bubble == null) {
            try { makeBubble(); }
            catch (RuntimeException e) { hideBubble(); }
        }
        if (!foreground || paused == allowed) {
            paused = !allowed;
            try {
                startForeground(29, notification());
                foreground = true;
            } catch (RuntimeException e) { foreground = false; }
        }
        if (foreground && bubble != null) failures = 0;
        else ui.postDelayed(check, Policy.retryDelay(failures++));
    }

    private void hideBubble() {
        collapse();
        clearClock();
        remove(bubble);
        bubble = null;
        clock = null;
    }

    // Drag invokes performClick() for taps. Coordinates are physical screen pixels.
    @android.annotation.SuppressLint({"ClickableViewAccessibility", "RtlHardcoded"})
    private void makeBubble() {
        size = u.dp(54);
        right = prefs.getBoolean("right", true);
        fraction = prefs.getFloat("height", .4f);
        bubble = new FrameLayout(this);
        bubble.setContentDescription("Abrir painel do Kuro Orbit");
        ImageView symbol = new ImageView(this);
        symbol.setImageResource(R.drawable.orbit);
        bubble.addView(symbol, FILL, FILL);
        clock = new Chronometer(this);
        clock.setTextColor(MINT);
        clock.setIncludeFontPadding(false);
        clock.setGravity(Gravity.CENTER);
        clock.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        clock.setAutoSizeTextTypeUniformWithConfiguration(8, 12, 1, android.util.TypedValue.COMPLEX_UNIT_DIP);
        clock.setBackground(u.shape(0xfa121523, 12));
        u.pad(clock, 2, 0);
        clock.setVisibility(View.GONE);
        bubble.addView(clock, new FrameLayout.LayoutParams(FILL, u.dp(18), Gravity.BOTTOM));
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

    private void clearClock() {
        clockStart = 0;
        if (clock == null) return;
        clock.stop();
        clock.setVisibility(View.GONE);
    }

    private boolean unlocked() {
        return getSystemService(PowerManager.class).isInteractive()
                && !getSystemService(KeyguardManager.class).isKeyguardLocked();
    }

    private void restartClock() {
        generation++;
        ui.removeCallbacks(tick);
        clearClock();
        if (running) ui.post(tick);
    }

    private void pollTime() {
        if (!running || !unlocked()) return;
        boolean visible = prefs.getBoolean("clock", true);
        boolean alerts = prefs.getBoolean("reminders", true);
        if (!visible && !alerts) return;
        if (reading) {
            ui.postDelayed(tick, 500);
            return;
        }
        reading = true;
        int version = generation;
        worker.execute(() -> {
            UsageReader.Display display = measure(alerts);
            ui.post(() -> {
                reading = false;
                if (!running || version != generation || !unlocked()) return;
                if (display == null || !visible || clock == null) clearClock();
                else if (clockStart != display.start) {
                    clockStart = display.start;
                    clock.setBase(SystemClock.elapsedRealtime() -
                            Math.max(0, System.currentTimeMillis() - clockStart));
                    clock.setVisibility(View.VISIBLE);
                    clock.start();
                }
                if (display != null && display.message != null)
                    Toast.makeText(this, display.message, Toast.LENGTH_LONG).show();
                ui.postDelayed(tick, 2500);
            });
        });
    }

    // One failed reading must not stop the clock for good.
    private UsageReader.Display measure(boolean alerts) {
        try { return reader.display(System.currentTimeMillis(), alerts); }
        catch (RuntimeException e) { return null; }
    }

    private int travel() { return Math.max(1, screen.y - size - u.dp(36)); }
    private void place() {
        wm.getDefaultDisplay().getSize(screen);
        position.x = right ? Math.max(0, screen.x - size - u.dp(4)) : u.dp(4);
        position.y = u.dp(12) + Math.round(fraction * travel());
        if (bubble.isAttachedToWindow()) updatePosition();
    }
    private void updatePosition() {
        if (bubble == null) return;
        try { wm.updateViewLayout(bubble, position); }
        catch (RuntimeException e) {
            hideBubble();
            ui.post(check);
        }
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
        if (panel != null || bubble == null || getSystemService(KeyguardManager.class).isKeyguardLocked()) return;
        try {
            bridge.connect();
            panel = new Panel(this, u, screen, bridge, reader, monitor, worker, this::collapse);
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
        try { wm.removeViewImmediate(view); } catch (RuntimeException ignored) {}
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
        generation++;
        if (!prefs.getBoolean("enabled", false)) Revive.cancel(this);
        prefs.unregisterOnSharedPreferenceChangeListener(options);
        clearClock();
        prefs.edit().putBoolean("running", false).apply();
        collapse();
        remove(bubble);
        monitor.clear();
        worker.shutdownNow();
        bridge.close();
        if (watching) getSystemService(AppOpsManager.class).stopWatchingMode(overlay);
        unregisterReceiver(screenEvents);
        ui.removeCallbacksAndMessages(null);
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }
}
