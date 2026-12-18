package io.flowforge.integration;

import io.flowforge.core.async.WorkflowQueue;
import io.flowforge.core.model.*;
import io.flowforge.repository.ExecutionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {"flowforge.async.workers=1", "flowforge.async.queue-capacity=8"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Timeout(20)
class WorkflowDispatcherIntegrationTest {
    @Autowired WorkflowQueue queue;
    @Autowired ExecutionRepository repository;

    private WorkflowExecution dispatch(ExecutionMode mode, String type) throws InterruptedException {
        var definition = new WorkflowDefinition(UUID.randomUUID().toString(), "Async order",
                List.of(new TaskDefinition("A", "Receive", type),
                        new TaskDefinition("B", "Record", "LOG")));
        var run = new WorkflowExecution(definition);
        assertEquals(WorkflowQueue.Admission.ACCEPTED, queue.offer(run, mode));
        long start = System.nanoTime();
        while (System.nanoTime() - start < TimeUnit.SECONDS.toNanos(8)) {
            var saved = repository.findById(run.getExecutionId());
            if (saved.isPresent() && saved.get().isTerminal()) {
                assertEquals(run.getExecutionId(), saved.get().getExecutionId());
                return saved.get();
            }
            Thread.sleep(10);
        }
        throw new AssertionError("No terminal execution saved for " + run.getExecutionId());
    }

    @Test void savesSequentialCompletion() throws Exception {
        assertEquals(WorkflowStatus.COMPLETED, dispatch(ExecutionMode.SEQUENTIAL, "LOG").getStatus());
    }

    @Test void savesParallelCompletion() throws Exception {
        var saved = dispatch(ExecutionMode.PARALLEL, "LOG");
        assertEquals(WorkflowStatus.COMPLETED, saved.getStatus());
        assertTrue(saved.getTaskExecutions().stream().allMatch(t -> t.getAttemptCount() == 1));
    }

    @Test void resolvesAutomaticMode() throws Exception {
        assertEquals(WorkflowStatus.COMPLETED, dispatch(ExecutionMode.AUTO, "LOG").getStatus());
    }

    @Test void savesFailureAndProcessesFollowingJob() throws Exception {
        assertEquals(WorkflowStatus.FAILED, dispatch(ExecutionMode.SEQUENTIAL, "UNKNOWN").getStatus());
        assertEquals(WorkflowStatus.COMPLETED, dispatch(ExecutionMode.SEQUENTIAL, "LOG").getStatus());
    }
}
