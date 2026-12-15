
package io.flowforge.core.executor;

import io.flowforge.core.model.TaskDefinition;

public interface TaskExecutor {

    String getType();

    Object execute(TaskDefinition task) throws Exception;
}

