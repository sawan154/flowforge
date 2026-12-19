package io.flowforge.config;

import io.flowforge.core.async.WorkflowDispatcher;
import io.flowforge.core.async.WorkflowQueue;
import io.flowforge.core.engine.ExecutionStrategySelector;
import io.flowforge.core.engine.ParallelDagScheduler;
import io.flowforge.core.engine.WorkflowEngine;
import io.flowforge.repository.ExecutionRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

@Configuration(proxyBeanMethods = false)
public class WorkflowDispatcherConfiguration {
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private io.flowforge.service.DurableDispatch durable;

    @Bean
    public WorkflowQueue workflowQueue(@Value("${flowforge.async.queue-capacity:100}") int capacity) {
        return new WorkflowQueue(capacity);
    }

    @Bean(destroyMethod = "close")
    public WorkflowDispatcher workflowDispatcher(
            WorkflowQueue queue, WorkflowEngine sequential, ParallelDagScheduler parallel,
            ExecutionStrategySelector selector, ExecutionRepository executions,
            @Value("${flowforge.async.workers:2}") int workers,
            @Value("${flowforge.async.drain-ms:30000}") long drainMs) {
        return new WorkflowDispatcher(queue, workers, Duration.ofMillis(drainMs), entry -> {
            var run = entry.execution();
            var mode = selector.select(run.getDefinition(), entry.mode());
            if (durable != null && !durable.claim(run.getExecutionId(), mode)) {
                throw new IllegalStateException("Could not claim execution " + run.getExecutionId());
            }
            switch (mode) {
                case SEQUENTIAL -> sequential.executePending(run);
                case PARALLEL -> parallel.executePending(run);
                case AUTO -> throw new IllegalStateException("Unresolved execution mode");
            }
            // Both normal success and task-level failure return a terminal execution.
            // A failed save must never trigger a second execution of side effects.
            if (durable == null || !durable.leased()) executions.save(run);
            else durable.finish(run);
        });
    }
}
