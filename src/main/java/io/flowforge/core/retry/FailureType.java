package io.flowforge.core.retry;

public enum FailureType {

    RETRYABLE,

    NON_RETRYABLE,

    INTERRUPTED,

    CANCELLED
}