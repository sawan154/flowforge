package io.flowforge.core.retry;

import java.util.Objects;

public final class ExponentialBackoff {

    public long calculateDelayMs(
            RetryPolicy policy,
            int failedAttempt) {

        Objects.requireNonNull(
                policy,
                "Retry policy is required"
        );

        if (failedAttempt < 1) {

            throw new IllegalArgumentException(
                    "Failed attempt must be positive"
            );
        }

        if (!policy.hasAttemptsRemaining(failedAttempt)) {

            throw new IllegalArgumentException(
                    "No retry attempts remaining"
            );
        }

        if (policy.initialDelayMs() == 0) {

            return 0;
        }

        double calculatedDelay =
                policy.initialDelayMs()
                        * Math.pow(
                                policy.backoffMultiplier(),
                                failedAttempt - 1
                        );

        double cappedDelay = Math.min(
                calculatedDelay,
                policy.maxDelayMs()
        );

        return Math.round(cappedDelay);
    }
}