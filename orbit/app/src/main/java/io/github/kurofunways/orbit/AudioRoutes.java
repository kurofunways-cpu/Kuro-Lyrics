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
    private final Map<Integer, AudioDeviceInfo> requested = new LinkedHashMap<>();
    private String last = "Nenhuma política solicitada.";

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
        String stage = "listar dispositivos";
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
            stage = "construir regras";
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
                // Explicit playback role where available (newer Android versions).
                try {
                    ruleBuilder.getMethod("setTargetMixRole", int.class).invoke(rules,
                            rule.getField("MIX_ROLE_PLAYERS").getInt(null));
                } catch (NoSuchMethodException | NoSuchFieldException ignored) {
                    // Android 11 infers the role from RULE_MATCH_UID.
                }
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
            stage = "registrar política";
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
                last = "Android recusou a política de áudio (" + result + ").";
                return last;
            }
            for (Map.Entry<AudioDeviceInfo, List<Integer>> entry : grouped.entrySet())
                for (int uid : entry.getValue()) requested.put(uid, entry.getKey());
            last = "Android aceitou " + uids.length + " regra(s), mas a saída não está confirmada.";
            return last;
        } catch (Exception | LinkageError e) {
            // If registration partially succeeded, attempt synchronous removal.
            boolean restored = clear();
            Throwable cause = e.getCause() == null ? e : e.getCause();
            last = "Roteamento recusado em " + stage + ": " + cause.getClass().getSimpleName()
                    + (restored ? ". Padrão restaurado." : ". Desative a bolha para restaurar.");
            return last;
        }
    }

    // Read only the selected UIDs. The framework may omit device IDs, and a
    // vendor mirroring layer can redirect sound after the reported audio port.
    String verify() {
        if (requested.isEmpty()) return last;
        StringBuilder out = new StringBuilder(last);
        try {
            Method getService = AudioManager.class.getDeclaredMethod("getService");
            getService.setAccessible(true);
            Object audio = getService.invoke(null);
            List<?> configs = (List<?>) Class.forName("android.media.IAudioService")
                    .getMethod("getActivePlaybackConfigurations").invoke(audio);
            Class<?> config = android.media.AudioPlaybackConfiguration.class;
            Method uidMethod = config.getMethod("getClientUid");
            Method activeMethod = config.getMethod("isActive");
            Method devicesMethod = null;
            try { devicesMethod = config.getMethod("getAudioDeviceInfos"); }
            catch (NoSuchMethodException ignored) {}
            for (Map.Entry<Integer, AudioDeviceInfo> entry : requested.entrySet()) {
                int active = 0, known = 0, matching = 0;
                java.util.Set<String> reported = new java.util.LinkedHashSet<>();
                AudioDeviceInfo expected = entry.getValue();
                for (Object player : configs) {
                    if ((Integer) uidMethod.invoke(player) != entry.getKey().intValue()
                            || !Boolean.TRUE.equals(activeMethod.invoke(player))) continue;
                    active++;
                    List<?> devices;
                    if (devicesMethod != null) devices = (List<?>) devicesMethod.invoke(player);
                    else if (Build.VERSION.SDK_INT >= 31) {
                        Object d = config.getMethod("getAudioDeviceInfo").invoke(player);
                        devices = d == null ? java.util.Collections.emptyList() : java.util.Collections.singletonList(d);
                    } else devices = java.util.Collections.emptyList();
                    if (devices == null || devices.isEmpty()) continue;
                    known++;
                    boolean onlyExpected = true;
                    for (Object value : devices) {
                        AudioDeviceInfo d = (AudioDeviceInfo) value;
                        reported.add(d.getProductName() + " (tipo " + d.getType() + ")");
                        if (d.getId() != expected.getId()) onlyExpected = false;
                    }
                    if (onlyExpected) matching++;
                }
                out.append("\nUID ").append(entry.getKey()).append(": ");
                if (active == 0) out.append("sem reprodução ativa identificada");
                else if (known == 0) out.append("Android não informou a saída real");
                else if (known == active && matching == active) out.append("porta solicitada reportada pelo Android");
                else if (matching < known) out.append("saída diferente ou adicional reportada");
                else out.append("verificação parcial");
                if (!reported.isEmpty()) out.append(" · ").append(reported);
            }
            out.append("\nA porta reportada não comprova o som físico durante SmartCast.");
        } catch (Exception | LinkageError e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            out.append("\nVerificação indisponível: ").append(cause.getClass().getSimpleName());
        }
        return out.toString();
    }

    private static Method cleanupMethod() throws ReflectiveOperationException {
        return Class.forName("android.media.IAudioService").getMethod("unregisterAudioPolicy",
                cls("IAudioPolicyCallback"));
    }

    boolean clear() {
        if (policy == null) { requested.clear(); return true; }
        try {
            Method getService = AudioManager.class.getDeclaredMethod("getService");
            getService.setAccessible(true);
            Object audio = getService.invoke(null);
            Object callback = cls("AudioPolicy").getMethod("cb").invoke(policy);
            cleanupMethod().invoke(audio, callback);
            policy = null;
            requested.clear();
            last = "Política removida; saída padrão do Android.";
            return true;
        } catch (Exception | LinkageError e) {
            return false;
        }
    }
}
