package io.flowforge.core.retry;

import java.time.Instant;
import java.util.Objects;

public record RetryAttempt(

        int attemptNumber,

        Instant startedAt,

        Instant completedAt,

        boolean successful,

        FailureType failureType,

        String errorMessage,

        long retryDelayMs

) {

    public RetryAttempt {

        if (attemptNumber < 1) {

            throw new IllegalArgumentException(
                    "Attempt number must be positive"
            );
        }

        Objects.requireNonNull(
                startedAt,
                "Start time is required"
        );

        Objects.requireNonNull(
                completedAt,
                "Completion time is required"
        );

        if (completedAt.isBefore(startedAt)) {

            throw new IllegalArgumentException(
                    "Completion cannot precede start"
            );
        }

        if (retryDelayMs < 0) {

            throw new IllegalArgumentException(
                    "Retry delay cannot be negative"
            );
        }

        if (successful && failureType != null) {

            throw new IllegalArgumentException(
                    "Successful attempt cannot have failure type"
            );
        }

        if (!successful && failureType == null) {

            throw new IllegalArgumentException(
                    "Failed attempt requires failure type"
            );
        }

        if (successful && errorMessage != null) {

            throw new IllegalArgumentException(
                    "Successful attempt cannot have error message"
            );
        }

        if (failureType != FailureType.RETRYABLE
                && retryDelayMs != 0) {

            throw new IllegalArgumentException(
                    "Only retryable failures can have a retry delay"
            );
        }
    }
}
