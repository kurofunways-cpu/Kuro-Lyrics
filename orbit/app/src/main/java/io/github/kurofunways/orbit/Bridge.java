package io.github.kurofunways.orbit;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import rikka.shizuku.Shizuku;

final class Bridge implements ServiceConnection {
    static boolean online() {
        try { return Shizuku.pingBinder() && !Shizuku.isPreV11() && Shizuku.getVersion() >= 13; }
        catch (RuntimeException e) { return false; }
    }

    static boolean granted() {
        try { return online() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED; }
        catch (RuntimeException e) { return false; }
    }

    final Shizuku.UserServiceArgs args;
    private final Runnable changed;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean bound;
    private boolean closed;
    volatile IOrbit remote;

    private final Shizuku.OnBinderReceivedListener received = this::connect;
    private final Shizuku.OnBinderDeadListener lost = this::disconnect;
    private final Shizuku.OnRequestPermissionResultListener permission = (code, result) -> connect();

    Bridge(Context context, Runnable changed) {
        this.changed = changed;
        args = new Shizuku.UserServiceArgs(new ComponentName(context, OrbitWorker.class))
                .processNameSuffix("orbit").daemon(false).version(BuildConfig.VERSION_CODE);
        Shizuku.addBinderReceivedListener(received, ui);
        Shizuku.addBinderDeadListener(lost, ui);
        Shizuku.addRequestPermissionResultListener(permission, ui);
    }

    void connect() {
        if (closed || bound || !granted()) return;
        try {
            bound = true;
            Shizuku.bindUserService(args, this);
        } catch (RuntimeException e) { bound = false; }
    }

    private void disconnect() {
        bound = false;
        remote = null;
        if (!closed) changed.run();
    }

    @Override public void onServiceConnected(ComponentName name, IBinder binder) {
        ui.post(() -> {
            if (!closed && bound && granted()) {
                remote = IOrbit.Stub.asInterface(binder);
                changed.run();
            }
        });
    }

    @Override public void onServiceDisconnected(ComponentName name) { ui.post(this::disconnect); }

    void close() {
        closed = true;
        Shizuku.removeBinderReceivedListener(received);
        Shizuku.removeBinderDeadListener(lost);
        Shizuku.removeRequestPermissionResultListener(permission);
        if (bound) {
            try { Shizuku.unbindUserService(args, this, true); }
            catch (RuntimeException ignored) {}
        }
        disconnect();
    }
}
