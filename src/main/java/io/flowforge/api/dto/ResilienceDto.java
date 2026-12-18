package io.flowforge.api.dto;

import io.flowforge.core.resilience.ResiliencePolicy;
import io.flowforge.core.retry.JitterStrategy;
import io.flowforge.core.retry.RetryPolicy;
import io.flowforge.core.timeout.TimeoutPolicy;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

@ValidRetryDelays
public record ResilienceDto(
        @Min(1) @Max(RetryPolicy.MAX_ATTEMPTS) Integer maxAttempts,
        @Min(0) @Max(RetryPolicy.MAX_DELAY_MS) Long initialDelayMs,
        @DecimalMin("1.0") @DecimalMax("10.0") Double backoffMultiplier,
        @Min(0) @Max(RetryPolicy.MAX_DELAY_MS) Long maxDelayMs,
        @Min(0) @Max(TimeoutPolicy.MAX_TIMEOUT_MS) Long timeoutMs,
        JitterStrategy jitterStrategy
) {
    // Treat omitted and null fields alike. A timeout alone never enables retries.
    public ResilienceDto {
        if (maxAttempts == null) maxAttempts = 1;
        RetryPolicy defaults = maxAttempts > 1
                ? RetryPolicy.defaultPolicy() : RetryPolicy.noRetries();
        if (initialDelayMs == null) initialDelayMs = defaults.initialDelayMs();
        if (backoffMultiplier == null) backoffMultiplier = defaults.backoffMultiplier();
        if (maxDelayMs == null) maxDelayMs = defaults.maxDelayMs();
        if (timeoutMs == null) timeoutMs = 0L;
        if (jitterStrategy == null) jitterStrategy = JitterStrategy.NONE;
    }

    public ResiliencePolicy toPolicy() {
        if (initialDelayMs > maxDelayMs) {
            throw new IllegalArgumentException("initialDelayMs cannot exceed maxDelayMs");
        }
        return new ResiliencePolicy(
                new RetryPolicy(maxAttempts, initialDelayMs, backoffMultiplier, maxDelayMs),
                new TimeoutPolicy(timeoutMs), jitterStrategy);
    }

    public static ResilienceDto from(ResiliencePolicy policy) {
        RetryPolicy retry = policy.retryPolicy();
        return new ResilienceDto(retry.maxAttempts(), retry.initialDelayMs(),
                retry.backoffMultiplier(), retry.maxDelayMs(),
                policy.timeoutPolicy().timeoutMs(), policy.jitterStrategy());
    }

    public static ResilienceDto disabled() {
        return from(ResiliencePolicy.disabled());
    }
}
