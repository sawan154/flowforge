package io.flowforge.core.executor;

import io.flowforge.core.model.TaskDefinition;

/** Receives a one-based invocation number scoped to one task execution. */
public interface AttemptAwareTaskExecutor extends TaskExecutor {
    Object executeAttempt(TaskDefinition task, int attemptNumber) throws Exception;

    @Override
    default Object execute(TaskDefinition task) throws Exception {
        return executeAttempt(task, 1);
    }
}
