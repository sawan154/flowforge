package io.flowforge.core.retry;

import java.util.Objects;

public final class RetryDelayCalculator {

    private final ExponentialBackoff backoff;

    private final JitterCalculator jitterCalculator;

    public RetryDelayCalculator() {

        this(
                new ExponentialBackoff(),
                new JitterCalculator()
        );
    }

    RetryDelayCalculator(
            ExponentialBackoff backoff,
            JitterCalculator jitterCalculator) {

        this.backoff = Objects.requireNonNull(
                backoff,
                "Backoff calculator is required"
        );

        this.jitterCalculator = Objects.requireNonNull(
                jitterCalculator,
                "Jitter calculator is required"
        );
    }

    public long calculateDelayMs(
            RetryPolicy policy,
            int failedAttempt,
            JitterStrategy strategy) {

        Objects.requireNonNull(
                strategy,
                "Jitter strategy is required"
        );

        long baseDelay =
                backoff.calculateDelayMs(
                        policy,
                        failedAttempt
                );

        return jitterCalculator.apply(
                baseDelay,
                strategy
        );
    }
}