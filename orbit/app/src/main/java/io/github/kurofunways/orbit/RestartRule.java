package io.github.kurofunways.orbit;

// Per explicit tap. A foreground visit ends the rule, even if the user already left.
final class RestartRule {
    enum Decision { WAIT, RELEASE, INSPECT, RETRY, LIMIT }

    final String pkg;
    final int uid;
    final long installedVersion, requestedAt, created;
    private long firstSeen = -1, nextRetry;
    private volatile int attempts;
    static final int MAX_ATTEMPTS = 3;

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
        return Decision.INSPECT;
    }

    // Only called after two sightings. A cached app can sit in RAM for hours
    // without work and then start a service. Keep the remaining attempts for it.
    Decision inspect(long elapsed, ProcessState state) {
        firstSeen = -1;
        if (state == ProcessState.TOP) return Decision.RELEASE;
        if (!state.canRetry()) {
            nextRetry = elapsed + 15000;
            return Decision.WAIT;
        }
        if (attempts == MAX_ATTEMPTS) return Decision.LIMIT;
        nextRetry = elapsed + (5000L << attempts++);
        return Decision.RETRY;
    }

    boolean checking(long elapsed) { return firstSeen >= 0 && elapsed >= nextRetry; }
    int attempts() { return attempts; }
}
