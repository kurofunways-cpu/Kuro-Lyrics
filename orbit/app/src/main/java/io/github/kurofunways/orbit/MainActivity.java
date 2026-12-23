package io.github.kurofunways.orbit;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import rikka.shizuku.Shizuku;
import static io.github.kurofunways.orbit.Ui.*;

public final class MainActivity extends Activity {
    private Ui u;
    private SharedPreferences prefs;
    private boolean setup, askedUsage;
    private final Shizuku.OnBinderReceivedListener online = this::render;
    private final Shizuku.OnBinderDeadListener offline = this::render;
    private final Shizuku.OnRequestPermissionResultListener response = (code, grant) -> {
        if (grant != PackageManager.PERMISSION_GRANTED)
            tip("Você pode liberar o Orbit nos apps autorizados do Shizuku.");
        render();
    };
    private final SharedPreferences.OnSharedPreferenceChangeListener observer = (p, key) -> {
        if ("enabled".equals(key) || "running".equals(key)) render();
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = Startup.prefs(this);
        u = new Ui(this);
        if (state != null) {
            setup = state.getBoolean("setup");
            askedUsage = state.getBoolean("asked");
        }
        prefs.registerOnSharedPreferenceChangeListener(observer);
        Shizuku.addBinderReceivedListener(online);
        Shizuku.addBinderDeadListener(offline);
        Shizuku.addRequestPermissionResultListener(response);
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("setup", setup);
        state.putBoolean("asked", askedUsage);
    }
    @Override protected void onDestroy() {
        prefs.unregisterOnSharedPreferenceChangeListener(observer);
        Shizuku.removeBinderReceivedListener(online);
        Shizuku.removeBinderDeadListener(offline);
        Shizuku.removeRequestPermissionResultListener(response);
        super.onDestroy();
    }
    @Override protected void onResume() {
        super.onResume();
        render();
        if (setup) {
            if (Settings.canDrawOverlays(this)) next();
            else setup = false;
        }
    }

    private void tip(String message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }
    private boolean open(Intent i) {
        try { startActivity(i); return true; }
        catch (RuntimeException e) { return false; }
    }
    private void permission(String action) {
        if (!open(new Intent(action, Uri.parse("package:" + getPackageName())))
                && !open(new Intent(action))) {
            setup = false;
            tip("Abra o acesso especial para o Kuro Orbit nos ajustes do aparelho.");
        }
    }

