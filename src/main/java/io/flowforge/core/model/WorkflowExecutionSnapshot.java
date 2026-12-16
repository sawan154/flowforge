package io.flowforge.core.model;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record WorkflowExecutionSnapshot(

        UUID executionId,
        WorkflowDefinition definition,
        WorkflowStatus status,
        Instant createdAt,
        Instant startedAt,
        Instant completedAt,
        String errorMessage,
        List<TaskExecutionSnapshot> tasks

) {

    public WorkflowExecutionSnapshot {
        tasks = List.copyOf(tasks);
    }
}
