package io.flowforge.core.exception;

public class WorkflowInterruptedException
        extends RuntimeException {

    public WorkflowInterruptedException(
            String message,
            Throwable cause) {

        super(message, cause);
    }
}