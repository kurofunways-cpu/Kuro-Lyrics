package io.github.kurofunways.orbit;

import android.os.Binder;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

// Shizuku starts this binder in a separate, non-daemon process. It accepts
// only fixed operations, never an arbitrary command or a profile ID.
public final class OrbitWorker extends IOrbit.Stub {
    private static final String CMD = "/system/bin/cmd";
    private int owner = -1;
    private final AudioRoutes audio = new AudioRoutes();

    public OrbitWorker() {}

    private static String read(String... argv) {
        Process process = null;
        try {
            process = new ProcessBuilder(argv).redirectErrorStream(true).start();
            final Process child = process;
            FutureTask<String> output = new FutureTask<>(() -> {
                try (InputStream stream = child.getInputStream()) {
                    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                    byte[] buffer = new byte[4096];
                    for (int n; (n = stream.read(buffer)) != -1;) {
                        if (bytes.size() + n > 1024 * 1024) throw new IllegalStateException();
                        bytes.write(buffer, 0, n);
                    }
                    return bytes.toString("UTF-8");
                }
            });
            new Thread(output, "OrbitRead").start();
            if (!child.waitFor(4, TimeUnit.SECONDS) || child.exitValue() != 0)
                throw new IllegalStateException();
            return output.get(1, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("Comando indisponível");
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly();
        }
    }

    private static Map<String, Integer> installedApps(int user) {
        return Policy.installed(read(CMD, "package", "list", "packages", "-U",
                "--user", String.valueOf(user)));
    }

    private synchronized int caller() {
        int uid = Binder.getCallingUid();
        if (owner == -1 && Policy.unique(installedApps(uid / Policy.RANGE), BuildConfig.APPLICATION_ID, uid))
            owner = uid;
        if (uid != owner) throw new SecurityException();
        return uid;
    }

    @Override public int[] processUids() {
        int user = caller() / Policy.RANGE;
        return Policy.processes(read("/system/bin/ps", "-A", "-o", "UID"), user);
    }

    @Override public synchronized boolean stopApp(String pkg, int uid, boolean backgroundOnly) {
        int client = caller();
        int user = client / Policy.RANGE;
        if (!Policy.target(pkg, uid, client, BuildConfig.APPLICATION_ID)
                || !Policy.unique(installedApps(user), pkg, uid)
                || Arrays.binarySearch(processUids(), uid) < 0) return false;
        // Recheck immediately before a retry, even if the usage log is delayed.
        if (backgroundOnly && !RestartRule.background(read(CMD, "activity", "get-uid-state",
                String.valueOf(uid)))) return false;
        String output = read(CMD, "activity", "force-stop", "--user", String.valueOf(user), pkg);
        // Only acknowledges the request. StopMonitor verifies the result separately.
        return output.trim().isEmpty();
    }

    @Override public synchronized String applyAudioRoutes(String[] packages, int[] uids,
            int[] ids, int[] types, String[] addresses) {
        int client = caller();
        if (packages == null || uids == null || ids == null || types == null || addresses == null
                || packages.length == 0 || packages.length > 32 || packages.length != uids.length
                || packages.length != ids.length || packages.length != types.length
                || packages.length != addresses.length) return "Seleção inválida.";
        Map<String, Integer> installed = installedApps(client / Policy.RANGE);
        java.util.HashSet<Integer> seen = new java.util.HashSet<>();
        for (int i = 0; i < packages.length; i++) {
            if (!Policy.target(packages[i], uids[i], client, BuildConfig.APPLICATION_ID)
                    || !Policy.unique(installed, packages[i], uids[i]) || !seen.add(uids[i])
                    || ids[i] <= 0 || addresses[i] == null || addresses[i].length() > 512)
                return "App ou saída inválida; UID compartilhado e apps essenciais não são aceitos.";
        }
        long identity = Binder.clearCallingIdentity();
        try { return audio.apply(uids, ids, types, addresses); }
        finally { Binder.restoreCallingIdentity(identity); }
    }

    @Override public synchronized String verifyAudioRoutes() {
        caller();
        long identity = Binder.clearCallingIdentity();
        try { return audio.verify(); }
        finally { Binder.restoreCallingIdentity(identity); }
    }

    @Override public synchronized boolean clearAudioRoutes() {
        caller();
        long identity = Binder.clearCallingIdentity();
        try { return audio.clear(); }
        finally { Binder.restoreCallingIdentity(identity); }
    }

    @Override public void destroy() { System.exit(0); }
}
