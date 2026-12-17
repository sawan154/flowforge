package io.flowforge.core.exception;

public class NonRetryableTaskException
        extends RuntimeException {

    public NonRetryableTaskException(String message) {

        super(message);
    }

    public NonRetryableTaskException(
            String message,
            Throwable cause) {

        super(message, cause);
    }
}
