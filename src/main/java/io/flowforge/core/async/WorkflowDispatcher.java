package io.flowforge.core.async;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/** Owns one queue and a fixed number of virtual worker loops. */
public final class WorkflowDispatcher implements AutoCloseable {
    @FunctionalInterface
    public interface Handler {
        void process(WorkflowQueue.Entry entry) throws InterruptedException;
    }

    private static final System.Logger LOG = System.getLogger(WorkflowDispatcher.class.getName());
    private final WorkflowQueue queue;
    private final Handler handler;
    private final ExecutorService workers;
    private final long drainMillis;
    private final AtomicLong errors = new AtomicLong();
    private volatile boolean stopping;

    public WorkflowDispatcher(WorkflowQueue queue, int workerCount, Duration drainTime, Handler handler) {
        this.queue = Objects.requireNonNull(queue);
        this.handler = Objects.requireNonNull(handler);
        if (workerCount < 1) throw new IllegalArgumentException("Worker count must be positive");
        drainMillis = Objects.requireNonNull(drainTime).toMillis();
        if (drainMillis < 1) throw new IllegalArgumentException("Drain time must be at least 1 ms");
        workers = Executors.newThreadPerTaskExecutor(
                Thread.ofVirtual().name("flowforge-dispatch-", 0).factory());
        try {
            for (int i = 0; i < workerCount; i++) workers.execute(this::consume);
        } catch (RuntimeException | Error failure) {
            stopping = true;
            workers.shutdownNow();
            throw failure;
        }
    }

    private void consume() {
        while (!stopping) {
            WorkflowQueue.Lease lease;
            try {
                lease = queue.take().orElse(null);
            } catch (InterruptedException interrupted) {
                if (stopping) return;
                continue;
            }
            if (lease == null) return;
            try (lease) {
                handler.process(lease.entry());
            } catch (InterruptedException | RuntimeException failure) {
                errors.incrementAndGet();
                LOG.log(System.Logger.Level.ERROR, "Dispatch failed for "
                        + lease.entry().execution().getExecutionId(), failure);
            } finally {
                // A task may restore its interrupt flag. Never pass it to the next workflow.
                Thread.interrupted();
            }
        }
    }

    /** Infrastructure failures, separate from a workflow finishing with FAILED status. */
    public long errorCount() { return errors.get(); }

    public boolean isTerminated() { return workers.isTerminated(); }

    @Override
    public synchronized void close() {
        queue.close();
        workers.shutdown();
        try {
            if (!workers.awaitTermination(drainMillis, TimeUnit.MILLISECONDS)) {
                stopping = true;
                workers.shutdownNow();
                if (!workers.awaitTermination(5, TimeUnit.SECONDS)) {
                    LOG.log(System.Logger.Level.WARNING, "Dispatcher still has active workers");
                }
            }
        } catch (InterruptedException interrupted) {
            stopping = true;
            workers.shutdownNow();
            Thread.currentThread().interrupt();
        }
        if (queue.stats().waiting() > 0) {
            LOG.log(System.Logger.Level.WARNING, "Undispatched workflows at shutdown: " + queue.stats().waiting());
        }
    }
}
