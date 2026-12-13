package io.github.kurofunways.orbit;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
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
import java.util.HashMap;
import java.util.Map;
import rikka.shizuku.Shizuku;
import static io.github.kurofunways.orbit.Ui.*;

// Explicitly applied, temporary per-UID render policies.
public final class AudioActivity extends Activity {

    private static final String ROUTING_PERMISSION = "android.permission.MODIFY_AUDIO_ROUTING";
    private Ui u;
    private final Map<String, AudioDeviceInfo> choices = new HashMap<>();
    private boolean submitting;
    private int revision;

    @Override protected void onResume() {
        super.onResume();
        u = new Ui(this);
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

    private List<AudioDeviceInfo> outputs() {
        List<AudioDeviceInfo> found = new ArrayList<>();
        AudioManager audio = getSystemService(AudioManager.class);
        if (audio == null) return found;
        for (AudioDeviceInfo d : audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS))
            if (AudioRoutes.supported(d)) found.add(d);
        return found;
    }

    private static String label(AudioDeviceInfo d) {
        return d.getProductName() + " · tipo " + d.getType() + " · ID " + d.getId();
    }

    private void choose(String pkg, String name) {
        if (submitting) return;
        List<AudioDeviceInfo> devices = outputs();
        String[] labels = new String[devices.size() + 1];
        labels[0] = "Padrão do Android";
        int selected = 0;
        for (int i = 0; i < devices.size(); i++) {
            labels[i + 1] = label(devices.get(i));
            AudioDeviceInfo old = choices.get(pkg);
            if (old != null && old.getId() == devices.get(i).getId()) selected = i + 1;
        }
        new AlertDialog.Builder(this).setTitle(name + " · saída desejada")
                .setSingleChoiceItems(labels, selected, (dialog, index) -> {
                    if (index == 0) choices.remove(pkg);
                    else choices.put(pkg, devices.get(index - 1));
                    dialog.dismiss();
                    render();
                })
                .setNegativeButton("Cancelar", null).show();
    }

    private void submit(boolean reset) {
        if (submitting) return;
        if (Build.VERSION.SDK_INT < 30) {
            Toast.makeText(this, "Requer Android 11 ou superior.", Toast.LENGTH_LONG).show();
            return;
        }
        int n = choices.size();
        if (!reset && (n == 0 || n > 32)) {
            Toast.makeText(this, "Escolha de 1 a 32 apps ou use Restaurar padrão.", Toast.LENGTH_LONG).show();
            return;
        }
        String[] pkgs = reset ? null : new String[n];
        int[] uids = reset ? null : new int[n], ids = reset ? null : new int[n], types = reset ? null : new int[n];
        String[] addresses = reset ? null : new String[n];
        if (!reset) {
            int i = 0;
            try {
                for (Map.Entry<String, AudioDeviceInfo> choice : choices.entrySet()) {
                    AudioDeviceInfo d = choice.getValue();
                    pkgs[i] = choice.getKey();
                    uids[i] = getPackageManager().getApplicationInfo(pkgs[i], 0).uid;
                    ids[i] = d.getId();
                    types[i] = d.getType();
                    addresses[i] = d.getAddress();
                    i++;
                }
            } catch (PackageManager.NameNotFoundException e) {
                Toast.makeText(this, "Um app foi removido. Reabra esta tela.", Toast.LENGTH_LONG).show();
                return;
            }
        }
        submitting = true;
        render();
        OrbitService.submitAudio(pkgs, uids, ids, types, addresses, result -> {
            submitting = false;
            if (isFinishing() || isDestroyed()) return;
            Toast.makeText(this, result, Toast.LENGTH_LONG).show();
            render();
        });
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
        page.addView(u.text("Experimental · tenta registrar rotas reais pelo Shizuku. A compatibilidade depende do Android e da saída. Ative a bolha antes de aplicar.", 14, LILAC, true));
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
        page.addView(u.text("Saída por app · sessão temporária", 18, WHITE, true));
        u.gap(page, 8);
        page.addView(u.text(OrbitService.audioStatus, 13, LILAC, true));
        page.addView(u.button(submitting ? "Aguarde a operação…" : "Aplicar saídas selecionadas", INK, MINT, v -> submit(false)));
        u.gap(page, 6);
        page.addView(u.button("Restaurar áudio padrão", WHITE, CARD, v -> submit(true)));
        u.gap(page, 8);
        page.addView(u.text("Somente saídas físicas/IP identificadas são selecionáveis. SmartCast virtual pode não funcionar. As escolhas não são reaplicadas após reiniciar.", 13, MUTED, false));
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
            labels.addView(u.text((choices.containsKey(pkg) ? label(choices.get(pkg)) : "Padrão do Android") + " · escolha", 12, MUTED, false));
            u.grow(row, labels);
            row.addView(u.button("Escolher", LILAC, CARD, v -> choose(pkg, name)));
            page.addView(row, FILL, WRAP);
            u.line(page);
        }
        u.gap(page, 12);
        page.addView(u.button("Limpar escolhas (não altera política ativa)", WHITE, CARD, v -> {
            if (submitting) return;
            choices.clear();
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
