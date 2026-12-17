package io.flowforge.core.timeout;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(30)
class TimeoutPermitSafetyTest {

    private final TimeoutPolicy policy =
            TimeoutPolicy.ofMillis(5000);

    @Test
    void shouldReleasePermitBeforeReturningSuccess()
            throws Exception {

        TimeoutExecutor executor =
                new TimeoutExecutor(1);

        for (int i = 0; i < 2000; i++) {

            int result = executor.execute(
                    () -> 42,
                    policy
            );

            assertEquals(42, result);

            assertEquals(
                    1,
                    executor.availablePermits(),
                    "Permit unavailable after success at iteration " + i
            );
        }
    }

    @Test
    void shouldReleasePermitBeforePropagatingFailure() {

        TimeoutExecutor executor =
                new TimeoutExecutor(1);

        for (int i = 0; i < 2000; i++) {

            assertThrows(
                    IllegalStateException.class,
                    () -> executor.execute(
                            () -> {
                                throw new IllegalStateException(
                                        "Expected failure"
                                );
                            },
                            policy
                    )
            );

            assertEquals(
                    1,
                    executor.availablePermits(),
                    "Permit unavailable after failure at iteration " + i
            );
        }
    }

    @Test
    void shouldSupportImmediateRetryAfterFailure()
            throws Exception {

        TimeoutExecutor executor =
                new TimeoutExecutor(1);

        for (int i = 0; i < 1000; i++) {

            assertThrows(
                    IllegalArgumentException.class,
                    () -> executor.execute(
                            () -> {
                                throw new IllegalArgumentException(
                                        "First attempt failed"
                                );
                            },
                            policy
                    )
            );

            String result = executor.execute(
                    () -> "RECOVERED",
                    policy
            );

            assertEquals("RECOVERED", result);

            assertEquals(
                    1,
                    executor.availablePermits()
            );
        }
    }

    @Test
    void shouldReleasePermitAfterError() {

        TimeoutExecutor executor =
                new TimeoutExecutor(1);

        assertThrows(
                AssertionError.class,
                () -> executor.execute(
                        () -> {
                            throw new AssertionError(
                                    "Simulated error"
                            );
                        },
                        policy
                )
        );

        assertEquals(
                1,
                executor.availablePermits()
        );
    }

    @Test
    void shouldNeverInflatePermitCount()
            throws Exception {

        TimeoutExecutor executor =
                new TimeoutExecutor(4);

        for (int i = 0; i < 2000; i++) {

            executor.execute(
                    () -> "SUCCESS",
                    policy
            );

            assertEquals(
                    4,
                    executor.availablePermits(),
                    "Incorrect permit count at iteration " + i
            );
        }
    }
}