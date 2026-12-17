package io.flowforge.core.retry;

@FunctionalInterface
public interface RetrySleeper {

    void sleep(long delayMs)
            throws InterruptedException;
}