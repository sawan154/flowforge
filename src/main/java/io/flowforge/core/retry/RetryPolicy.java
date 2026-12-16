package io.flowforge.core.retry;

public record RetryPolicy(
        int maxAttempts,
        long initialDelayMs,
        double backoffMultiplier,
        long maxDelayMs
) {

    public static final int MAX_ATTEMPTS = 10;

    public static final long MAX_DELAY_MS = 300_000L;

    public static final double MAX_MULTIPLIER = 10.0;

    public RetryPolicy {

        if (maxAttempts < 1 ||
                maxAttempts > MAX_ATTEMPTS) {

            throw new IllegalArgumentException(
                    "maxAttempts must be between 1 and "
                            + MAX_ATTEMPTS
            );
        }

        if (initialDelayMs < 0 ||
                initialDelayMs > MAX_DELAY_MS) {

            throw new IllegalArgumentException(
                    "Invalid initial delay"
            );
        }

        if (!Double.isFinite(backoffMultiplier) ||
                backoffMultiplier < 1.0 ||
                backoffMultiplier > MAX_MULTIPLIER) {

            throw new IllegalArgumentException(
                    "Backoff multiplier must be between 1 and "
                            + MAX_MULTIPLIER
            );
        }

        if (maxDelayMs < 0 ||
                maxDelayMs > MAX_DELAY_MS) {

            throw new IllegalArgumentException(
                    "Invalid maximum delay"
            );
        }

        if (initialDelayMs > maxDelayMs) {

            throw new IllegalArgumentException(
                    "Initial delay cannot exceed maximum delay"
            );
        }
    }

    public static RetryPolicy noRetries() {

        return new RetryPolicy(
                1,
                0,
                1.0,
                0
        );
    }

    public static RetryPolicy defaultPolicy() {

        return new RetryPolicy(
                3,
                1000,
                2.0,
                10_000
        );
    }

    public boolean retriesEnabled() {

        return maxAttempts > 1;
    }

    public boolean hasAttemptsRemaining(
            int completedAttempts) {

        if (completedAttempts < 0) {

            throw new IllegalArgumentException(
                    "Completed attempts cannot be negative"
            );
        }

        return completedAttempts < maxAttempts;
    }
}