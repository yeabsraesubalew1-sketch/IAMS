package et.edu.dbu.iams.server.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Temporary in-memory login rate limiter keyed by canonical login identifier + remote IP.
 * Resets on server restart and is local to a single application server JVM.
 * Never persists passwords or creates a third account lifecycle state.
 */
public final class LoginThrottle {

    public static final int DEFAULT_MAX_CONSECUTIVE_FAILURES = 5;
    public static final Duration DEFAULT_COOLDOWN_DURATION = Duration.ofSeconds(60);

    private final int maxConsecutiveFailures;
    private final Duration cooldownDuration;
    private final Clock clock;
    private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();

    public LoginThrottle() {
        this(DEFAULT_MAX_CONSECUTIVE_FAILURES, DEFAULT_COOLDOWN_DURATION, Clock.systemUTC());
    }

    public LoginThrottle(int maxConsecutiveFailures, Duration cooldownDuration, Clock clock) {
        if (maxConsecutiveFailures < 1) {
            throw new IllegalArgumentException("maxConsecutiveFailures must be >= 1");
        }
        this.maxConsecutiveFailures = maxConsecutiveFailures;
        this.cooldownDuration = Objects.requireNonNull(cooldownDuration, "cooldownDuration must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public boolean isThrottled(String canonicalIdentifier, String remoteAddr) {
        String key = buildKey(canonicalIdentifier, remoteAddr);
        Instant now = clock.instant();
        Bucket bucket = buckets.get(key);
        if (bucket == null) {
            return false;
        }
        if (bucket.cooldownUntil != null) {
            if (now.isBefore(bucket.cooldownUntil)) {
                return true;
            }
            // Cooldown expired: clear old failure count so user can try again cleanly.
            buckets.remove(key, bucket);
            return false;
        }
        return false;
    }

    /**
     * Records a failed login attempt. Returns {@code true} if this failure reached
     * the threshold and triggered the 60-second cooldown.
     */
    public boolean recordFailure(String canonicalIdentifier, String remoteAddr) {
        String key = buildKey(canonicalIdentifier, remoteAddr);
        Instant now = clock.instant();
        Bucket updated = buckets.compute(key, (k, existing) -> {
            if (existing == null) {
                return new Bucket(1, maxConsecutiveFailures == 1 ? now.plus(cooldownDuration) : null);
            }
            if (existing.cooldownUntil != null) {
                if (now.isBefore(existing.cooldownUntil)) {
                    return existing;
                }
                // Previous cooldown expired; start fresh count = 1.
                return new Bucket(1, maxConsecutiveFailures == 1 ? now.plus(cooldownDuration) : null);
            }
            int nextCount = existing.consecutiveFailures + 1;
            Instant cooldown = nextCount >= maxConsecutiveFailures ? now.plus(cooldownDuration) : null;
            return new Bucket(nextCount, cooldown);
        });
        return updated.cooldownUntil != null;
    }

    public void reset(String canonicalIdentifier, String remoteAddr) {
        buckets.remove(buildKey(canonicalIdentifier, remoteAddr));
    }

    private static String buildKey(String canonicalIdentifier, String remoteAddr) {
        String idPart = canonicalIdentifier == null ? "" : canonicalIdentifier;
        String ipPart = remoteAddr == null ? "unknown" : remoteAddr.trim();
        return idPart + "|" + ipPart;
    }

    private record Bucket(int consecutiveFailures, Instant cooldownUntil) {
    }
}
