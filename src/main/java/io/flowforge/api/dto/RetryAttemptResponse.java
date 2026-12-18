package io.flowforge.api.dto;

import io.flowforge.core.retry.FailureType;
import io.flowforge.core.retry.RetryAttempt;

import java.time.Instant;

// Keep internal exception text out of the per-attempt HTTP history.
public record RetryAttemptResponse(
        int attemptNumber,
        Instant startedAt,
        Instant completedAt,
        boolean successful,
        FailureType failureType,
        long retryDelayMs
) {
    static RetryAttemptResponse from(RetryAttempt attempt) {
        return new RetryAttemptResponse(
                attempt.attemptNumber(), attempt.startedAt(), attempt.completedAt(),
                attempt.successful(), attempt.failureType(), attempt.retryDelayMs()
        );
    }
}
