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
import android.widget.EditText;
import android.text.TextWatcher;
import android.text.Editable;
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
    private final Map<String, AudioDeviceInfo> choices = OrbitService.audioChoices;
    private boolean submitting;
    private String filter = "";
    private int scrollY;
    private ScrollView scroll;
    private LinearLayout appRows;
    private List<Map.Entry<String, String>> sortedApps;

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
        if (d.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) return "Áudio do celular";
        return d.getProductName().toString();
    }

    @SuppressWarnings("deprecation")
    private String defaultLabel() {
        try {
            MediaRouter router = getSystemService(MediaRouter.class);
            if (router != null) {
                MediaRouter.RouteInfo route = router.getSelectedRoute(MediaRouter.ROUTE_TYPE_LIVE_AUDIO);
                if (route != null && route != router.getDefaultRoute())
                    return "Saída atual · " + route.getName();
            }
        } catch (RuntimeException ignored) {}
        return "Saída atual do Android";
    }

    private void choose(String pkg, String name) {
        if (submitting) return;
        List<AudioDeviceInfo> devices = outputs();
        String[] labels = new String[devices.size() + 1];
        labels[0] = defaultLabel();
        int selected = 0;
        for (int i = 0; i < devices.size(); i++) {
            labels[i + 1] = label(devices.get(i));
            AudioDeviceInfo old = choices.get(pkg);
            if (old != null && old.getId() == devices.get(i).getId()) selected = i + 1;
        }
        new AlertDialog.Builder(this).setTitle(name + " · saída desejada")
                .setSingleChoiceItems(labels, selected, (dialog, index) -> {
                    Map<String, AudioDeviceInfo> next = new HashMap<>(choices);
                    if (index == 0) next.remove(pkg);
                    else next.put(pkg, devices.get(index - 1));
                    dialog.dismiss();
                    submit(next);
                })
                .setNegativeButton("Cancelar", null).show();
    }

    private void submit(Map<String, AudioDeviceInfo> next) {
        boolean reset = next.isEmpty();
        if (submitting) return;
        if (Build.VERSION.SDK_INT < 30) {
            Toast.makeText(this, "Requer Android 11 ou superior.", Toast.LENGTH_LONG).show();
            return;
        }
        int n = next.size();
        if (n > 32) {
            Toast.makeText(this, "Escolha de 1 a 32 apps ou use Restaurar padrão.", Toast.LENGTH_LONG).show();
            return;
        }
        String[] pkgs = reset ? null : new String[n];
        int[] uids = reset ? null : new int[n], ids = reset ? null : new int[n], types = reset ? null : new int[n];
        String[] addresses = reset ? null : new String[n];
        if (!reset) {
            int i = 0;
            try {
                for (Map.Entry<String, AudioDeviceInfo> choice : next.entrySet()) {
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
        scrollY = scroll == null ? 0 : scroll.getScrollY();
        render();
        OrbitService.submitAudio(pkgs, uids, ids, types, addresses, result -> {
            submitting = false;
            if (result.startsWith("Android aceitou") || result.startsWith("Política removida")) {
                choices.clear();
                choices.putAll(next);
            } else if (result.contains("Padrão restaurado") || result.startsWith("Android recusou")) {
                choices.clear();
            }
            if (isFinishing() || isDestroyed()) return;
            Toast.makeText(this, result, Toast.LENGTH_LONG).show();
            render();
        });
    }

    private void render() {
        if (isFinishing() || isDestroyed()) return;
        scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 35) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            }
            return insets;
        });
        LinearLayout page = u.column();
        u.pad(page, 16, 16);
        scroll.addView(page, FILL, WRAP);
        LinearLayout header = u.row();
        u.grow(header, u.text("Áudio por aplicativo", 21, WHITE, true));
        header.addView(u.button("Voltar", LILAC, CARD, v -> finish()));
        page.addView(header);
        u.gap(page, 10);
        page.addView(u.text("Toque na saída ao lado de um app para solicitar a troca.", 14, MUTED, false));
        u.gap(page, 6);
        page.addView(u.text(defaultLabel(), 14, MINT, true));
        if (defaultLabel().startsWith("Saída atual ·") && outputs().stream().allMatch(
                d -> d.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)) {
            page.addView(u.text("SmartCast pode redirecionar todo o áudio. Se a troca não funcionar, encerre o espelhamento e use Transmitir no YouTube.", 12, MUTED, false));
            page.addView(u.button("Abrir YouTube", LILAC, CARD,
                    v -> open(getPackageManager().getLaunchIntentForPackage("com.google.android.youtube"))));
        }
        if (!OrbitService.running || !Bridge.granted()) {
            u.gap(page, 8);
            page.addView(u.button("Ativar bolha / Shizuku", INK, MINT,
                    v -> open(new Intent(this, MainActivity.class))));
        }
        u.gap(page, 6);
        page.addView(u.text(submitting ? "Alterando áudio…" : OrbitService.audioStatus, 12, MUTED, false));
        u.gap(page, 10);
        EditText search = new EditText(this);
        search.setSingleLine(true);
        search.setTextColor(WHITE);
        search.setHintTextColor(MUTED);
        search.setTextSize(15);
        search.setHint("Buscar aplicativo");
        search.setText(filter);
        search.setBackground(u.shape(CARD, 14));
        u.pad(search, 12, 10);
        page.addView(search, FILL, WRAP);
        u.gap(page, 10);
        Map<String, String> apps = new LinkedHashMap<>();
        PackageManager pm = getPackageManager();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo info : pm.queryIntentActivities(launcher, 0)) {
            String pkg = info.activityInfo.packageName;
            if (!pkg.equals(getPackageName()) && !pkg.equals(Policy.MANAGER) && !Policy.core(pkg))
                apps.put(pkg, info.loadLabel(pm).toString());
        }
        sortedApps = new ArrayList<>(apps.entrySet());
        Collator order = Collator.getInstance(new Locale("pt", "BR"));
        sortedApps.sort((a, b) -> order.compare(a.getValue(), b.getValue()));
        appRows = u.column();
        page.addView(appRows, FILL, WRAP);
        showApps();
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                filter = s.toString();
                showApps();
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        u.gap(page, 12);
        page.addView(u.button("Restaurar todos os apps", WHITE, CARD, v -> submit(new HashMap<>())));
        u.gap(page, 8);
        page.addView(u.button("Verificar saída do áudio", LILAC, CARD, v -> {
            OrbitService.verifyAudio(result -> {
                if (isFinishing() || isDestroyed()) return;
                StringBuilder names = new StringBuilder();
                for (String pkg : choices.keySet()) {
                    try {
                        android.content.pm.ApplicationInfo app = getPackageManager().getApplicationInfo(pkg, 0);
                        names.append("\n").append(app.loadLabel(getPackageManager())).append(" = UID ").append(app.uid);
                    } catch (PackageManager.NameNotFoundException ignored) {}
                }
                new AlertDialog.Builder(this).setTitle("Saída reportada")
                        .setMessage(result + names + "\nSe não mudou, reinicie a reprodução do app e teste novamente. Não é necessário fechar à força.")
                        .setPositiveButton("Fechar", null).show();
            });
        }));
        u.gap(page, 8);
        page.addView(u.button("Diagnóstico avançado", MUTED, CARD, v -> {
            TextView detail = u.text("Consultando…", 13, WHITE, false);
            u.pad(detail, 16, 16);
            AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Diagnóstico de áudio")
                    .setView(detail).setPositiveButton("Fechar", null)
                    .setNeutralButton("Transmissão", (d, w) -> open(new Intent(Settings.ACTION_CAST_SETTINGS)))
                    .show();
            new Thread(() -> {
                String result = inspect(this);
                runOnUiThread(() -> { if (dialog.isShowing()) detail.setText(result); });
            }, "OrbitAudioProbe").start();
        }));
        page.setFocusableInTouchMode(true);
        setContentView(scroll);
        page.requestFocus();
        ScrollView view = scroll;
        view.post(() -> view.scrollTo(0, scrollY));
    }

    private void showApps() {
        appRows.removeAllViews();
        String query = filter.trim().toLowerCase(Locale.ROOT);
        int count = 0;
        for (Map.Entry<String, String> app : sortedApps) {
            String pkg = app.getKey(), name = app.getValue();
            if (!name.toLowerCase(Locale.ROOT).contains(query) && !pkg.toLowerCase(Locale.ROOT).contains(query))
                continue;
            count++;
            LinearLayout row = u.row();
            u.pad(row, 6, 8);
            u.grow(row, u.text(name, 15, WHITE, true));
            AudioDeviceInfo choice = choices.get(pkg);
            TextView button = u.button(choice == null ? "Saída atual" : label(choice) + " (pedido)",
                    choice == null ? LILAC : INK, choice == null ? CARD : MINT, v -> choose(pkg, name));
            button.setMaxWidth(u.dp(180));
            button.setEnabled(!submitting);
            row.addView(button);
            appRows.addView(row, FILL, WRAP);
            u.line(appRows);
        }
        if (count == 0) appRows.addView(u.text("Nenhum app encontrado.", 13, MUTED, false));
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
        out.append("\nÚltimo pedido: ").append(OrbitService.audioStatus);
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
