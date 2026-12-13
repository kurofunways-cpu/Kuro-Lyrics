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
    private static OrbitService instance;
    static String audioStatus = "Nenhuma alteração solicitada.";
    // Main-thread-only session selections; not persisted across restarts.
    static final java.util.Map<String, android.media.AudioDeviceInfo> audioChoices = new java.util.HashMap<>();
    private final android.media.AudioDeviceCallback audioDevices = new android.media.AudioDeviceCallback() {
        @Override public void onAudioDevicesRemoved(android.media.AudioDeviceInfo[] removed) {
            for (android.media.AudioDeviceInfo d : removed) {
                if (d.isSink() && audioRequested) {
                    submitAudio(null, null, null, null, null, null);
                    break;
                }
            }
        }
    };
    private boolean audioRequested, audioBusy, audioWatching, resetPending;

    // Called on the main thread. Keep policy alive with the bubble's existing
    // Shizuku process; a process death also removes its binder-owned policy.
    static void submitAudio(String[] packages, int[] uids, int[] ids, int[] types,
            String[] addresses, java.util.function.Consumer<String> done) {
        OrbitService current = instance;
        if (current == null || !running || !Bridge.granted()) {
            if (done != null) done.accept("Ative a bolha e autorize o Shizuku primeiro.");
            return;
        }
        current.bridge.connect();
        IOrbit remote = current.bridge.remote;
        if (remote == null) {
            if (done != null) done.accept("Conexão Shizuku iniciada. Tente novamente.");
            return;
        }
        if (current.audioBusy) {
            if (packages == null && done == null) current.resetPending = true;
            else if (done != null) done.accept("Uma operação de áudio já está em andamento.");
            return;
        }
        current.audioBusy = true;
        if (packages != null) current.audioRequested = true;
        current.worker.execute(() -> {
            String result;
            boolean cleared = false;
            try {
                if (packages == null) {
                    cleared = remote.clearAudioRoutes();
                    result = cleared ? "Política removida; saída padrão do Android."
                            : "Falha ao restaurar; desative a bolha.";
                } else result = remote.applyAudioRoutes(packages, uids, ids, types, addresses);
            } catch (Exception e) {
                result = "Falha no serviço de áudio. Desative a bolha se necessário.";
            }
            final String message = result;
            final boolean reset = cleared;
            current.ui.post(() -> {
                if (instance != current || !running) return;
                current.audioBusy = false;
                if (reset) {
                    current.audioRequested = false;
                    audioChoices.clear();
                }
                audioStatus = current.bridge.remote == remote ? message : "Shizuku desconectado; sessão encerrada.";
                if (done != null) done.accept(audioStatus);
                if (current.resetPending) {
                    current.resetPending = false;
                    submitAudio(null, null, null, null, null, null);
                }
            });
        });
    }
    static void verifyAudio(java.util.function.Consumer<String> done) {
        OrbitService current = instance;
        if (current == null || !running || !Bridge.granted()) {
            done.accept("Ative a bolha e autorize o Shizuku.");
            return;
        }
        current.bridge.connect();
        IOrbit remote = current.bridge.remote;
        if (remote == null || current.audioBusy) {
            done.accept("Serviço ocupado ou conectando. Tente novamente.");
            return;
        }
        current.worker.execute(() -> {
            String result;
            try { result = remote.verifyAudioRoutes(); }
            catch (Exception e) { result = "Verificação indisponível."; }
            final String message = result;
            current.ui.post(() -> done.accept(instance == current && current.bridge.remote == remote
                    ? message : "Sessão encerrada."));
        });
    }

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
    private boolean watching;
    private final AppOpsManager.OnOpChangedListener overlay = (op, pkg) ->
            ui.post(() -> { if (!Settings.canDrawOverlays(this)) disable(); });
    private final BroadcastReceiver screenEvents = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent intent) {
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                collapse();
                generation++;
                ui.removeCallbacks(tick);
                clearClock();
                long now = System.currentTimeMillis();
                worker.execute(() -> reader.screenOff(now));
            } else restartClock();
        }
    };

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        wm = getSystemService(WindowManager.class);
        u = new Ui(this);
        prefs = Startup.prefs(this);
        bridge = new Bridge(this, () -> {
            if (bridge.remote == null) {
                monitor.clear();
                audioRequested = false;
                audioChoices.clear();
                audioStatus = "Shizuku desconectado; sessão encerrada.";
            }
            if (panel != null) panel.refresh();
        });
        reader = new UsageReader(this);
        monitor = new StopMonitor(this, reader, bridge, worker);
        instance = this;
        audioChoices.clear();
        audioStatus = "Nenhuma alteração solicitada.";
        try {
            android.media.AudioManager audio = getSystemService(android.media.AudioManager.class);
            if (audio != null) {
                audio.registerAudioDeviceCallback(audioDevices, ui);
                audioWatching = true;
            }
        } catch (RuntimeException ignored) { /* device probe optional */ }
        prefs.registerOnSharedPreferenceChangeListener(options);
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenEvents, filter, RECEIVER_NOT_EXPORTED);
        else registerReceiver(screenEvents, filter);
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
            restartClock();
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
            UsageReader.Display display = reader.display(System.currentTimeMillis(), alerts);
            ui.post(() -> {
                reading = false;
                if (!running || version != generation || !unlocked()) return;
                if (display == null || !visible) clearClock();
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
        instance = null;
        audioChoices.clear();
        audioStatus = "Sessão encerrada.";
        if (audioWatching) {
            try { getSystemService(android.media.AudioManager.class).unregisterAudioDeviceCallback(audioDevices); }
            catch (RuntimeException ignored) {}
        }
        generation++;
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
