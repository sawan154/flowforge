package io.flowforge.core.retry;

import io.flowforge.core.exception.NonRetryableTaskException;
import io.flowforge.core.exception.RetryableTaskException;
import io.flowforge.core.exception.WorkflowInterruptedException;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CancellationException;

public final class ExceptionClassifier {

    public FailureType classify(Throwable failure) {

        Objects.requireNonNull(
                failure,
                "Failure is required"
        );

        Set<Throwable> visited =
                Collections.newSetFromMap(
                        new IdentityHashMap<>()
                );

        Throwable current = failure;

        boolean retryable = false;
        boolean nonRetryable = false;
        boolean cancelled = false;

        while (current != null) {

            if (!visited.add(current)) {

                // Stop safely if the cause chain contains a cycle.
                nonRetryable = true;
                break;
            }

            if (current instanceof InterruptedException
                    || current instanceof WorkflowInterruptedException) {

                return FailureType.INTERRUPTED;
            }

            if (current instanceof CancellationException) {

                cancelled = true;
            }

            if (current instanceof NonRetryableTaskException
                    || current instanceof IllegalArgumentException
                    || current instanceof Error) {

                nonRetryable = true;
            }

            if (current instanceof RetryableTaskException) {

                retryable = true;
            }

            current = current.getCause();
        }

        if (cancelled) {
            return FailureType.CANCELLED;
        }

        if (nonRetryable) {
            return FailureType.NON_RETRYABLE;
        }

        if (retryable) {
            return FailureType.RETRYABLE;
        }

        return FailureType.NON_RETRYABLE;
    }

    public boolean isRetryable(Throwable failure) {

        return classify(failure)
                == FailureType.RETRYABLE;
    }
}