    private boolean unrestricted() {
        return getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName());
    }

    // Staying on is the purpose of the bubble, and the user starts this from its own screen.
    @android.annotation.SuppressLint("BatteryLife")
    private void battery() {
        prefs.edit().putBoolean("askedBattery", true).apply();
        if (!open(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())))
                && !open(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)))
            tip("Nos ajustes de bateria do celular, deixe o Kuro Orbit sem restrição.");
    }

    private void next() {
        if (!Settings.canDrawOverlays(this)) {
            permission(Settings.ACTION_MANAGE_OVERLAY_PERMISSION);
        } else if (!askedUsage && !Apps.hasUsage(this) && (!Bridge.granted()
                || prefs.getBoolean("clock", true) || prefs.getBoolean("reminders", true))) {
            askedUsage = true;
            permission(Settings.ACTION_USAGE_ACCESS_SETTINGS);
        } else {
            if (!Apps.hasUsage(this) && !Bridge.granted()) {
                setup = false;
                tip("Libere o acesso ao uso ou conecte o Shizuku para listar apps.");
                return;
            }
            if (!unrestricted() && !prefs.getBoolean("askedBattery", false)) {
                battery();
                return;
            }
            setup = false;
            if (Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean("notified", false)
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                prefs.edit().putBoolean("notified", true).apply();
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7);
            }
            if (!Startup.start(this)) tip("Não foi possível iniciar. Tente novamente com o app aberto.");
        }
    }

    private void toggle(View ignored) {
        if (OrbitService.running) {
            prefs.edit().putBoolean("enabled", false).apply();
            Revive.cancel(this);
            stopService(new Intent(this, OrbitService.class));
        } else {
            setup = true;
            askedUsage = false;
            next();
        }
    }

    private void shizuku(View ignored) {
        if (Bridge.online() && !Bridge.granted()) {
            try { Shizuku.requestPermission(11); return; }
            catch (RuntimeException e) { tip("Abra o Shizuku e autorize o Kuro Orbit."); }
        }
        Intent manager = getPackageManager().getLaunchIntentForPackage(Policy.MANAGER);
        new AlertDialog.Builder(this).setTitle("Parada com um toque")
                .setMessage("Instale e inicie o Shizuku 13 ou superior. No Android 11 ou mais recente, dá para usar a depuração sem fio. Depois, volte aqui e toque em Autorizar.\n\n"
                        + "Esse acesso permite ver processos e forçar a parada de um app escolhido por você. Você pode perder alterações não salvas. Para revogar, abra o Shizuku.")
                .setPositiveButton(manager == null ? "Instalar Shizuku" : "Abrir Shizuku", (d, w) -> {
                    if (!open(manager != null ? manager : new Intent(Intent.ACTION_VIEW,
                            Uri.parse("https://shizuku.rikka.app/download/")))) tip("Abra shizuku.rikka.app no navegador.");
                }).setNeutralButton("Guia", (d, w) -> open(new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://shizuku.rikka.app/guide/setup/"))))
                .setNegativeButton("Voltar", null).show();
    }

    private void item(LinearLayout parent, String title, String detail, String action,
                      boolean ok, View.OnClickListener click) {
        LinearLayout row = u.row(), labels = u.column();
        u.pad(row, 16, 13);
        labels.addView(u.text(title, 15, WHITE, true));
        u.gap(labels, 3);
        labels.addView(u.text(detail, 12, MUTED, false));
        u.grow(row, labels);
        u.gap(row, 8);
        TextView status = u.text(action, 13, ok ? MINT : LILAC, true);
        row.addView(status);
        u.clickable(row, CARD, 18, click);
        parent.addView(row, FILL, WRAP);
    }

    private void timingOption(LinearLayout list, String key, String title, String detail) {
        boolean enabled = prefs.getBoolean(key, true);
        boolean access = Apps.hasUsage(this);
        item(list, title, detail, !access ? "Permitir  ›" : enabled ? "Ativado" : "Desativado",
                enabled && access, v -> {
                    if (!access) {
                        permission(Settings.ACTION_USAGE_ACCESS_SETTINGS);
                        return;
                    }
                    prefs.edit().putBoolean(key, !enabled).apply();
                    render();
                });
    }

    private void render() {
        if (isFinishing() || isDestroyed()) return;
        boolean draw = Settings.canDrawOverlays(this);
        boolean direct = Bridge.granted(), usage = Apps.hasUsage(this);
        boolean active = OrbitService.running && draw;
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 35) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            }
            return insets;
        });
        LinearLayout page = u.column();
        u.pad(page, 20, 20);
        scroll.addView(page, FILL, WRAP);
        LinearLayout heading = u.row();
        u.grow(heading, u.text("Kuro Orbit", 23, WHITE, true));
        TextView badge = u.text(active ? "●  Ativa" : "●  Inativa", 12, active ? MINT : MUTED, true);
        u.pad(badge, 12, 6);
        badge.setBackground(u.shape(active ? 0xff16312e : CARD, 30));
        heading.addView(badge);
        page.addView(heading);
        u.gap(page, 16);
        LinearLayout hero = u.column();
        hero.setGravity(Gravity.CENTER_HORIZONTAL);
        hero.setBackground(u.shape(0xff19192c, 24));
        hero.setClipToOutline(true);
        hero.addView(u.sky(), FILL, u.dp(106));
        hero.addView(u.text("Bolha flutuante", 23, WHITE, true));
        u.gap(hero, 6);
        TextView desc = u.text(active ? (usage && prefs.getBoolean("clock", true)
                ? "A bolha mostra o tempo na tela. Toque para ver os apps."
                : "Arraste a bolha para mover. Toque para ver os apps.")
                : "Controle seus apps sem sair da tela atual.", 14, MUTED, false);
        desc.setGravity(Gravity.CENTER);
        u.pad(desc, 16, 0);
        hero.addView(desc);
        TextView power = u.button(active ? "Desativar bolha" : "Ativar bolha", active ? WHITE : INK,
                active ? 0xff343451 : MINT, this::toggle);
        power.setTextSize(16);
        LinearLayout.LayoutParams inset = new LinearLayout.LayoutParams(FILL, WRAP);
        inset.setMargins(u.dp(16), u.dp(16), u.dp(16), u.dp(16));
        hero.addView(power, inset);
        page.addView(hero, FILL, WRAP);
        u.gap(page, 22);
        page.addView(u.text("Ajustes", 18, WHITE, true));
        u.gap(page, 10);
        LinearLayout list = u.column();
        list.setBackground(u.shape(CARD, 20));
        item(list, "Sobre outros apps", "Mantém a bolha visível", draw ? "Permitido" : "Permitir  ›",
                draw, v -> permission(Settings.ACTION_MANAGE_OVERLAY_PERMISSION));
        u.line(list);
        boolean free = unrestricted();
        item(list, "Ficar sempre aberto", "Evita que a economia de bateria feche a bolha", free ? "Permitido" : "Permitir  ›",
                free, v -> {
                    if (free) open(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                    else battery();
                });
        u.line(list);
        item(list, "Acesso ao uso", "Permite medir o tempo na tela", usage ? "Permitido" : "Permitir  ›",
                usage, v -> permission(Settings.ACTION_USAGE_ACCESS_SETTINGS));
        u.line(list);
        item(list, "Parada direta", "Usa o Shizuku para fechar apps", direct ? "Autorizada" :
                Bridge.online() ? "Autorizar  ›" : "Configurar  ›", direct, this::shizuku);
        u.line(list);
        boolean keepClosed = prefs.getBoolean("keepClosed", true);
        item(list, "Manter fechados", !direct ? "Requer a parada direta" : !usage
                ? "Requer acesso ao uso" : "Tenta parar serviços que voltarem. Ignora o cache.",
                !direct ? "Configurar  ›" : !usage ? "Permitir  ›" : keepClosed ? "Ativado" : "Desativado",
                direct && usage && keepClosed, v -> {
                    if (!direct) shizuku(v);
                    else if (!usage) permission(Settings.ACTION_USAGE_ACCESS_SETTINGS);
                    else {
                        prefs.edit().putBoolean("keepClosed", !keepClosed).apply();
                        render();
                    }
                });
        u.line(list);
        timingOption(list, "clock", "Tempo na bolha", "Duração da sessão atual");
        u.line(list);
        timingOption(list, "reminders", "Avisos de tempo", "A cada 20 minutos de uso");
        u.line(list);
        boolean boot = prefs.getBoolean("boot", true);
        item(list, "Iniciar com o celular", "Restaura a bolha se estava ativa", boot ? "Ativado" : "Desativado",
                boot, v -> { prefs.edit().putBoolean("boot", !boot).apply(); render(); });
        page.addView(list, FILL, WRAP);
        u.gap(page, 15);
        page.addView(u.text(direct ? "Parar pode interromper avisos e descartar alterações. Com Manter fechados, o Orbit tenta até 3 vezes por até 24 h. Abra o app para liberá-lo."
                : "Sem Shizuku, toque em Ajustes ao lado do app e escolha Forçar parada no Android.", 13, MUTED, false));
        String exit = LastExit.describe(this);
        if (exit != null) {
            u.gap(page, 12);
            page.addView(u.text("Último fechamento: " + exit + ".", 12, MUTED, false));
        }
        setContentView(scroll);
    }
}
