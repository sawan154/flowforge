package io.flowforge.core.resilience;

import io.flowforge.core.retry.RetryAttempt;
import io.flowforge.core.retry.RetryExecutor;
import io.flowforge.core.retry.RetryResult;
import io.flowforge.core.timeout.TimeoutExecutor;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;

public final class ResilientTaskExecutor {

    private final RetryExecutor retryExecutor;

    private final TimeoutExecutor timeoutExecutor;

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

        Objects.requireNonNull(
                operation,
                "Operation is required"
        );

        Objects.requireNonNull(
                policy,
                "Resilience policy is required"
        );

        if (!policy.retriesEnabled()) {

            return executeOnce(
                    operation,
                    policy
            );
        }

        return retryExecutor.execute(

                () -> timeoutExecutor.execute(
                        operation,
                        policy.timeoutPolicy()
                ),

                policy.retryPolicy(),

                policy.jitterStrategy()
        );
    }

    private <T> RetryResult<T> executeOnce(
            Callable<T> operation,
            ResiliencePolicy policy)
            throws Exception {

        Instant startedAt = Instant.now();

        T result;

        try {

            result = timeoutExecutor.execute(
                    operation,
                    policy.timeoutPolicy()
            );

        } catch (InterruptedException exception) {

            Thread.currentThread().interrupt();

            throw exception;
        }

        Instant completedAt = Instant.now();

        if (completedAt.isBefore(startedAt)) {

            completedAt = startedAt;
        }

        var attempt = new RetryAttempt(
                1,
                startedAt,
                completedAt,
                true,
                null,
                null,
                0
        );

        return new RetryResult<>(
                result,
                List.of(attempt)
        );
    }
}