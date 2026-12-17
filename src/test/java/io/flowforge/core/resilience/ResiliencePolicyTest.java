package io.flowforge.core.resilience;

import io.flowforge.core.retry.JitterStrategy;
import io.flowforge.core.retry.RetryPolicy;
import io.flowforge.core.timeout.TimeoutPolicy;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ResiliencePolicyTest {

    @Test
    void shouldCreateDisabledPolicy() {

        var policy = ResiliencePolicy.disabled();

        assertFalse(policy.retriesEnabled());
        assertFalse(policy.timeoutEnabled());
        assertFalse(policy.resilienceEnabled());

        assertEquals(
                JitterStrategy.NONE,
                policy.jitterStrategy()
        );
    }

    @Test
    void shouldCreateDefaultPolicy() {

        var policy = ResiliencePolicy.defaultPolicy();

        assertTrue(policy.retriesEnabled());
        assertTrue(policy.timeoutEnabled());
        assertTrue(policy.resilienceEnabled());

        assertEquals(
                3,
                policy.retryPolicy().maxAttempts()
        );

        assertEquals(
                30000,
                policy.timeoutPolicy().timeoutMs()
        );

        assertEquals(
                JitterStrategy.FULL,
                policy.jitterStrategy()
        );
    }

    @Test
    void shouldSupportRetryOnlyPolicy() {

        var policy = new ResiliencePolicy(
                RetryPolicy.defaultPolicy(),
                TimeoutPolicy.disabled(),
                JitterStrategy.NONE
        );

        assertTrue(policy.retriesEnabled());

        assertFalse(policy.timeoutEnabled());

        assertTrue(policy.resilienceEnabled());
    }

    @Test
    void shouldSupportTimeoutOnlyPolicy() {

        var policy = new ResiliencePolicy(
                RetryPolicy.noRetries(),
                TimeoutPolicy.ofSeconds(5),
                JitterStrategy.NONE
        );

        assertFalse(policy.retriesEnabled());

        assertTrue(policy.timeoutEnabled());

        assertTrue(policy.resilienceEnabled());
    }

    @Test
    void shouldRejectNullRetryPolicy() {

        assertThrows(
                NullPointerException.class,
                () -> new ResiliencePolicy(
                        null,
                        TimeoutPolicy.disabled(),
                        JitterStrategy.NONE
                )
        );
    }

    @Test
    void shouldRejectNullTimeoutPolicy() {

        assertThrows(
                NullPointerException.class,
                () -> new ResiliencePolicy(
                        RetryPolicy.noRetries(),
                        null,
                        JitterStrategy.NONE
                )
        );
    }

    @Test
    void shouldRejectNullJitterStrategy() {

        assertThrows(
                NullPointerException.class,
                () -> new ResiliencePolicy(
                        RetryPolicy.noRetries(),
                        TimeoutPolicy.disabled(),
                        null
                )
        );
    }

    @Test
    void shouldSupportValueEquality() {

        var first = ResiliencePolicy.defaultPolicy();

        var second = ResiliencePolicy.defaultPolicy();

        assertEquals(first, second);

        assertEquals(
                first.hashCode(),
                second.hashCode()
        );
    }
}