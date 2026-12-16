package io.flowforge.core.retry;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RetryPolicyTest {

    @Test
    void shouldCreateValidPolicy() {

        var policy = new RetryPolicy(
                4, 1000, 2.0, 10000
        );

        assertEquals(4, policy.maxAttempts());
        assertEquals(1000, policy.initialDelayMs());
        assertEquals(2.0, policy.backoffMultiplier());
        assertEquals(10000, policy.maxDelayMs());
    }

    @Test
    void shouldCreateDefaultPolicy() {

        var policy = RetryPolicy.defaultPolicy();

        assertEquals(3, policy.maxAttempts());
        assertEquals(1000, policy.initialDelayMs());
        assertEquals(2.0, policy.backoffMultiplier());
        assertEquals(10000, policy.maxDelayMs());

        assertTrue(policy.retriesEnabled());
    }

    @Test
    void shouldDisableRetries() {

        var policy = RetryPolicy.noRetries();

        assertEquals(1, policy.maxAttempts());
        assertEquals(0, policy.initialDelayMs());

        assertFalse(policy.retriesEnabled());
        assertFalse(policy.hasAttemptsRemaining(1));
    }

    @Test
    void shouldRejectZeroAttempts() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new RetryPolicy(
                        0, 1000, 2, 10000
                )
        );
    }

    @Test
    void shouldRejectNegativeAttempts() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new RetryPolicy(
                        -1, 1000, 2, 10000
                )
        );
    }

    @Test
    void shouldRejectExcessiveAttempts() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new RetryPolicy(
                        11, 1000, 2, 10000
                )
        );
    }

    @Test
    void shouldRejectNegativeInitialDelay() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new RetryPolicy(
                        3, -1, 2, 10000
                )
        );
    }

    @Test
    void shouldRejectInvalidMultiplier() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new RetryPolicy(
                        3, 1000, 0.5, 10000
                )
        );
    }

    @Test
    void shouldRejectNaNMultiplier() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new RetryPolicy(
                        3, 1000, Double.NaN, 10000
                )
        );
    }

    @Test
    void shouldRejectInfiniteMultiplier() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new RetryPolicy(
                        3, 1000,
                        Double.POSITIVE_INFINITY,
                        10000
                )
        );
    }

    @Test
    void shouldRejectExcessiveMultiplier() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new RetryPolicy(
                        3, 1000, 11.0, 10000
                )
        );
    }

    @Test
    void shouldRejectExcessiveMaximumDelay() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new RetryPolicy(
                        3, 1000, 2, 300001
                )
        );
    }

    @Test
    void shouldRejectNegativeMaximumDelay() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new RetryPolicy(
                        3, 0, 2, -1
                )
        );
    }

    @Test
    void shouldRejectInitialDelayAboveMaximum() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new RetryPolicy(
                        3, 5000, 2, 1000
                )
        );
    }

    @Test
    void shouldAllowBoundaryValues() {

        var policy = new RetryPolicy(
                10, 300000, 10.0, 300000
        );

        assertTrue(policy.retriesEnabled());
    }

    @Test
    void shouldTrackRemainingAttempts() {

        var policy = RetryPolicy.defaultPolicy();

        assertTrue(policy.hasAttemptsRemaining(0));
        assertTrue(policy.hasAttemptsRemaining(1));
        assertTrue(policy.hasAttemptsRemaining(2));

        assertFalse(policy.hasAttemptsRemaining(3));
        assertFalse(policy.hasAttemptsRemaining(4));
    }

    @Test
    void shouldRejectNegativeCompletedAttempts() {

        var policy = RetryPolicy.defaultPolicy();

        assertThrows(
                IllegalArgumentException.class,
                () -> policy.hasAttemptsRemaining(-1)
        );
    }

    @Test
    void shouldSupportValueEquality() {

        var first = RetryPolicy.defaultPolicy();

        var second = new RetryPolicy(
                3, 1000, 2.0, 10000
        );

        assertEquals(first, second);
        assertEquals(first.hashCode(), second.hashCode());
    }
}