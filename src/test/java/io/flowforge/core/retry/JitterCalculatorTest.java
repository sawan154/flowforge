package io.flowforge.core.retry;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class JitterCalculatorTest {

    private final JitterCalculator calculator =
            new JitterCalculator();

    @Test
    void shouldPreserveDelayWithoutJitter() {

        assertEquals(
                2000,
                calculator.apply(
                        2000,
                        JitterStrategy.NONE
                )
        );
    }

    @Test
    void shouldReturnZeroForZeroDelay() {

        for (var strategy : JitterStrategy.values()) {

            assertEquals(
                    0,
                    calculator.apply(0, strategy)
            );
        }
    }

    @Test
    void shouldRejectNegativeDelay() {

        assertThrows(
                IllegalArgumentException.class,
                () -> calculator.apply(
                        -1,
                        JitterStrategy.FULL
                )
        );
    }

    @Test
    void shouldRejectExcessiveDelay() {

        assertThrows(
                IllegalArgumentException.class,
                () -> calculator.apply(
                        300001,
                        JitterStrategy.FULL
                )
        );
    }

    @Test
    void shouldRejectNullStrategy() {

        assertThrows(
                NullPointerException.class,
                () -> calculator.apply(1000, null)
        );
    }

    @Test
    void shouldRejectNullRandomGenerator() {

        assertThrows(
                NullPointerException.class,
                () -> new JitterCalculator(null)
        );
    }

    @Test
    void shouldAllowMinimumFullJitter() {

        var controlled =
                new JitterCalculator(bound -> 0);

        assertEquals(
                0,
                controlled.apply(
                        2000,
                        JitterStrategy.FULL
                )
        );
    }

    @Test
    void shouldAllowMaximumFullJitter() {

        var controlled =
                new JitterCalculator(
                        bound -> bound - 1
                );

        assertEquals(
                2000,
                controlled.apply(
                        2000,
                        JitterStrategy.FULL
                )
        );
    }

    @Test
    void shouldAllowMinimumEqualJitter() {

        var controlled =
                new JitterCalculator(bound -> 0);

        assertEquals(
                1000,
                controlled.apply(
                        2000,
                        JitterStrategy.EQUAL
                )
        );
    }

    @Test
    void shouldAllowMaximumEqualJitter() {

        var controlled =
                new JitterCalculator(
                        bound -> bound - 1
                );

        assertEquals(
                2000,
                controlled.apply(
                        2000,
                        JitterStrategy.EQUAL
                )
        );
    }

    @Test
    void shouldHandleOddDelay() {

        var controlled =
                new JitterCalculator(bound -> 0);

        assertEquals(
                500,
                controlled.apply(
                        1001,
                        JitterStrategy.EQUAL
                )
        );
    }

    @Test
    void shouldKeepFullJitterWithinBounds() {

        for (int i = 0; i < 1000; i++) {

            long delay = calculator.apply(
                    4000,
                    JitterStrategy.FULL
            );

            assertTrue(delay >= 0);
            assertTrue(delay <= 4000);
        }
    }

    @Test
    void shouldKeepEqualJitterWithinBounds() {

        for (int i = 0; i < 1000; i++) {

            long delay = calculator.apply(
                    4000,
                    JitterStrategy.EQUAL
            );

            assertTrue(delay >= 2000);
            assertTrue(delay <= 4000);
        }
    }

    @Test
    void shouldSupportMaximumConfiguredDelay() {

        long delay = calculator.apply(
                RetryPolicy.MAX_DELAY_MS,
                JitterStrategy.FULL
        );

        assertTrue(delay >= 0);

        assertTrue(
                delay <= RetryPolicy.MAX_DELAY_MS
        );
    }

    @Test
    void shouldAvoidRandomGeneratorForNone() {

        var controlled =
                new JitterCalculator(bound -> {

                    throw new AssertionError(
                            "Randomness should not be used"
                    );
                });

        assertEquals(
                1000,
                controlled.apply(
                        1000,
                        JitterStrategy.NONE
                )
        );
    }
}