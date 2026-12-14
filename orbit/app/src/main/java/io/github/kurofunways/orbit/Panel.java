package io.github.kurofunways.orbit;

import android.content.*;
import android.graphics.Point;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.util.concurrent.ExecutorService;
import static io.github.kurofunways.orbit.Ui.*;

// Constructed programmatically with service dependencies, never inflated.
@android.annotation.SuppressLint("ViewConstructor")
final class Panel extends FrameLayout {
    private final Ui u;
    private final Bridge bridge;
    private final UsageReader usageReader;
    private final StopMonitor monitor;
    private final TextView releaseAll;
    private final Runnable dismiss;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService worker;
    private final TextView title, description, empty, feedback;
    private final ListView list;
    private final Rows adapter = new Rows();
    private final Runnable tick = this::refresh;
    private Apps data = new Apps();
    private boolean closed, loading, touching, moving;
    private String pending, unconfirmed;
    private int revision;
    private long feedbackUntil;

    Panel(Context c, Ui uiKit, Point size, Bridge link, UsageReader reader,
          StopMonitor monitor, ExecutorService executor, Runnable collapse) {
        super(c);
        u = uiKit;
        bridge = link;
        usageReader = reader;
        this.monitor = monitor;
        worker = executor;
        dismiss = collapse;
        setBackgroundColor(0x9a03050d);
        setOnClickListener(v -> dismiss.run());
        LinearLayout card = u.column();
        card.setClickable(true);
        u.pad(card, 16, 10);
        card.setBackground(u.shape(CARD, 26));
        LinearLayout top = u.row();
        ImageView icon = new ImageView(c);
        icon.setImageResource(R.drawable.orbit);
        top.addView(icon, u.dp(34), u.dp(34));
        u.gap(top, 9);
        title = u.text("Aplicativos", 19, WHITE, true);
        u.grow(top, title);
        TextView close = u.button("×", WHITE, CARD, v -> dismiss.run());
        close.setTextSize(25);
        close.setContentDescription("Fechar painel");
        top.addView(close, u.dp(48), WRAP);
        card.addView(top);
        description = u.text("Consultando o Android…", 13, MUTED, false);
        card.addView(description);
        releaseAll = u.button("", MINT, 0xff19322e, v -> {
            monitor.clear();
            updateWatching();
            refresh();
        });
        updateWatching();
        card.addView(releaseAll, FILL, WRAP);
        u.gap(card, 10);
        u.line(card);
        FrameLayout body = new FrameLayout(c);
        list = new ListView(c);
        list.setSelector(android.R.color.transparent);
        list.setDivider(new android.graphics.drawable.ColorDrawable(LINE));
        list.setDividerHeight(1);
        list.setAdapter(adapter);
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView v, int state) {
                moving = state != SCROLL_STATE_IDLE;
                if (!moving && data.live) schedule(150);
            }
            @Override public void onScroll(AbsListView v, int first, int count, int total) {}
        });
        body.addView(list, FILL, FILL);
        empty = u.text("Buscando apps…", 15, MUTED, false);
        empty.setGravity(Gravity.CENTER);
        u.pad(empty, 15, 0);
        body.addView(empty, FILL, FILL);
        list.setEmptyView(empty);
        card.addView(body, new LinearLayout.LayoutParams(FILL, 0, 1));
        u.line(card);
        LinearLayout bottom = u.row();
        feedback = u.text("Kuro Orbit", 12, LILAC, true);
        feedback.setMaxLines(2);
        feedback.setEllipsize(TextUtils.TruncateAt.END);
        feedback.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        u.grow(bottom, feedback);
        bottom.addView(u.button("Configurar", MINT, CARD, v -> launch(new Intent(c, MainActivity.class))));
        card.addView(bottom);
        addView(card, new FrameLayout.LayoutParams(Math.min(u.dp(410), size.x - u.dp(24)),
                Math.min(u.dp(550), size.y - u.dp(40)), Gravity.CENTER));
        setFocusableInTouchMode(true);
        requestFocus();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            if (e.getAction() == KeyEvent.ACTION_UP) dismiss.run();
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) touching = true;
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) touching = false;
        return super.dispatchTouchEvent(e);
    }

    private void launch(Intent intent) {
        if (intent == null) return;
        try {
            getContext().startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            dismiss.run();
        } catch (RuntimeException e) { feedback.setText(R.string.open_failed); }
    }

    void close() {
        closed = true;
        ui.removeCallbacksAndMessages(null);
    }
    private void schedule(long ms) {
        ui.removeCallbacks(tick);
        if (!closed) ui.postDelayed(tick, ms);
    }

    void refresh() {
        if (closed) return;
        if (loading || moving || touching || pending != null) { schedule(800); return; }
        loading = true;
        bridge.connect();
        IOrbit remote = bridge.remote;
        int version = revision;
        int first = Math.max(0, list.getFirstVisiblePosition());
        int visible = list.getChildCount();
        worker.execute(() -> {
            Apps loaded;
            try { loaded = Apps.load(getContext(), remote, usageReader, first, visible); }
            catch (RuntimeException e) { loaded = new Apps(); loaded.error = true; }
            Apps result = loaded;
            ui.post(() -> {
                loading = false;
                if (closed) return;
                if (version != revision || touching || moving || remote != bridge.remote) {
                    schedule(350);
                    return;
                }
                data = result;
                updateWatching();
                title.setText(data.live ? "Na memória" : "Recentes");
                description.setText(data.live ? (data.usage ? (Startup.prefs(getContext()).getBoolean("keepClosed", true)
                        ? "Em cache, o app pode estar ocioso. Parar pode interromper avisos."
                        : "Inclui apps em cache. Parar pode descartar dados não salvos.")
                        : "Ative Acesso ao uso em Configurar para ver o tempo na tela.")
                        : data.error ? "Falha na leitura direta. Confira o Shizuku."
                        : "Histórico de 24 h. Estar nesta lista não significa que o app está aberto.");
                empty.setText(data.error ? "Confira as permissões em Configurar."
                        : data.live ? "Nenhum outro app encontrado na memória."
                        : data.usage ? "Abra outro app para vê-lo aqui."
                        : "Libere o acesso ao uso ou ative o Shizuku em Configurar.");
                adapter.notifyDataSetChanged();
                if (revision == 0 || SystemClock.elapsedRealtime() >= feedbackUntil) showCount();
                schedule(5000);
            });
        });
    }

    private void updateWatching() {
        int n = monitor.count();
        releaseAll.setVisibility(n == 0 ? GONE : VISIBLE);
        if (n > 0) releaseAll.setText(getResources().getQuantityString(R.plurals.watching, n, n));
    }

    private void showCount() {
        int n = data.rows.size();
        feedback.setText(getResources().getQuantityString(R.plurals.app_count, n, n,
                data.live ? "Shizuku" : "Uso recente"));
    }

    private void action(Apps.Row row) {
        if (!row.direct || row.pkg.equals(unconfirmed)) {
            launch(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", row.pkg, null)));
            return;
        }
        if (pending != null) return;
        pending = row.pkg;
        revision++;
        feedback.setText(getResources().getString(R.string.stopping, row.name));
        adapter.notifyDataSetChanged();
        IOrbit remote = bridge.remote;
        worker.execute(() -> {
            StopMonitor.Result result = monitor.stop(remote, row);
            ui.post(() -> {
                if (closed) return;
                pending = null;
                feedbackUntil = SystemClock.elapsedRealtime() + 3200;
                if (result == StopMonitor.Result.STOPPED || result == StopMonitor.Result.ABSENT) {
                    data.rows.remove(row);
                    int message = result == StopMonitor.Result.STOPPED ? R.string.stopped : R.string.no_process;
                    feedback.setText(getResources().getString(message, row.name));
                } else if (result == StopMonitor.Result.PRESENT) {
                    feedback.setText(R.string.still_present);
                } else {
                    unconfirmed = row.pkg;
                    feedback.setText(R.string.stop_failed);
                }
                updateWatching();
                ui.postDelayed(() -> { if (!closed && pending == null && SystemClock.elapsedRealtime() >= feedbackUntil) showCount(); }, 3200);
                adapter.notifyDataSetChanged();
                refresh();
            });
        });
    }

    private final class Rows extends BaseAdapter {
        @Override public int getCount() { return data.rows.size(); }
        @Override public Apps.Row getItem(int i) { return data.rows.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View old, ViewGroup parent) {
            Apps.Row app = getItem(i);
            LinearLayout row = u.row();
            u.pad(row, 0, 9);
            LinearLayout launch = u.row();
            ImageView icon = new ImageView(getContext());
            icon.setImageDrawable(app.icon);
            launch.addView(icon, u.dp(38), u.dp(38));
            u.gap(launch, 10);
            LinearLayout labels = u.column();
            TextView label = u.text(app.name, 15, WHITE, true);
            label.setSingleLine();
            label.setEllipsize(TextUtils.TruncateAt.END);
            labels.addView(label);
            u.gap(labels, 3);
            boolean timing = app.activeSince != 0 && app.state != ProcessState.CACHE;
            String detail = app.subtitle;
            if (timing) {
                Chronometer timer = new Chronometer(getContext());
                timer.setTextSize(13);
                timer.setTextColor(MINT);
                timer.setIncludeFontPadding(false);
                timer.setFormat("Em uso · %s");
                timer.setBase(SystemClock.elapsedRealtime() - Math.max(0, System.currentTimeMillis() - app.activeSince));
                timer.start();
                labels.addView(timer);
            } else if (data.live) {
                detail = app.state.label;
                labels.addView(u.text(detail, 12, app.state == ProcessState.CACHE ? MUTED : MINT, false));
                if (app.activeSince == 0 && !app.subtitle.isEmpty()) {
                    detail += ", " + app.subtitle;
                    u.gap(labels, 2);
                    labels.addView(u.text(app.subtitle, 11, MUTED, false));
                }
                String status = monitor.status(app.pkg);
                if (status != null) {
                    detail += ", " + status;
                    u.gap(labels, 2);
                    labels.addView(u.text(status, 11, LILAC, false));
                }
            } else {
                labels.addView(u.text(detail, 12, MUTED, false));
            }
            if (app.reason != null) {
                u.gap(labels, 2);
                labels.addView(u.text(app.reason, 11, LILAC, false));
            }
            u.grow(launch, labels);
            launch.setMinimumHeight(u.dp(48));
            launch.setContentDescription("Abrir " + app.name + ", " + detail);
            launch.setOnClickListener(v -> {
                if (pending != null) return;
                monitor.release(app.pkg);
                launch(getContext().getPackageManager().getLaunchIntentForPackage(app.pkg));
            });
            u.grow(row, launch);
            u.gap(row, 6);
            boolean direct = app.direct && !app.pkg.equals(unconfirmed);
            String caption = app.pkg.equals(pending) ? "…" : direct ? "Parar" : "Ajustes";
            TextView button = u.button(caption, direct ? RED : LILAC,
                    direct ? 0xff402531 : 0xff2a2840, v -> action(app));
            button.setMinWidth(u.dp(78));
            button.setContentDescription((direct ? "Forçar parada de " : "Abrir ajustes de ") + app.name);
            button.setEnabled(pending == null);
            row.addView(button);
            return row;
        }
    }
}
