package io.flowforge.core.retry;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class AttemptRecorder {

    private final List<RetryAttempt> attempts
            = new ArrayList<>();

    public synchronized void record(
            RetryAttempt attempt) {

        Objects.requireNonNull(
                attempt,
                "Retry attempt is required"
        );

        int expectedNumber = attempts.size() + 1;

        if (attempt.attemptNumber() != expectedNumber) {

            throw new IllegalArgumentException(
                    "Expected attempt number "
                    + expectedNumber
                    + " but received "
                    + attempt.attemptNumber()
            );
        }

        if (!attempts.isEmpty()) {

            RetryAttempt previous = attempts.getLast();

            if (previous.successful()) {

                throw new IllegalStateException(
                        "Cannot record after successful attempt"
                );
            }

            if (previous.failureType()
                    != FailureType.RETRYABLE) {

                throw new IllegalStateException(
                        "Cannot retry a terminal failure"
                );
            }
        }

        attempts.add(attempt);
    }

    public synchronized List<RetryAttempt> snapshot() {

        return List.copyOf(attempts);
    }

    public synchronized int size() {

        return attempts.size();
    }

    public synchronized boolean isEmpty() {

        return attempts.isEmpty();
    }

    public synchronized int retryCount() {

        return Math.max(
                0,
                attempts.size() - 1
        );
    }

    public synchronized long totalRetryDelayMs() {

        return attempts.stream()
                .mapToLong(RetryAttempt::retryDelayMs)
                .sum();
    }

    public synchronized List<RetryAttempt> terminalSnapshot() {

        if (attempts.isEmpty()) {

            return List.of();
        }

        RetryAttempt last = attempts.getLast();

        if (last.retryDelayMs() == 0) {

            return List.copyOf(attempts);
        }

        List<RetryAttempt> terminal
                = new ArrayList<>(attempts);

        terminal.set(
                terminal.size() - 1,
                new RetryAttempt(
                        last.attemptNumber(),
                        last.startedAt(),
                        last.completedAt(),
                        last.successful(),
                        last.failureType(),
                        last.errorMessage(),
                        0
                )
        );

        return List.copyOf(terminal);
    }
}
