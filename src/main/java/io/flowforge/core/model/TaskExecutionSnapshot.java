package io.flowforge.core.model;

import java.time.Instant;
import java.util.UUID;

public record TaskExecutionSnapshot(

        UUID executionId,
        TaskDefinition definition,
        TaskStatus status,
        Instant createdAt,
        Instant startedAt,
        Instant completedAt,
        Object result,
        String errorMessage

) {
}
