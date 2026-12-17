package io.flowforge.core.retry;

import io.flowforge.core.exception.NonRetryableTaskException;
import io.flowforge.core.exception.RetryableTaskException;
import io.flowforge.core.exception.WorkflowInterruptedException;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

import static org.junit.jupiter.api.Assertions.*;

class ExceptionClassifierTest {

    private final ExceptionClassifier classifier =
            new ExceptionClassifier();

    @Test
    void shouldClassifyRetryableException() {

        var failure = new RetryableTaskException(
                "Temporary failure"
        );

        assertEquals(
                FailureType.RETRYABLE,
                classifier.classify(failure)
        );

        assertTrue(classifier.isRetryable(failure));
    }

    @Test
    void shouldClassifyNonRetryableException() {

        var failure = new NonRetryableTaskException(
                "Permanent failure"
        );

        assertEquals(
                FailureType.NON_RETRYABLE,
                classifier.classify(failure)
        );

        assertFalse(classifier.isRetryable(failure));
    }

    @Test
    void shouldClassifyInterruptedException() {

        var failure = new InterruptedException();

        assertEquals(
                FailureType.INTERRUPTED,
                classifier.classify(failure)
        );

        assertFalse(classifier.isRetryable(failure));
    }

    @Test
    void shouldClassifyWorkflowInterruption() {

        var failure = new WorkflowInterruptedException(
                "Workflow interrupted",
                new InterruptedException()
        );

        assertEquals(
                FailureType.INTERRUPTED,
                classifier.classify(failure)
        );
    }

    @Test
    void shouldClassifyCancellation() {

        var failure = new CancellationException();

        assertEquals(
                FailureType.CANCELLED,
                classifier.classify(failure)
        );

        assertFalse(classifier.isRetryable(failure));
    }

    @Test
    void shouldRejectInvalidArgumentsForRetry() {

        var failure = new IllegalArgumentException(
                "Invalid input"
        );

        assertFalse(classifier.isRetryable(failure));
    }

    @Test
    void shouldDefaultUnknownFailureToNonRetryable() {

        var failure = new RuntimeException(
                "Unexpected failure"
        );

        assertEquals(
                FailureType.NON_RETRYABLE,
                classifier.classify(failure)
        );
    }

    @Test
    void shouldNotAutomaticallyRetryIOException() {

        var failure = new IOException(
                "Unknown IO failure"
        );

        assertFalse(classifier.isRetryable(failure));
    }

    @Test
    void shouldRecognizeWrappedRetryableFailure() {

        var failure = new ExecutionException(
                new RetryableTaskException(
                        "Temporary outage"
                )
        );

        assertTrue(classifier.isRetryable(failure));
    }

    @Test
    void shouldRecognizeCompletionException() {

        var failure = new CompletionException(
                new RetryableTaskException(
                        "Temporary outage"
                )
        );

        assertEquals(
                FailureType.RETRYABLE,
                classifier.classify(failure)
        );
    }

    @Test
    void shouldRecognizeDeeplyNestedFailure() {

        var failure = new RuntimeException(
                new CompletionException(
                        new ExecutionException(
                                new RetryableTaskException(
                                        "Temporary outage"
                                )
                        )
                )
        );

        assertTrue(classifier.isRetryable(failure));
    }

    @Test
    void shouldPrioritizeInterruptionOverRetry() {

        var failure = new RetryableTaskException(
                "Temporary failure",
                new InterruptedException()
        );

        assertEquals(
                FailureType.INTERRUPTED,
                classifier.classify(failure)
        );
    }

    @Test
    void shouldPrioritizeCancellationOverRetry() {

        var failure = new RetryableTaskException(
                "Temporary failure",
                new CancellationException()
        );

        assertEquals(
                FailureType.CANCELLED,
                classifier.classify(failure)
        );
    }

    @Test
    void shouldPrioritizePermanentFailure() {

        var failure = new NonRetryableTaskException(
                "Permanent failure",
                new RetryableTaskException(
                        "Temporary failure"
                )
        );

        assertEquals(
                FailureType.NON_RETRYABLE,
                classifier.classify(failure)
        );
    }

    @Test
    void shouldDetectNestedPermanentFailure() {

        var failure = new RetryableTaskException(
                "Temporary failure",
                new NonRetryableTaskException(
                        "Invalid configuration"
                )
        );

        assertFalse(classifier.isRetryable(failure));
    }

    @Test
    void shouldNeverRetryErrors() {

        var failure = new AssertionError(
                "Unexpected error"
        );

        assertFalse(classifier.isRetryable(failure));
    }

    @Test
    void shouldHandleCyclicExceptionChain() {

        var first = new RuntimeException("First");

        var second = new RuntimeException("Second");

        first.initCause(second);

        second.initCause(first);

        assertEquals(
                FailureType.NON_RETRYABLE,
                classifier.classify(first)
        );
    }

    @Test
    void shouldRejectNullFailure() {

        assertThrows(
                NullPointerException.class,
                () -> classifier.classify(null)
        );
    }

    @Test
    void shouldPreserveRetryableExceptionCause() {

        var cause = new IOException(
                "Connection failure"
        );

        var failure = new RetryableTaskException(
                "Temporary failure",
                cause
        );

        assertSame(cause, failure.getCause());

        assertTrue(classifier.isRetryable(failure));
    }

    @Test
    void shouldProduceConsistentClassification() {

        var failure = new RetryableTaskException(
                "Temporary failure"
        );

        for (int i = 0; i < 1000; i++) {

            assertEquals(
                    FailureType.RETRYABLE,
                    classifier.classify(failure)
            );
        }
    }
}
