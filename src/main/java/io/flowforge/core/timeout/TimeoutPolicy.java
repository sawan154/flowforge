package io.flowforge.core.timeout;

import java.time.Duration;

public record TimeoutPolicy(long timeoutMs) {

    public static final long MAX_TIMEOUT_MS = 3_600_000L;

    public TimeoutPolicy {

        if (timeoutMs < 0) {

            throw new IllegalArgumentException(
                    "Timeout cannot be negative"
            );
        }

        if (timeoutMs > MAX_TIMEOUT_MS) {

            throw new IllegalArgumentException(
                    "Timeout cannot exceed "
                            + MAX_TIMEOUT_MS
                            + " milliseconds"
            );
        }
    }

    public static TimeoutPolicy disabled() {

        return new TimeoutPolicy(0);
    }

    public static TimeoutPolicy ofMillis(long milliseconds) {

        return new TimeoutPolicy(milliseconds);
    }

    public static TimeoutPolicy ofSeconds(long seconds) {

        if (seconds < 0 ||
                seconds > MAX_TIMEOUT_MS / 1000) {

            throw new IllegalArgumentException(
                    "Invalid timeout in seconds"
            );
        }

        return new TimeoutPolicy(seconds * 1000);
    }

    public boolean enabled() {

        return timeoutMs > 0;
    }

    public Duration asDuration() {

        return Duration.ofMillis(timeoutMs);
    }
}