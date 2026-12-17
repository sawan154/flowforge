package io.flowforge.core.model;

import io.flowforge.core.resilience.ResiliencePolicy;
import io.flowforge.core.retry.JitterStrategy;
import io.flowforge.core.retry.RetryPolicy;
import io.flowforge.core.timeout.TimeoutPolicy;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TaskResiliencePolicyTest {

    private ResiliencePolicy customPolicy() {

        return new ResiliencePolicy(

                new RetryPolicy(
                        4,
                        1000,
                        2.0,
                        10000
                ),

                TimeoutPolicy.ofSeconds(5),

                JitterStrategy.FULL
        );
    }

    @Test
    void shouldDisableResilienceForLegacyTask() {

        var task = new TaskDefinition(
                "A",
                "Validate",
                "LOG"
        );

        assertFalse(task.retriesEnabled());

        assertFalse(task.timeoutEnabled());

        assertFalse(task.resilienceEnabled());

        assertEquals(
                ResiliencePolicy.disabled(),
                task.resiliencePolicy()
        );
    }

    @Test
    void shouldDisableResilienceForLegacyDagTask() {

        var task = new TaskDefinition(
                "B",
                "Payment",
                "LOG",
                List.of("A")
        );

        assertTrue(task.hasDependencies());

        assertFalse(task.resilienceEnabled());

        assertEquals(
                List.of("A"),
                task.dependencies()
        );
    }

    @Test
    void shouldCreateResilientTask() {

        var policy = customPolicy();

        var task = new TaskDefinition(
                "B",
                "Inventory",
                "DELAY",
                List.of("A"),
                policy
        );

        assertEquals(
                policy,
                task.resiliencePolicy()
        );

        assertTrue(task.retriesEnabled());

        assertTrue(task.timeoutEnabled());

        assertTrue(task.resilienceEnabled());
    }

    @Test
    void shouldPreserveRetryConfiguration() {

        var task = new TaskDefinition(
                "A",
                "Inventory",
                "DELAY",
                List.of(),
                customPolicy()
        );

        var retryPolicy =
                task.resiliencePolicy().retryPolicy();

        assertEquals(4, retryPolicy.maxAttempts());

        assertEquals(
                1000,
                retryPolicy.initialDelayMs()
        );

        assertEquals(
                2.0,
                retryPolicy.backoffMultiplier()
        );

        assertEquals(
                10000,
                retryPolicy.maxDelayMs()
        );
    }

    @Test
    void shouldPreserveTimeoutConfiguration() {

        var task = new TaskDefinition(
                "A",
                "Inventory",
                "DELAY",
                List.of(),
                customPolicy()
        );

        assertEquals(
                5000,
                task.resiliencePolicy()
                        .timeoutPolicy()
                        .timeoutMs()
        );
    }

    @Test
    void shouldPreserveJitterStrategy() {

        var task = new TaskDefinition(
                "A",
                "Inventory",
                "DELAY",
                List.of(),
                customPolicy()
        );

        assertEquals(
                JitterStrategy.FULL,
                task.resiliencePolicy()
                        .jitterStrategy()
        );
    }

    @Test
    void shouldSupportRetryOnlyTask() {

        var policy = new ResiliencePolicy(
                RetryPolicy.defaultPolicy(),
                TimeoutPolicy.disabled(),
                JitterStrategy.EQUAL
        );

        var task = new TaskDefinition(
                "A",
                "Retry Only",
                "LOG",
                List.of(),
                policy
        );

        assertTrue(task.retriesEnabled());

        assertFalse(task.timeoutEnabled());

        assertTrue(task.resilienceEnabled());
    }

    @Test
    void shouldSupportTimeoutOnlyTask() {

        var policy = new ResiliencePolicy(
                RetryPolicy.noRetries(),
                TimeoutPolicy.ofSeconds(10),
                JitterStrategy.NONE
        );

        var task = new TaskDefinition(
                "A",
                "Timeout Only",
                "DELAY",
                List.of(),
                policy
        );

        assertFalse(task.retriesEnabled());

        assertTrue(task.timeoutEnabled());

        assertTrue(task.resilienceEnabled());
    }

    @Test
    void shouldRejectNullResiliencePolicy() {

        assertThrows(
                NullPointerException.class,
                () -> new TaskDefinition(
                        "A",
                        "Invalid Task",
                        "LOG",
                        List.of(),
                        null
                )
        );
    }

    @Test
    void shouldPreserveDependencyOrder() {

        var task = new TaskDefinition(
                "D",
                "Join Task",
                "LOG",
                List.of("C", "A", "B"),
                customPolicy()
        );

        assertEquals(
                List.of("C", "A", "B"),
                task.dependencies()
        );
    }

    @Test
    void shouldRejectSelfDependencyWithPolicy() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new TaskDefinition(
                        "A",
                        "Invalid Task",
                        "LOG",
                        List.of("A"),
                        customPolicy()
                )
        );
    }

    @Test
    void shouldRejectDuplicateDependenciesWithPolicy() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new TaskDefinition(
                        "B",
                        "Invalid Task",
                        "LOG",
                        List.of("A", "A"),
                        customPolicy()
                )
        );
    }

    @Test
    void shouldProtectDependenciesFromModification() {

        var dependencies =
                new ArrayList<>(List.of("A", "B"));

        var task = new TaskDefinition(
                "C",
                "Inventory",
                "DELAY",
                dependencies,
                customPolicy()
        );

        dependencies.clear();

        assertEquals(
                List.of("A", "B"),
                task.dependencies()
        );

        assertThrows(
                UnsupportedOperationException.class,
                () -> task.dependencies().clear()
        );
    }

    @Test
    void shouldSupportValueEquality() {

        var first = new TaskDefinition(
                "A",
                "Inventory",
                "DELAY",
                List.of(),
                customPolicy()
        );

        var second = new TaskDefinition(
                "A",
                "Inventory",
                "DELAY",
                List.of(),
                customPolicy()
        );

        assertEquals(first, second);

        assertEquals(
                first.hashCode(),
                second.hashCode()
        );
    }

    @Test
    void shouldDistinguishDifferentPolicies() {

        var first = new TaskDefinition(
                "A",
                "Inventory",
                "DELAY",
                List.of(),
                customPolicy()
        );

        var second = new TaskDefinition(
                "A",
                "Inventory",
                "DELAY",
                List.of(),
                ResiliencePolicy.disabled()
        );

        assertNotEquals(first, second);
    }

    @Test
    void shouldPreserveLegacyConstructorEquality() {

        var legacy = new TaskDefinition(
                "A",
                "Inventory",
                "LOG"
        );

        var explicit = new TaskDefinition(
                "A",
                "Inventory",
                "LOG",
                List.of(),
                ResiliencePolicy.disabled()
        );

        assertEquals(legacy, explicit);

        assertEquals(
                legacy.hashCode(),
                explicit.hashCode()
        );
    }

    @Test
    void shouldSupportMixedPoliciesInWorkflow() {

        var first = new TaskDefinition(
                "A",
                "Validate",
                "LOG"
        );

        var second = new TaskDefinition(
                "B",
                "Inventory",
                "DELAY",
                List.of("A"),
                customPolicy()
        );

        var workflow = new WorkflowDefinition(
                "workflow-1",
                "Mixed Policy Workflow",
                List.of(first, second)
        );

        assertFalse(
                workflow.tasks()
                        .get(0)
                        .resilienceEnabled()
        );

        assertTrue(
                workflow.tasks()
                        .get(1)
                        .resilienceEnabled()
        );
    }

    @Test
    void shouldPreservePolicyInTaskExecution() {

        var task = new TaskDefinition(
                "A",
                "Inventory",
                "DELAY",
                List.of(),
                customPolicy()
        );

        var execution = new TaskExecution(task);

        assertEquals(
                customPolicy(),
                execution.getDefinition()
                        .resiliencePolicy()
        );

        assertTrue(
                execution.getDefinition()
                        .retriesEnabled()
        );
    }
}