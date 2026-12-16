package io.flowforge.core.exception;

import java.util.concurrent.RejectedExecutionException;

public final class ConcurrencyLimitExceededException
        extends RejectedExecutionException {

    public ConcurrencyLimitExceededException(
            String message) {

        super(message);
    }
}
