package io.github.kurofunways.orbit;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.os.Build;
import android.text.format.DateUtils;

// Android 11+ records why each process ended. Read only, shown on the main screen.
final class LastExit {
    static String describe(Context c) {
        if (Build.VERSION.SDK_INT < 30) return null;
        try {
            for (ApplicationExitInfo exit : c.getSystemService(ActivityManager.class)
                    .getHistoricalProcessExitReasons(null, 0, 12)) {
                if (!c.getPackageName().equals(exit.getProcessName())) continue;
                String reason = reason(exit.getReason());
                if (reason == null) continue;
                return DateUtils.formatDateTime(c, exit.getTimestamp(), DateUtils.FORMAT_SHOW_DATE
                        | DateUtils.FORMAT_SHOW_TIME | DateUtils.FORMAT_NUMERIC_DATE) + " · " + reason;
            }
        } catch (RuntimeException ignored) {}
        return null;
    }

    // Codes from ApplicationExitInfo. Updates and permission changes are expected, so skipped.
    static String reason(int code) {
        switch (code) {
            case 1: case 8: case 15: case 16: return null;
            case 3: return "o Android precisou de memória";
            case 4: case 5: return "erro no Orbit";
            case 6: case 7: return "o Orbit não respondeu";
            case 9: return "limite de energia do Android";
            case 10: case 11: return "fechado por você ou pelo gerenciador do celular";
            default: return "encerrado pelo sistema";
        }
    }
    private LastExit() {}
}
