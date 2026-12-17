package io.flowforge.core.retry;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RetryDelayCalculatorTest {

    private final RetryDelayCalculator calculator =
            new RetryDelayCalculator();

    private final RetryPolicy policy =
            new RetryPolicy(
                    8,
                    1000,
                    2.0,
                    10000
            );

    @Test
    void shouldCalculateDelayWithoutJitter() {

        assertEquals(
                4000,
                calculator.calculateDelayMs(
                        policy,
                        3,
                        JitterStrategy.NONE
                )
        );
    }

    @Test
    void shouldApplyFullJitterAfterBackoff() {

        var controlled =
                new RetryDelayCalculator(
                        new ExponentialBackoff(),
                        new JitterCalculator(
                                bound -> bound / 2
                        )
                );

        assertEquals(
                2000,
                controlled.calculateDelayMs(
                        policy,
                        3,
                        JitterStrategy.FULL
                )
        );
    }

    @Test
    void shouldApplyEqualJitterAfterBackoff() {

        var controlled =
                new RetryDelayCalculator(
                        new ExponentialBackoff(),
                        new JitterCalculator(
                                bound -> 0
                        )
                );

        assertEquals(
                2000,
                controlled.calculateDelayMs(
                        policy,
                        3,
                        JitterStrategy.EQUAL
                )
        );
    }

    @Test
    void shouldApplyMaximumCapBeforeJitter() {

        var controlled =
                new RetryDelayCalculator(
                        new ExponentialBackoff(),
                        new JitterCalculator(
                                bound -> bound - 1
                        )
                );

        assertEquals(
                10000,
                controlled.calculateDelayMs(
                        policy,
                        7,
                        JitterStrategy.FULL
                )
        );
    }

    @Test
    void shouldApplyEqualJitterToCappedDelay() {

        var controlled =
                new RetryDelayCalculator(
                        new ExponentialBackoff(),
                        new JitterCalculator(
                                bound -> 0
                        )
                );

        assertEquals(
                5000,
                controlled.calculateDelayMs(
                        policy,
                        7,
                        JitterStrategy.EQUAL
                )
        );
    }

    @Test
    void shouldRejectExhaustedRetryAttempts() {

        assertThrows(
                IllegalArgumentException.class,
                () -> calculator.calculateDelayMs(
                        policy,
                        8,
                        JitterStrategy.FULL
                )
        );
    }

    @Test
    void shouldRejectNullPolicy() {

        assertThrows(
                NullPointerException.class,
                () -> calculator.calculateDelayMs(
                        null,
                        1,
                        JitterStrategy.FULL
                )
        );
    }

    @Test
    void shouldRejectNullStrategy() {

        assertThrows(
                NullPointerException.class,
                () -> calculator.calculateDelayMs(
                        policy,
                        1,
                        null
                )
        );
    }

    @Test
    void shouldRejectNullBackoff() {

        assertThrows(
                NullPointerException.class,
                () -> new RetryDelayCalculator(
                        null,
                        new JitterCalculator()
                )
        );
    }

    @Test
    void shouldRejectNullJitterCalculator() {

        assertThrows(
                NullPointerException.class,
                () -> new RetryDelayCalculator(
                        new ExponentialBackoff(),
                        null
                )
        );
    }
}