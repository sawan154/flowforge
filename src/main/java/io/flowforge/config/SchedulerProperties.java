package io.flowforge.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "flowforge.scheduler")
public record SchedulerProperties(

        int globalConcurrency,

        int workflowConcurrency,

        Duration shutdownTimeout,

        Duration forcedShutdownTimeout

) {

    public SchedulerProperties {

        if (globalConcurrency <= 0) {

            throw new IllegalArgumentException(
                    "Global concurrency must be positive"
            );
        }

        if (workflowConcurrency <= 0) {

            throw new IllegalArgumentException(
                    "Workflow concurrency must be positive"
            );
        }

        if (workflowConcurrency > globalConcurrency) {

            throw new IllegalArgumentException(
                    "Workflow concurrency cannot exceed "
                            + "global concurrency"
            );
        }

        if (shutdownTimeout == null
                || shutdownTimeout.isNegative()
                || shutdownTimeout.isZero()) {

            throw new IllegalArgumentException(
                    "Shutdown timeout must be positive"
            );
        }

        if (forcedShutdownTimeout == null
                || forcedShutdownTimeout.isNegative()
                || forcedShutdownTimeout.isZero()) {

            throw new IllegalArgumentException(
                    "Forced shutdown timeout must be positive"
            );
        }
    }
}
