package io.flowforge.observability;

import io.flowforge.core.engine.ExecutionObserver;
import io.flowforge.core.model.ExecutionMode;
import io.flowforge.core.model.WorkflowExecution;
import io.flowforge.core.model.WorkflowStatus;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;

@Component
public final class ExecutionMetrics implements ExecutionObserver {
    private record Key(ExecutionMode mode, WorkflowStatus outcome) {}
    private record Meters(Counter executions, Timer duration) {}

    private final Map<Key, Meters> meters;
    private final Counter retries;
    private final Counter timeouts;
    private final LongAdder completed = new LongAdder();
    private final LongAdder failed = new LongAdder();
    private static final System.Logger LOG = System.getLogger(ExecutionMetrics.class.getName());

    public ExecutionMetrics(MeterRegistry registry) {
        var index = new HashMap<Key, Meters>();
        for (var mode : List.of(ExecutionMode.SEQUENTIAL, ExecutionMode.PARALLEL)) {
            for (var outcome : List.of(WorkflowStatus.COMPLETED, WorkflowStatus.FAILED, WorkflowStatus.CANCELLED)) {
                String[] tags = {"mode", mode.name(), "outcome", outcome.name()};
                var counter = Counter.builder("flowforge.workflow.executions").tags(tags)
                        .description("Terminal engine executions since process startup").register(registry);
                var timer = Timer.builder("flowforge.workflow.duration").tags(tags)
                        .description("Engine runtime including retries, excluding queue and persistence")
                        .publishPercentileHistogram().register(registry);
                index.put(new Key(mode, outcome), new Meters(counter, timer));
            }
        }
        meters = Map.copyOf(index);
        retries = Counter.builder("flowforge.task.retries")
                .description("Additional attempts in terminal engine executions").register(registry);
        timeouts = Counter.builder("flowforge.task.timeouts")
                .description("Attempts exceeding the configured executor deadline").register(registry);
        Gauge.builder("flowforge.workflow.success.ratio", this, ExecutionMetrics::ratio)
                .description("Completed divided by completed plus failed since startup, zero before any outcomes")
                .register(registry);
    }

    private double ratio() {
        double ok = completed.sum();
        double total = ok + failed.sum();
        return total == 0 ? 0 : ok / total;
    }

    @Override public void finished(WorkflowExecution run, ExecutionMode mode) {
        try {
            var outcome = run.getStatus();
            var pair = meters.get(new Key(mode, outcome));
            if (pair == null) return;
            if (outcome == WorkflowStatus.COMPLETED) completed.increment();
            if (outcome == WorkflowStatus.FAILED) failed.increment();
            pair.executions().increment();
            var elapsed = run.getDuration();
            if (!elapsed.isNegative()) pair.duration().record(elapsed);
            long count = 0;
            for (var task : run.getTaskExecutions()) count += task.getRetryCount();
            if (count > 0) retries.increment(count);
        } catch (RuntimeException error) {
            LOG.log(System.Logger.Level.WARNING, "Could not record execution metrics", error);
        }
    }

    @Override public void timedOut() {
        try {
            timeouts.increment();
        } catch (RuntimeException error) {
            LOG.log(System.Logger.Level.WARNING, "Could not record timeout metric", error);
        }
    }
}
