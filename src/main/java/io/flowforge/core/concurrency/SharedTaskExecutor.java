package io.flowforge.core.concurrency;

import io.flowforge.config.SchedulerProperties;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class SharedTaskExecutor
        implements AutoCloseable {

    private static final Logger logger =
            LoggerFactory.getLogger(
                    SharedTaskExecutor.class
            );

    private final BoundedTaskRunner runner;

    private final SchedulerProperties properties;

    private final AtomicBoolean shutdownStarted =
            new AtomicBoolean(false);

    public SharedTaskExecutor(
            SchedulerProperties properties) {

        this.properties = Objects.requireNonNull(
                properties
        );

        this.runner = new BoundedTaskRunner(
                properties.globalConcurrency()
        );

        logger.info(
                "Shared executor initialized with concurrency {}",
                properties.globalConcurrency()
        );
    }

    public <T> Future<T> submit(Callable<T> task)
            throws InterruptedException {

        return runner.submit(task);
    }

    public <T> Future<T> submit(
            Callable<T> task,
            Duration timeout)
            throws InterruptedException {

        return runner.submit(task, timeout);
    }

    public int getActiveTaskCount() {

        return runner.getActiveTaskCount();
    }

    public int getAvailablePermits() {

        return runner.getAvailablePermits();
    }

    public int getPeakConcurrency() {

        return runner.getPeakConcurrency();
    }

    public int getMaxConcurrency() {

        return runner.getMaxConcurrency();
    }

    public boolean isShutdown() {

        return runner.isShutdown();
    }

    public boolean isTerminated() {

        return runner.isTerminated();
    }

    public synchronized boolean shutdownGracefully() {

        if (!shutdownStarted.compareAndSet(
                false,
                true
        )) {

            return runner.isTerminated();
        }

        logger.info(
                "Starting graceful executor shutdown"
        );

        runner.shutdown();

        try {

            boolean terminated =
                    runner.awaitTermination(
                            properties.shutdownTimeout()
                                    .toMillis(),
                            TimeUnit.MILLISECONDS
                    );

            if (terminated) {

                logger.info(
                        "Executor shutdown completed gracefully"
                );

                return true;
            }

            logger.warn(
                    "Graceful shutdown timed out. "
                            + "Interrupting remaining tasks"
            );

            runner.shutdownNow();

            boolean forcedTermination =
                    runner.awaitTermination(
                            properties.forcedShutdownTimeout()
                                    .toMillis(),
                            TimeUnit.MILLISECONDS
                    );

            if (!forcedTermination) {

                logger.error(
                        "Some tasks did not terminate "
                                + "within the shutdown deadline"
                );
            }

            return forcedTermination;

        } catch (InterruptedException exception) {

            runner.shutdownNow();

            Thread.currentThread().interrupt();

            logger.warn(
                    "Executor shutdown interrupted"
            );

            return false;
        }
    }

    @Override
    public void close() {

        shutdownGracefully();
    }
}