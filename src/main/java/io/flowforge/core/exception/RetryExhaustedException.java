package io.flowforge.core.exception;

import io.flowforge.core.retry.RetryAttempt;

import java.util.List;

public class RetryExhaustedException
        extends RuntimeException {

    private final List<RetryAttempt> attempts;

    public RetryExhaustedException(
            String message,
            Throwable cause,
            List<RetryAttempt> attempts) {

        super(message, cause);

        this.attempts = List.copyOf(attempts);
    }

    public List<RetryAttempt> getAttempts() {

        return attempts;
    }

    public int getTotalAttempts() {

        return attempts.size();
    }
}