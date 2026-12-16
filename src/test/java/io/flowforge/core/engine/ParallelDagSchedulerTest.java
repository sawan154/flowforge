package io.flowforge.core.engine;

import io.flowforge.core.exception.WorkflowCycleException;
import io.flowforge.core.executor.TaskExecutor;
import io.flowforge.core.executor.TaskExecutorRegistry;
import io.flowforge.core.model.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(30)
class ParallelDagSchedulerTest {

    @FunctionalInterface
    interface TaskAction {

        Object run(TaskDefinition task)
                throws Exception;
    }

    private ParallelDagScheduler scheduler(
            int concurrency,
            TaskAction action) {

        TaskExecutor executor = new TaskExecutor() {

            @Override
            public String getType() {
                return "TEST";
            }

            @Override
            public Object execute(TaskDefinition task)
                    throws Exception {

                return action.run(task);
            }
        };

        return new ParallelDagScheduler(
                new TaskExecutorRegistry(
                        List.of(executor)
                ),
                concurrency
        );
    }

    private TaskDefinition task(
            String id,
            String... dependencies) {

        return new TaskDefinition(
                id,
                "Task " + id,
                "TEST",
                List.of(dependencies)
        );
    }

    private WorkflowDefinition workflow(
            TaskDefinition... tasks) {

        return new WorkflowDefinition(
                "parallel-workflow",
                "Parallel Test",
                List.of(tasks)
        );
    }

