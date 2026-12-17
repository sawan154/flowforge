package io.flowforge.core.timeout;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

class TimeoutPolicyTest {

    @Test
    void shouldCreateValidTimeout() {

        var policy = new TimeoutPolicy(5000);

        assertEquals(5000, policy.timeoutMs());

        assertTrue(policy.enabled());
    }

    @Test
    void shouldDisableTimeout() {

        var policy = TimeoutPolicy.disabled();

        assertEquals(0, policy.timeoutMs());

        assertFalse(policy.enabled());
    }

    @Test
    void shouldSupportMilliseconds() {

        var policy = TimeoutPolicy.ofMillis(2500);

        assertEquals(2500, policy.timeoutMs());
    }

    @Test
    void shouldSupportSeconds() {

        var policy = TimeoutPolicy.ofSeconds(5);

        assertEquals(5000, policy.timeoutMs());
    }

    @Test
    void shouldConvertToDuration() {

        var policy = TimeoutPolicy.ofSeconds(10);

        assertEquals(
                Duration.ofSeconds(10),
                policy.asDuration()
        );
    }

    @Test
    void shouldRejectNegativeTimeout() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new TimeoutPolicy(-1)
        );
    }

    @Test
    void shouldRejectExcessiveTimeout() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new TimeoutPolicy(
                        TimeoutPolicy.MAX_TIMEOUT_MS + 1
                )
        );
    }

    @Test
    void shouldAllowMaximumTimeout() {

        var policy = new TimeoutPolicy(
                TimeoutPolicy.MAX_TIMEOUT_MS
        );

        assertTrue(policy.enabled());

        assertEquals(
                3_600_000,
                policy.timeoutMs()
        );
    }

    @Test
    void shouldRejectSecondsOverflow() {

        assertThrows(
                IllegalArgumentException.class,
                () -> TimeoutPolicy.ofSeconds(
                        Long.MAX_VALUE
                )
        );
    }

    @Test
    void shouldSupportValueEquality() {

        var first = TimeoutPolicy.ofSeconds(5);

        var second = TimeoutPolicy.ofMillis(5000);

        assertEquals(first, second);

        assertEquals(
                first.hashCode(),
                second.hashCode()
        );
    }
}