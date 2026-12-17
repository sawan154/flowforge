package io.flowforge.core.retry;

import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.LongUnaryOperator;

public final class JitterCalculator {

    private final LongUnaryOperator randomGenerator;

    public JitterCalculator() {

        this(bound ->
                ThreadLocalRandom.current()
                        .nextLong(bound)
        );
    }

    JitterCalculator(LongUnaryOperator randomGenerator) {

        this.randomGenerator = Objects.requireNonNull(
                randomGenerator,
                "Random generator is required"
        );
    }

    public long apply(
            long delayMs,
            JitterStrategy strategy) {

        Objects.requireNonNull(
                strategy,
                "Jitter strategy is required"
        );

        if (delayMs < 0 ||
                delayMs > RetryPolicy.MAX_DELAY_MS) {

            throw new IllegalArgumentException(
                    "Invalid jitter delay"
            );
        }

        if (delayMs == 0) {
            return 0;
        }

        return switch (strategy) {

            case NONE -> delayMs;

            case FULL -> fullJitter(delayMs);

            case EQUAL -> equalJitter(delayMs);
        };
    }

    private long fullJitter(long delayMs) {

        return randomGenerator.applyAsLong(
                delayMs + 1
        );
    }

    private long equalJitter(long delayMs) {

        long minimumDelay = delayMs / 2;

        long randomRange =
                delayMs - minimumDelay + 1;

        return minimumDelay
                + randomGenerator.applyAsLong(
                        randomRange
                );
    }
}