package io.github.kurofunways.orbit;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.MediaRouter;
import android.os.Build;
import android.provider.Settings;
import android.view.WindowInsets;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.text.Collator;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import rikka.shizuku.Shizuku;
import static io.github.kurofunways.orbit.Ui.*;

// Read-only hardware/permission probe. Preferences are NOT active audio routes.
public final class AudioActivity extends Activity {
    private static final String[] IDS = {"default", "phone", "tv", "bluetooth"};
    private static final String[] LABELS = {"Padrão do Android", "Alto-falante do celular", "TV / SmartCast", "Bluetooth"};
    private static final String ROUTING_PERMISSION = "android.permission.MODIFY_AUDIO_ROUTING";
    private Ui u;
    private SharedPreferences prefs;
    private int revision;

    @Override protected void onResume() {
        super.onResume();
        u = new Ui(this);
        prefs = getSharedPreferences("audio_preferences", MODE_PRIVATE);
        render();
    }

    private void open(Intent intent) {
        try {
            if (intent == null) throw new IllegalStateException();
            startActivity(intent);
        } catch (RuntimeException e) {
            Toast.makeText(this, "Opção indisponível neste aparelho.", Toast.LENGTH_SHORT).show();
        }
    }

    private static int selected(String value) {
        for (int i = 0; i < IDS.length; i++) if (IDS[i].equals(value)) return i;
        return 0;
    }

    private void choose(String pkg, String name) {
        new AlertDialog.Builder(this).setTitle(name + " · saída desejada")
                .setSingleChoiceItems(LABELS, selected(prefs.getString(pkg, "default")), (dialog, index) -> {
                    if (index == 0) prefs.edit().remove(pkg).apply();
                    else prefs.edit().putString(pkg, IDS[index]).apply();
                    dialog.dismiss();
                    render();
                })
                .setNegativeButton("Cancelar", null).show();
    }

    private void render() {
        if (isFinishing() || isDestroyed()) return;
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
        page.addView(u.button("‹ Voltar", LILAC, CARD, v -> finish()));
        u.gap(page, 14);
        page.addView(u.text("Áudio por aplicativo", 23, WHITE, true));
        u.gap(page, 8);
        page.addView(u.text("Experimental · somente diagnóstico e preferências. O Orbit ainda não altera a saída real dos apps.", 14, LILAC, true));
        u.gap(page, 16);
        page.addView(u.text("Saídas identificadas", 18, WHITE, true));
        TextView diagnostic = u.text("Consultando o Android…", 13, MUTED, false);
        u.pad(diagnostic, 12, 12);
        diagnostic.setBackground(u.shape(CARD, 16));
        page.addView(diagnostic, FILL, WRAP);
        int request = ++revision;
        new Thread(() -> {
            String result = inspect(this);
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed() && request == revision) diagnostic.setText(result);
            });
        }, "OrbitAudioProbe").start();
        u.gap(page, 6);
        page.addView(u.button("Atualizar diagnóstico", MINT, CARD, v -> render()));
        u.gap(page, 8);
        page.addView(u.button("Abrir transmissão do Android", LILAC, CARD,
                v -> open(new Intent(Settings.ACTION_CAST_SETTINGS))));
        u.gap(page, 8);
        page.addView(u.button("Abrir YouTube para transmitir pelo app", LILAC, CARD,
                v -> open(getPackageManager().getLaunchIntentForPackage("com.google.android.youtube"))));
        u.gap(page, 8);
        page.addView(u.text("Se a TV aceitar a transmissão nativa do YouTube, use o botão Transmitir no próprio YouTube, sem espelhar a tela inteira. O Orbit não controla essa sessão.", 13, MUTED, false));
        u.gap(page, 20);
        page.addView(u.text("Preferências por app (não aplicadas)", 18, WHITE, true));
        u.gap(page, 8);
        Map<String, String> apps = new LinkedHashMap<>();
        PackageManager pm = getPackageManager();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo info : pm.queryIntentActivities(launcher, 0)) {
            String pkg = info.activityInfo.packageName;
            if (!pkg.equals(getPackageName()) && !pkg.equals(Policy.MANAGER)) {
                apps.put(pkg, info.loadLabel(pm).toString());
            }
        }
        List<Map.Entry<String, String>> sorted = new ArrayList<>(apps.entrySet());
        Collator order = Collator.getInstance(new Locale("pt", "BR"));
        sorted.sort((a, b) -> order.compare(a.getValue(), b.getValue()));
        if (sorted.isEmpty()) page.addView(u.text("Nenhum app encontrado.", 13, MUTED, false));
        for (Map.Entry<String, String> app : sorted) {
            String pkg = app.getKey(), name = app.getValue();
            LinearLayout row = u.row(), labels = u.column();
            u.pad(row, 12, 10);
            labels.addView(u.text(name, 15, WHITE, true));
            labels.addView(u.text(LABELS[selected(prefs.getString(pkg, "default"))] + " · preferência", 12, MUTED, false));
            u.grow(row, labels);
            row.addView(u.button("Escolher", LILAC, CARD, v -> choose(pkg, name)));
            page.addView(row, FILL, WRAP);
            u.line(page);
        }
        u.gap(page, 12);
        page.addView(u.button("Limpar preferências", WHITE, CARD, v -> {
            prefs.edit().clear().apply();
            render();
        }));
        setContentView(scroll);
    }

    @SuppressWarnings("deprecation")
    private static String inspect(Context context) {
        StringBuilder out = new StringBuilder("Android " + Build.VERSION.RELEASE + " (SDK " + Build.VERSION.SDK_INT + ")");
        try {
            AudioManager audio = context.getSystemService(AudioManager.class);
            if (audio != null) {
                AudioDeviceInfo[] devices = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
                out.append("\nDispositivos de saída expostos: ").append(devices.length);
                for (AudioDeviceInfo d : devices) {
                    out.append("\n• ").append(d.getProductName()).append(" · tipo ").append(d.getType());
                }
            } else out.append("\nServiço de áudio indisponível.");
        } catch (RuntimeException e) { out.append("\nNão foi possível consultar os dispositivos."); }
        try {
            MediaRouter router = context.getSystemService(MediaRouter.class);
            if (router != null) {
                MediaRouter.RouteInfo audio = router.getSelectedRoute(MediaRouter.ROUTE_TYPE_LIVE_AUDIO);
                MediaRouter.RouteInfo display = router.getSelectedRoute(MediaRouter.ROUTE_TYPE_LIVE_VIDEO);
                if (audio != null) out.append("\nRota de mídia informada: ").append(audio.getName());
                if (display != null) out.append("\nRota de vídeo informada: ").append(display.getName());
            }
        } catch (RuntimeException e) { out.append("\nRotas de mídia indisponíveis."); }
        out.append("\nA TV pode não aparecer nessas APIs do fabricante.");
        try {
            if (!Bridge.granted()) out.append("\nShizuku: não autorizado ou desconectado.");
            else {
                int uid = Shizuku.getUid();
                out.append("\nShizuku: ").append(uid == 0 ? "root" : uid == 2000 ? "ADB" : "UID " + uid);
                boolean allowed = Shizuku.checkRemotePermission(ROUTING_PERMISSION) == PackageManager.PERMISSION_GRANTED;
                out.append("\nPermissão de roteamento reportada: ").append(allowed ? "sim" : "não");
                out.append("\nIsso não comprova suporte a áudio separado.");
            }
        } catch (RuntimeException e) { out.append("\nShizuku: não foi possível verificar a permissão."); }
        return out.toString();
    }
}
