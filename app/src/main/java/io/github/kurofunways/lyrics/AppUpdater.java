package io.github.kurofunways.lyrics;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import org.json.JSONObject;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;

final class AppUpdater {
    private static final String BASE = "https://github.com/kurofunways-cpu/Kuro-Lyrics/releases/download/android-latest/";
    private static final long LIMIT = 100L * 1024 * 1024;

    private static HttpURLConnection connect(String name) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(BASE + name + "?t=" + System.currentTimeMillis()).openConnection();
        c.setConnectTimeout(15000); c.setReadTimeout(20000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("Cache-Control", "no-cache");
        try {
            if (c.getResponseCode() != 200) throw new IOException("Versão não disponível no GitHub.");
            if (!"https".equals(c.getURL().getProtocol())) throw new IOException("Conexão inválida.");
            return c;
        } catch (Exception ex) { c.disconnect(); throw ex; }
    }

    static boolean prepare(Context context) throws Exception {
        PackageManager pm = context.getPackageManager();
        PackageInfo installed = pm.getPackageInfo(context.getPackageName(), PackageManager.GET_SIGNATURES);
        HttpURLConnection meta = connect("version.json");
        JSONObject info;
        try (InputStream input = meta.getInputStream(); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096]; int n;
            while ((n = input.read(buffer)) != -1) {
                if (bytes.size() + n > 16384) throw new IOException("Informações de versão inválidas.");
                bytes.write(buffer, 0, n);
            }
            info = new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
        } finally { meta.disconnect(); }
        int version = info.getInt("versionCode");
        if (version <= installed.versionCode) return false;
        long expected = info.getLong("size");
        String hash = info.getString("sha256");
        if (expected <= 0 || expected > LIMIT || !hash.matches("[a-f0-9]{64}")) throw new IOException("Informações de APK inválidas.");
        File temporary = File.createTempFile("kuro-update-", ".apk", context.getCacheDir());
        try {
            HttpURLConnection apk = connect("Kuro-Lyrics-Android.apk");
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            long total = 0;
            try (InputStream input = apk.getInputStream(); OutputStream output = new FileOutputStream(temporary)) {
                byte[] buffer = new byte[32768]; int n;
                while ((n = input.read(buffer)) != -1) {
                    if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                    total += n;
                    if (total > expected) throw new IOException("APK maior que o esperado.");
                    output.write(buffer, 0, n); digest.update(buffer, 0, n);
                }
            } finally { apk.disconnect(); }
            StringBuilder hex = new StringBuilder();
            for (byte b : digest.digest()) hex.append(String.format(java.util.Locale.ROOT, "%02x", b & 0xff));
            if (total != expected || !hex.toString().equals(hash)) throw new IOException("Download incompleto ou inválido.");
            PackageInfo candidate = pm.getPackageArchiveInfo(temporary.getAbsolutePath(), PackageManager.GET_SIGNATURES);
            if (candidate == null || !context.getPackageName().equals(candidate.packageName) || candidate.versionCode != version ||
                candidate.signatures == null || installed.signatures == null ||
                !Arrays.equals(candidate.signatures, installed.signatures)) throw new IOException("Assinatura incompatível. Instale a versão oficial manualmente.");
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            File target = new File(context.getCacheDir(), "kuro-update.apk");
            if (target.exists() && !target.delete()) throw new IOException("Não foi possível substituir o download.");
            if (!temporary.renameTo(target)) throw new IOException("Não foi possível guardar o APK.");
            return true;
        } finally { temporary.delete(); }
    }

    static void install(Activity activity) {
        if (!new File(activity.getCacheDir(), "kuro-update.apk").isFile()) throw new IllegalStateException("APK indisponível");
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(Uri.parse("content://io.github.kurofunways.lyrics.updates/update.apk"), "application/vnd.android.package-archive");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        activity.startActivity(intent);
    }
}
