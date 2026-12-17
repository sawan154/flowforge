package io.flowforge.core.exception;

public class TaskTimeoutException
        extends NonRetryableTaskException {

    private final long timeoutMs;

    public TaskTimeoutException(
            long timeoutMs,
            Throwable cause) {

        super(
                "Task execution exceeded timeout of "
                        + timeoutMs
                        + " ms",
                cause
        );

        this.timeoutMs = timeoutMs;
    }

    public long getTimeoutMs() {

        return timeoutMs;
    }
}