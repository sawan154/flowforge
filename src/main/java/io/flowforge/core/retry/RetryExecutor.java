package io.flowforge.core.retry;

import io.flowforge.core.exception.RetryExhaustedException;

import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;

public final class RetryExecutor {

    private final ExceptionClassifier classifier;

    private final RetryDelayCalculator delayCalculator;

    private final RetrySleeper sleeper;

    public RetryExecutor() {

        this(
                new ExceptionClassifier(),
                new RetryDelayCalculator(),
                Thread::sleep
        );
    }

    public RetryExecutor(
            ExceptionClassifier classifier,
            RetryDelayCalculator delayCalculator,
            RetrySleeper sleeper) {

        this.classifier = Objects.requireNonNull(
                classifier,
                "Exception classifier is required"
        );

        this.delayCalculator = Objects.requireNonNull(
                delayCalculator,
                "Delay calculator is required"
        );

        this.sleeper = Objects.requireNonNull(
                sleeper,
                "Retry sleeper is required"
        );
    }

    public <T> RetryResult<T> execute(
            Callable<T> operation,
            RetryPolicy policy,
            JitterStrategy jitterStrategy)
            throws Exception {

        return execute(
                operation,
                policy,
                jitterStrategy,
                new AttemptRecorder()
        );
    }

    public <T> RetryResult<T> execute(
            Callable<T> operation,
            RetryPolicy policy,
            JitterStrategy jitterStrategy,
            AttemptRecorder recorder)
            throws Exception {

        Objects.requireNonNull(
                operation,
                "Operation is required"
        );

        Objects.requireNonNull(
                policy,
                "Retry policy is required"
        );

        Objects.requireNonNull(
                jitterStrategy,
                "Jitter strategy is required"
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

        for (int attempt = 1;
             attempt <= policy.maxAttempts();
             attempt++) {

            checkInterruption();

            Instant startedAt = Instant.now();

            T result;

            try {

                result = operation.call();

            } catch (Exception failure) {

                Instant completedAt =
                        completionTime(startedAt);

                FailureType failureType =
                        classifier.classify(failure);

                boolean shouldRetry =
                        failureType == FailureType.RETRYABLE
                        && policy.hasAttemptsRemaining(attempt);

                long retryDelay = shouldRetry
                        ? delayCalculator.calculateDelayMs(
                                policy,
                                attempt,
                                jitterStrategy
                        )
                        : 0;

                recorder.record(
                        new RetryAttempt(
                                attempt,
                                startedAt,
                                completedAt,
                                false,
                                failureType,
                                failure.getMessage(),
                                retryDelay
                        )
                );

                if (failureType == FailureType.INTERRUPTED) {

                    Thread.currentThread().interrupt();

                    if (failure instanceof
                            InterruptedException interrupted) {

                        throw interrupted;
                    }

                    var interrupted =
                            new InterruptedException(
                                    "Retry operation interrupted"
                            );

                    interrupted.initCause(failure);

                    throw interrupted;
                }

                if (failureType == FailureType.CANCELLED) {

                    if (failure instanceof
                            CancellationException cancelled) {

                        throw cancelled;
                    }

                    var cancelled =
                            new CancellationException(
                                    "Retry operation cancelled"
                            );

                    cancelled.initCause(failure);

                    throw cancelled;
                }

                if (failureType == FailureType.NON_RETRYABLE) {

                    throw failure;
                }

                if (!shouldRetry) {

                    throw new RetryExhaustedException(
                            "Retry attempts exhausted after "
                                    + attempt + " attempts",
                            failure,
                            recorder.snapshot()
                    );
                }

                waitBeforeRetry(retryDelay);

                continue;
            }

            recorder.record(
                    new RetryAttempt(
                            attempt,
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

        throw new IllegalStateException(
                "Unexpected retry execution state"
        );
    }

    private void checkInterruption()
            throws InterruptedException {

        if (Thread.currentThread().isInterrupted()) {

            throw new InterruptedException(
                    "Thread interrupted before execution"
            );
        }
    }

    private void waitBeforeRetry(long delayMs)
            throws InterruptedException {

        checkInterruption();

        if (delayMs == 0) {
            return;
        }

        try {

            sleeper.sleep(delayMs);

        } catch (InterruptedException exception) {

            Thread.currentThread().interrupt();

            throw exception;
        }
    }

    private Instant completionTime(Instant startedAt) {

        Instant now = Instant.now();

        return now.isBefore(startedAt)
                ? startedAt
                : now;
    }
}