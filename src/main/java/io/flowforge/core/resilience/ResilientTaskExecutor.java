package io.flowforge.core.resilience;

import io.flowforge.core.retry.AttemptRecorder;
import io.flowforge.core.retry.ExceptionClassifier;
import io.flowforge.core.retry.RetryAttempt;
import io.flowforge.core.retry.RetryExecutor;
import io.flowforge.core.retry.RetryResult;
import io.flowforge.core.timeout.TimeoutExecutor;

import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.Callable;

public final class ResilientTaskExecutor {

    private final RetryExecutor retryExecutor;

    private final TimeoutExecutor timeoutExecutor;

    private final ExceptionClassifier classifier =
            new ExceptionClassifier();

    public ResilientTaskExecutor(
            RetryExecutor retryExecutor,
            TimeoutExecutor timeoutExecutor) {

        this.retryExecutor = Objects.requireNonNull(
                retryExecutor,
                "Retry executor is required"
        );

        this.timeoutExecutor = Objects.requireNonNull(
                timeoutExecutor,
                "Timeout executor is required"
        );
    }

    public <T> RetryResult<T> execute(
            Callable<T> operation,
            ResiliencePolicy policy)
            throws Exception {

        return execute(
                operation,
                policy,
                new AttemptRecorder()
        );
    }

    public <T> RetryResult<T> execute(
            Callable<T> operation,
            ResiliencePolicy policy,
            AttemptRecorder recorder)
            throws Exception {

        Objects.requireNonNull(
                operation,
                "Operation is required"
        );

        Objects.requireNonNull(
                policy,
                "Resilience policy is required"
        );

        Objects.requireNonNull(
                recorder,
                "Attempt recorder is required"
        );

        if (!recorder.isEmpty()) {

            throw new IllegalArgumentException(
                    "A fresh attempt recorder is required"
            );
        }

        if (Thread.currentThread().isInterrupted()) {

            throw new InterruptedException(
                    "Thread interrupted before execution"
            );
        }

        if (!policy.retriesEnabled()) {

            return executeOnce(
                    operation,
                    policy,
                    recorder
            );
        }

        return retryExecutor.execute(

                () -> timeoutExecutor.execute(
                        operation,
                        policy.timeoutPolicy()
                ),

                policy.retryPolicy(),

                policy.jitterStrategy(),

                recorder
        );
    }

    private <T> RetryResult<T> executeOnce(
            Callable<T> operation,
            ResiliencePolicy policy,
            AttemptRecorder recorder)
            throws Exception {

        Instant startedAt = Instant.now();

        T result;

        try {

            result = timeoutExecutor.execute(
                    operation,
                    policy.timeoutPolicy()
            );

        } catch (Exception failure) {

            var failureType =
                    classifier.classify(failure);

            recorder.record(
                    new RetryAttempt(
                            1,
                            startedAt,
                            completionTime(startedAt),
                            false,
                            failureType,
                            failure.getMessage(),
                            0
                    )
            );

            if (failureType ==
                    io.flowforge.core.retry.FailureType.INTERRUPTED) {

                Thread.currentThread().interrupt();
            }

            throw failure;
        }

        recorder.record(
                new RetryAttempt(
                        1,
                        startedAt,
                        completionTime(startedAt),
                        true,
                        null,
                        null,
                        0
                )
        );

        return new RetryResult<>(
                result,
                recorder.snapshot()
        );
    }

    private Instant completionTime(Instant startedAt) {

        Instant now = Instant.now();

        return now.isBefore(startedAt)
                ? startedAt
                : now;
    }
}