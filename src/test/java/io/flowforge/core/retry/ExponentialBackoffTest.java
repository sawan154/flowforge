package io.flowforge.core.retry;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ExponentialBackoffTest {

    private final ExponentialBackoff backoff =
            new ExponentialBackoff();

    @Test
    void shouldCalculateFirstRetryDelay() {

        var policy = RetryPolicy.defaultPolicy();

        assertEquals(
                1000,
                backoff.calculateDelayMs(policy, 1)
        );
    }

    @Test
    void shouldCalculateExponentialDelays() {

        var policy = new RetryPolicy(
                6, 1000, 2, 30000
        );

        assertEquals(
                1000,
                backoff.calculateDelayMs(policy, 1)
        );

        assertEquals(
                2000,
                backoff.calculateDelayMs(policy, 2)
        );

        assertEquals(
                4000,
                backoff.calculateDelayMs(policy, 3)
        );

        assertEquals(
                8000,
                backoff.calculateDelayMs(policy, 4)
        );

        assertEquals(
                16000,
                backoff.calculateDelayMs(policy, 5)
        );
    }

    @Test
    void shouldCapMaximumDelay() {

        var policy = new RetryPolicy(
                8, 1000, 2, 10000
        );

        assertEquals(
                10000,
                backoff.calculateDelayMs(policy, 5)
        );

        assertEquals(
                10000,
                backoff.calculateDelayMs(policy, 7)
        );
    }

    @Test
    void shouldSupportConstantBackoff() {

        var policy = new RetryPolicy(
                5, 500, 1.0, 10000
        );

        for (int attempt = 1; attempt < 5; attempt++) {

            assertEquals(
                    500,
                    backoff.calculateDelayMs(
                            policy,
                            attempt
                    )
            );
        }
    }

    @Test
    void shouldSupportFractionalMultiplier() {

        var policy = new RetryPolicy(
                5, 1000, 1.5, 10000
        );

        assertEquals(
                1000,
                backoff.calculateDelayMs(policy, 1)
        );

        assertEquals(
                1500,
                backoff.calculateDelayMs(policy, 2)
        );

        assertEquals(
                2250,
                backoff.calculateDelayMs(policy, 3)
        );

        assertEquals(
                3375,
                backoff.calculateDelayMs(policy, 4)
        );
    }

    @Test
    void shouldSupportZeroDelay() {

        var policy = new RetryPolicy(
                5, 0, 2, 10000
        );

        assertEquals(
                0,
                backoff.calculateDelayMs(policy, 3)
        );
    }

    @Test
    void shouldRejectNullPolicy() {

        assertThrows(
                NullPointerException.class,
                () -> backoff.calculateDelayMs(null, 1)
        );
    }

    @Test
    void shouldRejectZeroAttempt() {

        assertThrows(
                IllegalArgumentException.class,
                () -> backoff.calculateDelayMs(
                        RetryPolicy.defaultPolicy(),
                        0
                )
        );
    }

    @Test
    void shouldRejectNegativeAttempt() {

        assertThrows(
                IllegalArgumentException.class,
                () -> backoff.calculateDelayMs(
                        RetryPolicy.defaultPolicy(),
                        -1
                )
        );
    }

    @Test
    void shouldRejectExhaustedAttempts() {

        assertThrows(
                IllegalArgumentException.class,
                () -> backoff.calculateDelayMs(
                        RetryPolicy.defaultPolicy(),
                        3
                )
        );
    }

    @Test
    void shouldRejectDisabledRetryPolicy() {

        assertThrows(
                IllegalArgumentException.class,
                () -> backoff.calculateDelayMs(
                        RetryPolicy.noRetries(),
                        1
                )
        );
    }

    @Test
    void shouldHandleMaximumConfiguration() {

        var policy = new RetryPolicy(
                10, 300000, 10.0, 300000
        );

        assertEquals(
                300000,
                backoff.calculateDelayMs(policy, 9)
        );
    }
}
