package io.flowforge.repository.jdbc;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Objects;

import io.flowforge.core.resilience.ResiliencePolicy;
import io.flowforge.core.retry.JitterStrategy;
import io.flowforge.core.retry.RetryPolicy;
import io.flowforge.core.timeout.TimeoutPolicy;

final class ResiliencePolicyJdbcMapper {

    private static final int POLICY_COLUMN_COUNT = 6;

    private ResiliencePolicyJdbcMapper() {
    }

    static ResiliencePolicy read(ResultSet rs)
            throws SQLException {

        Objects.requireNonNull(
                rs,
                "ResultSet is required"
        );

        RetryPolicy retryPolicy = new RetryPolicy(
                rs.getInt("max_attempts"),
                rs.getLong("initial_delay_ms"),
                rs.getDouble("backoff_multiplier"),
                rs.getLong("max_delay_ms")
        );

        TimeoutPolicy timeoutPolicy =
                new TimeoutPolicy(
                        rs.getLong("timeout_ms")
                );

        JitterStrategy jitterStrategy =
                JitterStrategy.valueOf(
                        rs.getString("jitter_strategy")
                );

        return new ResiliencePolicy(
                retryPolicy,
                timeoutPolicy,
                jitterStrategy
        );
    }

    static Object[] append(
            Object[] existingArguments,
            ResiliencePolicy policy) {

        Objects.requireNonNull(
                existingArguments,
                "Existing arguments are required"
        );

        Objects.requireNonNull(
                policy,
                "Resilience policy is required"
        );

        int offset = existingArguments.length;

        Object[] arguments = Arrays.copyOf(
                existingArguments,
                offset + POLICY_COLUMN_COUNT
        );

        RetryPolicy retry = policy.retryPolicy();

        arguments[offset] =
                retry.maxAttempts();

        arguments[offset + 1] =
                retry.initialDelayMs();

        arguments[offset + 2] =
                retry.backoffMultiplier();

        arguments[offset + 3] =
                retry.maxDelayMs();

        arguments[offset + 4] =
                policy.timeoutPolicy().timeoutMs();

        arguments[offset + 5] =
                policy.jitterStrategy().name();

        return arguments;
    }
}