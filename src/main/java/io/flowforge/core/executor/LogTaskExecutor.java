
package io.flowforge.core.executor;

import io.flowforge.core.model.TaskDefinition;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public final class LogTaskExecutor implements TaskExecutor {

    private static final Logger logger =
            LoggerFactory.getLogger(LogTaskExecutor.class);

    @Override
    public String getType() {
        return "LOG";
    }

    @Override
    public Object execute(TaskDefinition task) {

        logger.info(
                "Executing task: id={}, name={}",
                task.id(),
                task.name()
        );

        return "Successfully executed: " + task.name();
    }
}
