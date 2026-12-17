package io.flowforge.config;

import io.flowforge.core.exception.RetryableTaskException;

import io.flowforge.core.resilience.ResiliencePolicy;
import io.flowforge.core.resilience.ResilientTaskExecutor;

import io.flowforge.core.retry.AttemptRecorder;
import io.flowforge.core.retry.ExceptionClassifier;
import io.flowforge.core.retry.JitterStrategy;
import io.flowforge.core.retry.RetryDelayCalculator;
import io.flowforge.core.retry.RetryExecutor;
import io.flowforge.core.retry.RetryPolicy;
import io.flowforge.core.retry.RetrySleeper;

import io.flowforge.core.timeout.TimeoutExecutor;
import io.flowforge.core.timeout.TimeoutPolicy;

import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "flowforge.scheduler.global-concurrency=8",
        "flowforge.scheduler.workflow-concurrency=4"
})
class ResilienceConfigurationTest {

    @Autowired
    private ApplicationContext context;

    @Autowired
    private ExceptionClassifier classifier;

    @Autowired
    private RetryDelayCalculator delayCalculator;

    @Autowired
    private RetrySleeper sleeper;

    @Autowired
    private RetryExecutor retryExecutor;

    @Autowired
    private TimeoutExecutor timeoutExecutor;

    @Autowired
    private ResilientTaskExecutor resilientExecutor;

    @Test
    void shouldRegisterExceptionClassifier() {

        assertNotNull(classifier);

        assertEquals(
                1,
                context.getBeansOfType(
                        ExceptionClassifier.class
                ).size()
        );
    }

    @Test
    void shouldRegisterRetryDelayCalculator() {

        assertNotNull(delayCalculator);

        assertEquals(
                1,
                context.getBeansOfType(
                        RetryDelayCalculator.class
                ).size()
        );
    }

    @Test
    void shouldRegisterRetrySleeper() {

        assertNotNull(sleeper);

        assertEquals(
                1,
                context.getBeansOfType(
                        RetrySleeper.class
                ).size()
        );
    }

    @Test
    void shouldRegisterRetryExecutor() {

        assertNotNull(retryExecutor);

        assertEquals(
                1,
                context.getBeansOfType(
                        RetryExecutor.class
                ).size()
        );
    }

    @Test
    void shouldRegisterTimeoutExecutor() {

        assertNotNull(timeoutExecutor);

        assertEquals(
                1,
                context.getBeansOfType(
                        TimeoutExecutor.class
                ).size()
        );
    }

    @Test
    void shouldRegisterResilientTaskExecutor() {

        assertNotNull(resilientExecutor);

        assertEquals(
                1,
                context.getBeansOfType(
                        ResilientTaskExecutor.class
                ).size()
        );
    }

    @Test
    void shouldUseConfiguredConcurrencyLimit() {

        assertEquals(
                8,
                timeoutExecutor.getMaxConcurrency()
        );
    }

    @Test
    void shouldReuseRetryExecutorSingleton() {

        var first = context.getBean(
                RetryExecutor.class
        );

        var second = context.getBean(
                RetryExecutor.class
        );

        assertSame(first, second);
    }

    @Test
    void shouldReuseTimeoutExecutorSingleton() {

        var first = context.getBean(
                TimeoutExecutor.class
        );

        var second = context.getBean(
                TimeoutExecutor.class
        );

        assertSame(first, second);
    }

    @Test
    void shouldReuseResilientExecutorSingleton() {

        var first = context.getBean(
                ResilientTaskExecutor.class
        );

        var second = context.getBean(
                ResilientTaskExecutor.class
        );

        assertSame(first, second);
    }

    @Test
    void shouldNotRegisterAttemptRecorderAsBean() {

        assertTrue(
                context.getBeansOfType(
                        AttemptRecorder.class
                ).isEmpty()
        );
    }

    @Test
    void shouldExecuteUsingSpringManagedExecutor()
            throws Exception {

        var result = resilientExecutor.execute(
                () -> "SUCCESS",
                ResiliencePolicy.disabled()
        );

        assertEquals(
                "SUCCESS",
                result.result()
        );

        assertEquals(
                1,
                result.totalAttempts()
        );
    }

    @Test
    void shouldRecoverUsingSpringManagedExecutor()
            throws Exception {

        var counter = new AtomicInteger();

        var recorder = new AttemptRecorder();

        var policy = new ResiliencePolicy(
                new RetryPolicy(
                        3,
                        10,
                        2.0,
                        100
                ),
                TimeoutPolicy.ofSeconds(5),
                JitterStrategy.NONE
        );

        var result = resilientExecutor.execute(
                () -> {

                    if (counter.incrementAndGet() < 3) {

                        throw new RetryableTaskException(
                                "Temporary failure"
                        );
                    }

                    return "RECOVERED";
                },
                policy,
                recorder
        );

        assertEquals(
                "RECOVERED",
                result.result()
        );

        assertEquals(3, recorder.size());

        assertEquals(2, recorder.retryCount());

        assertEquals(
                30,
                recorder.totalRetryDelayMs()
        );
    }

    @Test
    void shouldUseVirtualThreadsForTimedOperations()
            throws Exception {

        var policy = new ResiliencePolicy(
                RetryPolicy.noRetries(),
                TimeoutPolicy.ofSeconds(5),
                JitterStrategy.NONE
        );

        var result = resilientExecutor.execute(
                () -> Thread.currentThread().isVirtual(),
                policy
        );

        assertTrue(result.result());
    }

    @Test
    void shouldIsolateIndependentAttemptRecorders()
            throws Exception {

        var first = new AttemptRecorder();

        var second = new AttemptRecorder();

        var policy = new ResiliencePolicy(
                new RetryPolicy(
                        3,
                        0,
                        1.0,
                        0
                ),
                TimeoutPolicy.disabled(),
                JitterStrategy.NONE
        );

        var counter = new AtomicInteger();

        resilientExecutor.execute(
                () -> {

                    if (counter.incrementAndGet() == 1) {

                        throw new RetryableTaskException(
                                "Temporary failure"
                        );
                    }

                    return "FIRST";
                },
                policy,
                first
        );

        resilientExecutor.execute(
                () -> "SECOND",
                policy,
                second
        );

        assertEquals(2, first.size());

        assertEquals(1, second.size());

        assertEquals(1, first.retryCount());

        assertEquals(0, second.retryCount());
    }
}