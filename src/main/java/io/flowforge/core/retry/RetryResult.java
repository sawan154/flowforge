package io.flowforge.core.retry;

import java.util.List;
import java.util.Objects;

public record RetryResult<T>(

        T result,

        List<RetryAttempt> attempts

) {

    public RetryResult {

        Objects.requireNonNull(
                attempts,
                "Attempt history is required"
        );

        attempts = List.copyOf(attempts);

        if (attempts.isEmpty()) {

            throw new IllegalArgumentException(
                    "Attempt history cannot be empty"
            );
        }

        if (!attempts.getLast().successful()) {

            throw new IllegalArgumentException(
                    "Final attempt must be successful"
            );
        }
    }

    public int totalAttempts() {

        return attempts.size();
    }

    public int retryCount() {

        return attempts.size() - 1;
    }

    public long totalRetryDelayMs() {

        return attempts.stream()
                .mapToLong(RetryAttempt::retryDelayMs)
                .sum();
    }

    public boolean wasRetried() {

        return attempts.size() > 1;
    }
}