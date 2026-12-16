package io.flowforge.core.executor;

import io.flowforge.core.model.TaskDefinition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class DelayTaskExecutor implements TaskExecutor {

    private final long delayMs;

    public DelayTaskExecutor(
            @Value("${flowforge.delay.ms:1000}") long delayMs) {

        if (delayMs < 0 || delayMs > 60_000) {
            throw new IllegalArgumentException(
                    "Delay must be between 0 and 60000 milliseconds"
            );
        }

        this.delayMs = delayMs;
    }

    @Override
    public String getType() {
        return "DELAY";
    }

    @Override
    public Object execute(TaskDefinition task)
            throws InterruptedException {

        Thread.sleep(delayMs);

        return "Delayed for " + delayMs + " ms";
    }
}