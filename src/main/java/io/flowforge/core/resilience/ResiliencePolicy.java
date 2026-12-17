package io.flowforge.core.resilience;

import io.flowforge.core.retry.JitterStrategy;
import io.flowforge.core.retry.RetryPolicy;
import io.flowforge.core.timeout.TimeoutPolicy;

import java.util.Objects;

public record ResiliencePolicy(

        RetryPolicy retryPolicy,

        TimeoutPolicy timeoutPolicy,

        JitterStrategy jitterStrategy

) {

    public ResiliencePolicy {

        Objects.requireNonNull(
                retryPolicy,
                "Retry policy is required"
        );

        Objects.requireNonNull(
                timeoutPolicy,
                "Timeout policy is required"
        );

        Objects.requireNonNull(
                jitterStrategy,
                "Jitter strategy is required"
        );
    }

    public static ResiliencePolicy disabled() {

        return new ResiliencePolicy(
                RetryPolicy.noRetries(),
                TimeoutPolicy.disabled(),
                JitterStrategy.NONE
        );
    }

    public static ResiliencePolicy defaultPolicy() {

        return new ResiliencePolicy(
                RetryPolicy.defaultPolicy(),
                TimeoutPolicy.ofSeconds(30),
                JitterStrategy.FULL
        );
    }

    public boolean retriesEnabled() {

        return retryPolicy.retriesEnabled();
    }

    public boolean timeoutEnabled() {

        return timeoutPolicy.enabled();
    }

    public boolean resilienceEnabled() {

        return retriesEnabled() || timeoutEnabled();
    }
}