    private TaskExecution findTask(
            WorkflowExecution execution,
            String id) {

        return execution.getTaskExecutions()
                .stream()
                .filter(task ->
                        task.getDefinition().id().equals(id))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void shouldExecuteSingleTask() throws Exception {

        var scheduler = scheduler(4, task -> "Success");

        var result = scheduler.execute(
                workflow(task("A"))
        );

        assertEquals(
                WorkflowStatus.COMPLETED,
                result.getStatus()
        );
    }

    @Test
    void shouldRejectInvalidConcurrency() {

        assertThrows(
                IllegalArgumentException.class,
                () -> scheduler(0, task -> "Success")
        );
    }

    @Test
    void shouldUseVirtualThreads() throws Exception {

        var scheduler = scheduler(
                4,
                task -> Thread.currentThread().isVirtual()
        );

        var result = scheduler.execute(
                workflow(task("A"))
        );

        assertEquals(
                true,
                findTask(result, "A").getResult()
        );
    }

    @Test
    void shouldExecuteIndependentTasksConcurrently()
            throws Exception {

        CountDownLatch started =
                new CountDownLatch(3);

        var scheduler = scheduler(3, task -> {

            started.countDown();

            if (!started.await(5, TimeUnit.SECONDS)) {

                throw new IllegalStateException(
                        "Tasks did not overlap"
                );
            }

            return "Success";
        });

        var result = scheduler.execute(
                workflow(
                        task("A"),
                        task("B"),
                        task("C")
                )
        );

        assertEquals(
                WorkflowStatus.COMPLETED,
                result.getStatus()
        );
    }

    @Test
    void shouldRespectDependencyOrder()
            throws Exception {

        List<String> order =
                new CopyOnWriteArrayList<>();

        var scheduler = scheduler(4, task -> {

            order.add(task.id());

            return "Success";
        });

        scheduler.execute(
                workflow(
                        task("C", "B"),
                        task("B", "A"),
                        task("A")
                )
        );

        assertEquals(
                List.of("A", "B", "C"),
                order
        );
    }

    @Test
    void shouldExecuteDiamondWorkflow()
            throws Exception {

        Set<String> completed =
                ConcurrentHashMap.newKeySet();

        var scheduler = scheduler(4, task -> {

            if (!completed.containsAll(
                    task.dependencies())) {

                throw new IllegalStateException(
                        "Unfinished dependency"
                );
            }

            completed.add(task.id());

            return "Success";
        });

        var result = scheduler.execute(
                workflow(
                        task("A"),
                        task("B", "A"),
                        task("C", "A"),
                        task("D", "B", "C")
                )
        );

        assertEquals(
                WorkflowStatus.COMPLETED,
                result.getStatus()
        );

        assertEquals(4, completed.size());
    }

    @Test
    void shouldRespectMaximumConcurrency()
            throws Exception {

        AtomicInteger active = new AtomicInteger();

        AtomicInteger peak = new AtomicInteger();

        var scheduler = scheduler(3, task -> {

            int current = active.incrementAndGet();

            peak.accumulateAndGet(
                    current,
                    Math::max
            );

            try {

                Thread.sleep(30);

                return "Success";

            } finally {

                active.decrementAndGet();
            }
        });

        List<TaskDefinition> tasks = new ArrayList<>();

        for (int i = 0; i < 30; i++) {

            tasks.add(task("T" + i));
        }

        var result = scheduler.execute(
                new WorkflowDefinition(
                        "bounded",
                        "Bounded Test",
                        tasks
                )
        );

        assertEquals(
                WorkflowStatus.COMPLETED,
                result.getStatus()
        );

        assertTrue(peak.get() <= 3);
        assertEquals(0, active.get());
    }

    @Test
    void shouldScheduleDependentsImmediately()
            throws Exception {

        CountDownLatch dependentStarted =
                new CountDownLatch(1);

        var scheduler = scheduler(3, task -> {

            if (task.id().equals("B")) {

                if (!dependentStarted.await(
                        5, TimeUnit.SECONDS)) {

                    throw new IllegalStateException(
                            "Dynamic scheduling failed"
                    );
                }
            }

            if (task.id().equals("D")) {

                dependentStarted.countDown();
            }

            return "Success";
        });

        var result = scheduler.execute(
                workflow(
                        task("A"),
                        task("B", "A"),
                        task("C", "A"),
                        task("D", "C")
                )
        );

        assertEquals(
                WorkflowStatus.COMPLETED,
                result.getStatus()
        );
    }

    @Test
    void shouldPropagateFailureToDependents()
            throws Exception {

        var scheduler = scheduler(4, task -> {

            if (task.id().equals("A")) {
                throw new RuntimeException("Failure");
            }

            return "Success";
        });

        var result = scheduler.execute(
                workflow(
                        task("A"),
                        task("B", "A"),
                        task("C", "B")
                )
        );

        assertEquals(
                WorkflowStatus.FAILED,
                result.getStatus()
        );

        assertEquals(
                TaskStatus.FAILED,
                findTask(result, "A").getStatus()
        );

        assertEquals(
                TaskStatus.SKIPPED,
                findTask(result, "B").getStatus()
        );

        assertEquals(
                TaskStatus.SKIPPED,
                findTask(result, "C").getStatus()
        );
    }

    @Test
    void shouldContinueIndependentBranches()
            throws Exception {

        var scheduler = scheduler(4, task -> {

            if (task.id().equals("B")) {
                throw new RuntimeException("Failure");
            }

            return "Success";
        });

        var result = scheduler.execute(
                workflow(
                        task("A"),
                        task("B", "A"),
                        task("C", "A"),
                        task("D", "B"),
                        task("E", "C")
                )
        );

        assertEquals(
                TaskStatus.SKIPPED,
                findTask(result, "D").getStatus()
        );

        assertEquals(
                TaskStatus.COMPLETED,
                findTask(result, "E").getStatus()
        );

        assertEquals(
                WorkflowStatus.FAILED,
                result.getStatus()
        );
    }

    @Test
    void shouldWaitForAllDependencies()
            throws Exception {

        AtomicInteger prerequisites =
                new AtomicInteger();

        var scheduler = scheduler(4, task -> {

            if (task.id().equals("C")) {

                if (prerequisites.get() != 2) {
                    throw new IllegalStateException(
                            "Missing prerequisite"
                    );
                }

            } else {

                prerequisites.incrementAndGet();
            }

            return "Success";
        });

        var result = scheduler.execute(
                workflow(
                        task("A"),
                        task("B"),
                        task("C", "A", "B")
                )
        );

        assertEquals(
                WorkflowStatus.COMPLETED,
                result.getStatus()
        );
    }

    @Test
    void shouldRejectCircularWorkflow() {

        var scheduler = scheduler(4, task -> "Success");

        assertThrows(
                WorkflowCycleException.class,
                () -> scheduler.execute(
                        workflow(
                                task("A", "B"),
                                task("B", "A")
                        )
                )
        );
    }

    @Test
    void shouldExecuteEachTaskOncePerRun()
            throws Exception {

        ConcurrentMap<String, Integer> counts =
                new ConcurrentHashMap<>();

        var scheduler = scheduler(4, task -> {

            counts.merge(
                    task.id(),
                    1,
                    Integer::sum
            );

            return "Success";
        });

        var result = scheduler.execute(
                workflow(
                        task("A"),
                        task("B", "A"),
                        task("C", "A"),
                        task("D", "B", "C")
                )
        );

        assertEquals(
                WorkflowStatus.COMPLETED,
                result.getStatus()
        );

        assertEquals(4, counts.size());

        assertTrue(
                counts.values()
                        .stream()
                        .allMatch(count -> count == 1)
        );
    }

    @Test
    void shouldCollectMultipleFailures()
            throws Exception {

        var scheduler = scheduler(4, task -> {

            if (task.id().equals("B")
                    || task.id().equals("C")) {

                throw new RuntimeException("Failure");
            }

            return "Success";
        });

        var result = scheduler.execute(
                workflow(
                        task("A"),
                        task("B", "A"),
                        task("C", "A"),
                        task("D", "B", "C")
                )
        );

        assertEquals(
                WorkflowStatus.FAILED,
                result.getStatus()
        );

        assertTrue(
                result.getErrorMessage().contains("B, C")
        );

        assertTrue(result.allTasksTerminal());
    }

    @Test
    void shouldSupportSingleWorkerExecution()
            throws Exception {

        var scheduler = scheduler(1, task -> "Success");

        var result = scheduler.execute(
                workflow(
                        task("A"),
                        task("B", "A"),
                        task("C", "A"),
                        task("D", "B", "C")
                )
        );

        assertEquals(
                WorkflowStatus.COMPLETED,
                result.getStatus()
        );

        assertTrue(result.allTasksTerminal());
    }

    @Test
    void shouldProcessLargeParallelWorkflow()
            throws Exception {

        AtomicInteger completed = new AtomicInteger();

        var scheduler = scheduler(8, task -> {

            completed.incrementAndGet();

            return "Success";
        });

        List<TaskDefinition> tasks =
                new ArrayList<>();

        tasks.add(task("ROOT"));

        for (int i = 0; i < 1000; i++) {

            tasks.add(task("T" + i, "ROOT"));
        }

        var result = scheduler.execute(
                new WorkflowDefinition(
                        "large-parallel",
                        "Large Parallel Workflow",
                        tasks
                )
        );

        assertEquals(
                WorkflowStatus.COMPLETED,
                result.getStatus()
        );

        assertEquals(1001, completed.get());
        assertTrue(result.allTasksTerminal());
    }
}