package io.github.kurofunways.orbit;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;
import org.json.JSONObject;
import java.io.*;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Arrays;
import javax.net.ssl.HttpsURLConnection;

final class OrbitUpdater {
    private static final String BASE = "https://github.com/kurofunways-cpu/Kuro-Lyrics/releases/download/";
    private static final String INDEX = BASE + "orbit-latest/orbit-version.json";
    private static final long MAX = 32L * 1024 * 1024;
    private static boolean busy;
    private final Activity activity;
    OrbitUpdater(Activity activity) { this.activity = activity; }

    private void message(String text) {
        if (!activity.isFinishing() && !activity.isDestroyed())
            Toast.makeText(activity, text, Toast.LENGTH_LONG).show();
    }

    private static InputStream connect(String url) throws IOException {
        URL next = new URL(url);
        for (int i = 0; i < 6; i++) {
            if (!"https".equals(next.getProtocol())) throw new IOException("HTTPS obrigatório");
            String host = next.getHost();
            if (!host.equals("github.com") && !host.equals("release-assets.githubusercontent.com")
                    && !host.equals("objects.githubusercontent.com"))
                throw new IOException("Servidor inesperado");
            HttpsURLConnection c = (HttpsURLConnection) next.openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            c.setRequestProperty("User-Agent", "Kuro-Orbit-Updater");
            int status = c.getResponseCode();
            if (status >= 300 && status < 400) {
                String location = c.getHeaderField("Location");
                c.disconnect();
                if (location == null) throw new IOException("Redirecionamento inválido");
                next = new URL(next, location);
                continue;
            }
            if (status != 200) { c.disconnect(); throw new IOException("HTTP " + status); }
            return new FilterInputStream(c.getInputStream()) {
                @Override public void close() throws IOException {
                    try { super.close(); } finally { c.disconnect(); }
                }
            };
        }
        throw new IOException("Redirecionamentos demais");
    }

    private static byte[] readIndex() throws Exception {
        try (InputStream in = connect(INDEX); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            for (int n; (n = in.read(buf)) != -1;) {
                if (out.size() + n > 16384) throw new IOException("Índice inválido");
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    void check() {
        if (busy) { message("Atualização em andamento."); return; }
        busy = true;
        message("Verificando atualização…");
        new Thread(() -> {
            try {
                JSONObject info = new JSONObject(new String(readIndex(), java.nio.charset.StandardCharsets.UTF_8));
                int code = info.getInt("versionCode");
                String version = info.getString("versionName");
                String hash = info.getString("sha256");
                if (!hash.matches("[0-9a-f]{64}") || !version.matches("[0-9A-Za-z.\\-]{1,40}"))
                    throw new IOException("Metadados inválidos");
                activity.runOnUiThread(() -> {
                    busy = false;
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    if (code <= BuildConfig.VERSION_CODE) { message("Você já está na versão mais recente."); return; }
                    new AlertDialog.Builder(activity).setTitle("Kuro Orbit " + version)
                            .setMessage("Baixar e instalar a atualização?")
                            .setPositiveButton("Atualizar", (d, w) -> download(code, hash))
                            .setNegativeButton("Cancelar", null).show();
                });
            } catch (Exception e) {
                activity.runOnUiThread(() -> {
                    busy = false;
                    message("Não foi possível consultar uma versão publicada.");
                });
            }
        }, "OrbitUpdateCheck").start();
    }

    @SuppressWarnings("deprecation")
    private void download(int code, String expected) {
        if (busy) return;
        if (!activity.getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(activity).setTitle("Permitir atualização")
                    .setMessage("Autorize a instalação de apps pelo Kuro Orbit. Depois toque em Atualizar novamente.")
                    .setPositiveButton("Abrir ajustes", (d, w) -> {
                        try { activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + activity.getPackageName()))); }
                        catch (RuntimeException e) { message("Abra a permissão de instalação nos ajustes."); }
                    }).setNegativeButton("Cancelar", null).show();
            return;
        }
        busy = true;
        message("Baixando atualização…");
        new Thread(() -> {
            File dir = new File(activity.getCacheDir(), "updates");
            File tmp = new File(dir, "pending.tmp"), apk = new File(dir, "orbit.apk");
            try {
                if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Pasta indisponível");
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                try (InputStream in = connect(BASE + "orbit-latest/Kuro-Orbit-" + code + ".apk");
                     FileOutputStream out = new FileOutputStream(tmp)) {
                    byte[] buf = new byte[32768];
                    long total = 0;
                    for (int n; (n = in.read(buf)) != -1;) {
                        total += n;
                        if (total > MAX) throw new IOException("APK grande demais");
                        digest.update(buf, 0, n);
                        out.write(buf, 0, n);
                    }
                }
                StringBuilder hex = new StringBuilder();
                for (byte b : digest.digest()) hex.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
                if (!expected.equals(hex.toString())) throw new IOException("Hash incorreto");
                PackageManager pm = activity.getPackageManager();
                PackageInfo installed = pm.getPackageInfo(activity.getPackageName(), PackageManager.GET_SIGNATURES);
                PackageInfo update = pm.getPackageArchiveInfo(tmp.getAbsolutePath(), PackageManager.GET_SIGNATURES);
                if (update == null || !activity.getPackageName().equals(update.packageName)
                        || update.versionCode != code || code <= BuildConfig.VERSION_CODE
                        || installed.signatures == null || update.signatures == null
                        || installed.signatures.length == 0 || !Arrays.equals(installed.signatures, update.signatures))
                    throw new SecurityException("Assinatura ou versão incompatível");
                if (apk.exists() && !apk.delete()) throw new IOException("Arquivo ocupado");
                if (!tmp.renameTo(apk)) throw new IOException("Falha ao salvar");
                activity.runOnUiThread(() -> {
                    busy = false;
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    Intent install = new Intent(Intent.ACTION_VIEW);
                    install.setDataAndType(Uri.parse("content://" + activity.getPackageName() + ".updates/orbit.apk"),
                            "application/vnd.android.package-archive");
                    install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    try { activity.startActivity(install); }
                    catch (RuntimeException e) { message("Instalador indisponível."); }
                });
            } catch (Exception e) {
                activity.runOnUiThread(() -> {
                    busy = false;
                    message(e instanceof SecurityException ? "A assinatura da atualização não é compatível. Não foi instalada."
                            : "Falha ao baixar ou verificar o APK.");
                });
            } finally { if (tmp.exists()) tmp.delete(); }
        }, "OrbitUpdateDownload").start();
    }
}
