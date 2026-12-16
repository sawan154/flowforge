package io.flowforge.core.concurrency;

import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

public final class VirtualThreadTaskRunner
        implements AutoCloseable {

    private final ExecutorService executor;

    public VirtualThreadTaskRunner() {

        ThreadFactory factory = Thread.ofVirtual()
                .name("flowforge-worker-", 0)
                .factory();

        this.executor
                = Executors.newThreadPerTaskExecutor(factory);
    }

    public <T> Future<T> submit(Callable<T> task) {

        Objects.requireNonNull(
                task,
                "Task cannot be null"
        );

        return executor.submit(task);
    }

    public Future<?> submit(Runnable task) {

        Objects.requireNonNull(
                task,
                "Task cannot be null"
        );

        return executor.submit(task);
    }

    public <T> CompletableFuture<T> submitAsync(
            Callable<T> task) {

        Objects.requireNonNull(
                task,
                "Task cannot be null"
        );

        return CompletableFuture.supplyAsync(() -> {

            try {

                return task.call();

            } catch (InterruptedException exception) {

                Thread.currentThread().interrupt();

                throw new CompletionException(exception);

            } catch (Exception exception) {

                throw new CompletionException(exception);
            }

        }, executor);
    }

    public boolean isShutdown() {
        return executor.isShutdown();
    }

    public boolean isTerminated() {
        return executor.isTerminated();
    }

    public void shutdown() {
        executor.shutdown();
    }

    public boolean awaitTermination(
            long timeout,
            TimeUnit unit)
            throws InterruptedException {

        return executor.awaitTermination(timeout, unit);
    }

    public void shutdownNow() {
        executor.shutdownNow();
    }

    @Override
    public void close() {
        executor.close();
    }
}
