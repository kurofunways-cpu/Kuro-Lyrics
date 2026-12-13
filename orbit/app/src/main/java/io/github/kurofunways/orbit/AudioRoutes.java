package io.github.kurofunways.orbit;

import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// Only playback render policies. No capture, loopback, audio focus override,
// global routing commands, or changes to the platform permission model.
final class AudioRoutes {
    private Object policy;

    // Exclude virtual/remote submix devices and telephony paths. A named TV
    // must be a real compatible sink; a Cast UI route alone is insufficient.
    static boolean supported(AudioDeviceInfo d) {
        if (!d.isSink()) return false;
        switch (d.getType()) {
            case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER:
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
            case AudioDeviceInfo.TYPE_WIRED_HEADSET:
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:
            case AudioDeviceInfo.TYPE_HDMI:
            case AudioDeviceInfo.TYPE_HDMI_ARC:
            case AudioDeviceInfo.TYPE_USB_DEVICE:
            case AudioDeviceInfo.TYPE_USB_HEADSET:
            case AudioDeviceInfo.TYPE_IP:
            case AudioDeviceInfo.TYPE_LINE_ANALOG:
            case AudioDeviceInfo.TYPE_LINE_DIGITAL:
                return true;
            default: return false;
        }
    }

    private static Class<?> cls(String name) throws ClassNotFoundException {
        return Class.forName("android.media.audiopolicy." + name);
    }

    @android.annotation.TargetApi(30)
    String apply(int[] uids, int[] ids, int[] types, String[] addresses) {
        if (Build.VERSION.SDK_INT < 30) return "Roteamento experimental requer Android 11 ou superior.";
        try {
            AudioDeviceInfo[] available = (AudioDeviceInfo[]) AudioManager.class
                    .getMethod("getDevicesStatic", int.class).invoke(null, AudioManager.GET_DEVICES_OUTPUTS);
            Map<AudioDeviceInfo, List<Integer>> grouped = new LinkedHashMap<>();
            for (int i = 0; i < uids.length; i++) {
                AudioDeviceInfo chosen = null;
                for (AudioDeviceInfo d : available) {
                    if (d.getId() == ids[i] && d.getType() == types[i]
                            && d.getAddress().equals(addresses[i]) && supported(d)) {
                        chosen = d;
                        break;
                    }
                }
                if (chosen == null) return "Saída desconectada ou incompatível. Escolha novamente.";
                grouped.computeIfAbsent(chosen, d -> new ArrayList<>()).add(uids[i]);
            }
            Class<?> rule = cls("AudioMixingRule");
            Class<?> ruleBuilder = cls("AudioMixingRule$Builder");
            Class<?> mix = cls("AudioMix");
            Class<?> mixBuilder = cls("AudioMix$Builder");
            Class<?> policyClass = cls("AudioPolicy");
            Class<?> policyBuilder = cls("AudioPolicy$Builder");
            Object builder = policyBuilder.getConstructor(Context.class).newInstance((Object) null);
            int matchUid = rule.getField("RULE_MATCH_UID").getInt(null);
            int render = mix.getField("ROUTE_FLAG_RENDER").getInt(null);
            for (Map.Entry<AudioDeviceInfo, List<Integer>> entry : grouped.entrySet()) {
                Object rules = ruleBuilder.getConstructor().newInstance();
                for (int uid : entry.getValue())
                    ruleBuilder.getMethod("addMixRule", int.class, Object.class).invoke(rules, matchUid, uid);
                Object builtRule = ruleBuilder.getMethod("build").invoke(rules);
                Object output = mixBuilder.getConstructor(rule).newInstance(builtRule);
                mixBuilder.getMethod("setRouteFlags", int.class).invoke(output, render);
                mixBuilder.getMethod("setDevice", AudioDeviceInfo.class).invoke(output, entry.getKey());
                Object builtMix = mixBuilder.getMethod("build").invoke(output);
                policyBuilder.getMethod("addMix", mix).invoke(builder, builtMix);
            }
            Object next = policyBuilder.getMethod("build").invoke(builder);
            Method register = AudioManager.class.getDeclaredMethod("registerAudioPolicyStatic", policyClass);
            register.setAccessible(true);
            // Resolve the cleanup path before changing anything.
            cleanupMethod();
            if (!clear()) return "Não foi possível restaurar a política anterior. Desative a bolha.";
            // Keep the callback strongly reachable, even if registration throws.
            policy = next;
            int result = (Integer) register.invoke(null, next);
            // AOSP AudioSystem.SUCCESS is 0; its AudioManager alias is not public SDK.
            if (result != 0) {
                policy = null;
                return "Android recusou a política de áudio (" + result + ").";
            }
            return "Android aceitou " + uids.length + " regra(s). Confirme o som nos dispositivos.";
        } catch (Exception | LinkageError e) {
            // If registration partially succeeded, attempt synchronous removal.
            boolean restored = clear();
            Throwable cause = e.getCause() == null ? e : e.getCause();
            return "Roteamento recusado/incompatível: " + cause.getClass().getSimpleName()
                    + (restored ? ". Padrão restaurado." : ". Desative a bolha para restaurar.");
        }
    }

    private static Method cleanupMethod() throws ReflectiveOperationException {
        return Class.forName("android.media.IAudioService").getMethod("unregisterAudioPolicy",
                cls("IAudioPolicyCallback"));
    }

    boolean clear() {
        if (policy == null) return true;
        try {
            Method getService = AudioManager.class.getDeclaredMethod("getService");
            getService.setAccessible(true);
            Object audio = getService.invoke(null);
            Object callback = cls("AudioPolicy").getMethod("cb").invoke(policy);
            cleanupMethod().invoke(audio, callback);
            policy = null;
            return true;
        } catch (Exception | LinkageError e) {
            return false;
        }
    }
}
