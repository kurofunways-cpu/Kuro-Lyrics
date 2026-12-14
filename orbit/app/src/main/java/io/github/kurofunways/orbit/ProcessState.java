package io.github.kurofunways.orbit;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

// One UID may have multiple processes. Android reports its highest-priority state.
// Never infer that a service is running from a PID, past usage or an OEM state number.
enum ProcessState {
    CACHE("Em cache"),
    SERVICE("Serviço ativo"),
    BACKGROUND("Em segundo plano"),
    TOP("Na tela"),
    OTHER("Na memória"),
    UNKNOWN("Estado indisponível");

    private static final Pattern OUTPUT = Pattern.compile("[0-9]+\\s+\\(([A-Z_]+)\\)");
    final String label;

    ProcessState(String label) { this.label = label; }

    boolean canRetry() {
        return this == SERVICE || this == BACKGROUND;
    }

    static ProcessState parse(String output) {
        if (output == null) return UNKNOWN;
        Matcher state = OUTPUT.matcher(output.trim());
        if (!state.matches()) return UNKNOWN;
        switch (state.group(1)) {
            case "CACHED_EMPTY":
            case "CACHED_ACTIVITY":
            case "CACHED_ACTIVITY_CLIENT":
            case "CACHED_RECENT":
                return CACHE;
            case "SERVICE":
            case "FOREGROUND_SERVICE":
            case "BOUND_FOREGROUND_SERVICE":
                return SERVICE;
            case "RECEIVER":
            case "TRANSIENT_BACKGROUND":
            case "IMPORTANT_BACKGROUND":
                return BACKGROUND;
            case "TOP":
                return TOP;
            case "LAST_ACTIVITY":
            case "HOME":
            case "BOUND_TOP":
            case "TOP_SLEEPING":
            case "PERSISTENT":
            case "PERSISTENT_UI":
            case "IMPORTANT_FOREGROUND":
                return OTHER;
            default:
                return UNKNOWN;
        }
    }
}
