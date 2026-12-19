package io.flowforge.core.timeout;

import io.flowforge.core.engine.ExecutionObserver;

import io.flowforge.core.exception.TaskTimeoutException;

import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

public final class TimeoutExecutor {


    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private ExecutionObserver observer;

    private final Semaphore permits;

    private final int maxConcurrency;

    public TimeoutExecutor(int maxConcurrency) {

        if (maxConcurrency < 1) {

            throw new IllegalArgumentException(
                    "Maximum concurrency must be positive"
            );
        }

        this.maxConcurrency = maxConcurrency;

        this.permits = new Semaphore(maxConcurrency);
    }

    public <T> T execute(
            Callable<T> operation,
            TimeoutPolicy policy)
            throws Exception {

        Objects.requireNonNull(
                operation,
                "Operation is required"
        );

        Objects.requireNonNull(
                policy,
                "Timeout policy is required"
        );

        checkInterruption();

        if (!policy.enabled()) {

            try {

                return operation.call();

            } catch (InterruptedException exception) {

                Thread.currentThread().interrupt();

                throw exception;
            }
        }

        // One guard per submission. Release before FutureTask publishes a result,
        // or on worker exit if cancellation prevented the callable from starting.
        AtomicBoolean released = new AtomicBoolean();
        Runnable releaseOnce = () -> {
            if (released.compareAndSet(false, true)) {
                permits.release();
            }
        };

        if (!permits.tryAcquire()) {
            throw new RejectedExecutionException("Timeout executor capacity exhausted");
        }

        FutureTask<T> future;
        try {
            future = new FutureTask<>(() -> {
                try {
                    return operation.call();
                } finally {
                    releaseOnce.run();
                }
            });
            Thread.ofVirtual().name("flowforge-timeout-worker").start(() -> {
                try {
                    future.run();
                } finally {
                    releaseOnce.run();
                }
            });
        } catch (RuntimeException | Error failure) {
            releaseOnce.run();
            throw failure;
        }

        try {

            return future.get(
                    policy.timeoutMs(),
                    TimeUnit.MILLISECONDS
            );

        } catch (TimeoutException exception) {

            future.cancel(true);

            if (observer != null) observer.timedOut();
            throw new TaskTimeoutException(
                    policy.timeoutMs(),
                    exception
            );

        } catch (InterruptedException exception) {

            future.cancel(true);

            Thread.currentThread().interrupt();

            throw exception;

        } catch (ExecutionException exception) {

            Throwable cause = exception.getCause();

            if (cause instanceof Exception failure) {

                throw failure;
            }

            if (cause instanceof Error error) {

                throw error;
            }

            throw new IllegalStateException(
                    "Unexpected task execution failure",
                    cause
            );
        }
    }

    public int availablePermits() {

        return permits.availablePermits();
    }

    public int getMaxConcurrency() {

        return maxConcurrency;
    }

    private void checkInterruption()
            throws InterruptedException {

        if (Thread.currentThread().isInterrupted()) {

            throw new InterruptedException(
                    "Thread interrupted before task execution"
            );
        }
    }
}