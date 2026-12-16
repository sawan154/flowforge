package io.flowforge.core.concurrency;

import io.flowforge.core.exception.ConcurrencyLimitExceededException;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public final class BoundedTaskRunner
        implements AutoCloseable {

    private final VirtualThreadTaskRunner runner;

    private final Semaphore semaphore;

    private final int maxConcurrency;

    private final AtomicInteger activeTasks
            = new AtomicInteger();

    private final AtomicInteger peakConcurrency
            = new AtomicInteger();

    private final AtomicBoolean closed
            = new AtomicBoolean(false);

    public BoundedTaskRunner(int maxConcurrency) {

        if (maxConcurrency <= 0) {
            throw new IllegalArgumentException(
                    "Maximum concurrency must be positive"
            );
        }

        this.maxConcurrency = maxConcurrency;

        this.semaphore = new Semaphore(
                maxConcurrency,
                true
        );

        this.runner = new VirtualThreadTaskRunner();
    }

    public <T> Future<T> submit(Callable<T> task)
            throws InterruptedException {

        Objects.requireNonNull(task);

        ensureOpen();

        semaphore.acquire();

        return submitWithPermit(task);
    }

    public <T> Future<T> submit(
            Callable<T> task,
            Duration timeout)
            throws InterruptedException {

        Objects.requireNonNull(task);
        Objects.requireNonNull(timeout);

        if (timeout.isNegative()) {
            throw new IllegalArgumentException(
                    "Timeout cannot be negative"
            );
        }

        ensureOpen();

        boolean acquired = semaphore.tryAcquire(
                timeout.toNanos(),
                TimeUnit.NANOSECONDS
        );

        if (!acquired) {

            throw new ConcurrencyLimitExceededException(
                    "Concurrency limit reached: "
                    + maxConcurrency
            );
        }

        return submitWithPermit(task);
    }

    private <T> Future<T> submitWithPermit(
            Callable<T> task) {

        try {

            ensureOpen();

            FutureTask<T> future = new FutureTask<>(() -> {

                int current = activeTasks.incrementAndGet();

                peakConcurrency.accumulateAndGet(
                        current,
                        Math::max
                );

                try {

                    return task.call();

                } finally {

                    activeTasks.decrementAndGet();
                }
            });

            runner.submit(() -> {

                try {

                    future.run();

                } finally {

                    semaphore.release();
                }
            });

            return future;

        } catch (RuntimeException | Error exception) {

            semaphore.release();

            throw exception;
        }
    }

    public int getMaxConcurrency() {
        return maxConcurrency;
    }

    public int getActiveTaskCount() {
        return activeTasks.get();
    }

    public int getPeakConcurrency() {
        return peakConcurrency.get();
    }

    public int getAvailablePermits() {
        return semaphore.availablePermits();
    }

    public boolean isShutdown() {
        return closed.get();
    }

    private void ensureOpen() {

        if (closed.get()) {

            throw new RejectedExecutionException(
                    "Bounded task runner is closed"
            );
        }
    }

    public void shutdown() {

        closed.set(true);

        runner.shutdown();
    }

    public void shutdownNow() {

        closed.set(true);

        runner.shutdownNow();
    }

    public boolean awaitTermination(
            long timeout,
            TimeUnit unit)
            throws InterruptedException {

        return runner.awaitTermination(timeout, unit);
    }

    public boolean isTerminated() {

        return runner.isTerminated();
    }
    
    @Override
    public void close() {

        closed.set(true);

        runner.close();
    }
}
