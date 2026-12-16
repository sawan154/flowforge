package io.flowforge.core.executor;

import io.flowforge.core.model.TaskDefinition;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DelayTaskExecutorTest {

    private TaskDefinition task() {
        return new TaskDefinition(
                "task-1",
                "Delay Task",
                "DELAY"
        );
    }

    @Test
    void shouldReturnCorrectType() {

        var executor = new DelayTaskExecutor(100);

        assertEquals("DELAY", executor.getType());
    }

    @Test
    void shouldExecuteDelayTask() throws Exception {

        var executor = new DelayTaskExecutor(10);

        Object result = executor.execute(task());

        assertEquals("Delayed for 10 ms", result);
    }

    @Test
    void shouldAllowZeroDelay() throws Exception {

        var executor = new DelayTaskExecutor(0);

        Object result = executor.execute(task());

        assertEquals("Delayed for 0 ms", result);
    }

    @Test
    void shouldRejectNegativeDelay() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new DelayTaskExecutor(-1)
        );
    }

    @Test
    void shouldRejectExcessiveDelay() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new DelayTaskExecutor(60_001)
        );
    }

    @Test
    void shouldAllowMaximumDelay() {

        assertDoesNotThrow(() -> {
            new DelayTaskExecutor(60_000);
        });
    }

    @Test
    void shouldPropagateInterruption() {

        var executor = new DelayTaskExecutor(1000);

        Thread.currentThread().interrupt();

        try {
            assertThrows(
                    InterruptedException.class,
                    () -> executor.execute(task())
            );
        } finally {
            Thread.interrupted();
        }
    }
}