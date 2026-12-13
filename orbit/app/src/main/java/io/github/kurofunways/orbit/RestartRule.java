package io.github.kurofunways.orbit;

// Per explicit tap. A foreground visit ends the rule, even if the user already left.
final class RestartRule {
    enum Decision { WAIT, RELEASE, RETRY, LIMIT }

    final String pkg;
    final int uid;
    final long installedVersion, requestedAt, created;
    private long firstSeen = -1, nextRetry;
    private int attempts;

    RestartRule(String pkg, int uid, long version, long wallTime, long elapsed) {
        this.pkg = pkg;
        this.uid = uid;
        installedVersion = version;
        requestedAt = wallTime;
        created = elapsed;
    }

    boolean released(long now, long elapsed, Sessions.Entry entry) {
        return elapsed - created >= Sessions.DAY || elapsed < created
                || Math.abs((now - requestedAt) - (elapsed - created)) > 5000
                || (entry != null && entry.last >= requestedAt);
    }

    Decision observe(long now, long elapsed, Sessions.Entry entry, boolean present) {
        if (released(now, elapsed, entry)) return Decision.RELEASE;
        if (!present) {
            firstSeen = -1;
            return Decision.WAIT;
        }
        if (firstSeen < 0) firstSeen = elapsed;
        if (elapsed - firstSeen < 2000 || elapsed < nextRetry) return Decision.WAIT;
        if (attempts == 3) return Decision.LIMIT;
        nextRetry = elapsed + (5000L << attempts++);
        firstSeen = -1;
        return Decision.RETRY;
    }

    boolean checking() { return firstSeen >= 0; }

    // Only admit recognized background processes. Unknown vendor output, TOP,
    // a visible app and system roles must never authorize an automatic stop.
    static boolean background(String output) {
        String line = output.trim();
        if (!line.matches("[0-9]+ +\\([A-Z_]+\\)")) return false;
        String state = line.substring(line.indexOf('(') + 1, line.length() - 1);
        switch (state) {
            case "CACHED_EMPTY":
            case "CACHED_ACTIVITY":
            case "CACHED_ACTIVITY_CLIENT":
            case "CACHED_RECENT":
            case "LAST_ACTIVITY":
            case "SERVICE":
            case "FOREGROUND_SERVICE":
            case "BOUND_FOREGROUND_SERVICE":
            case "RECEIVER":
            case "TRANSIENT_BACKGROUND":
            case "IMPORTANT_BACKGROUND":
                return true;
            default: return false;
        }
    }
}
