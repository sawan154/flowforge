package io.flowforge.config;

import io.flowforge.core.resilience.ResilientTaskExecutor;

import io.flowforge.core.retry.ExceptionClassifier;
import io.flowforge.core.retry.RetryDelayCalculator;
import io.flowforge.core.retry.RetryExecutor;
import io.flowforge.core.retry.RetrySleeper;

import io.flowforge.core.timeout.TimeoutExecutor;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class ResilienceConfiguration {

    @Bean
    public ExceptionClassifier exceptionClassifier() {

        return new ExceptionClassifier();
    }

    @Bean
    public RetryDelayCalculator retryDelayCalculator() {

        return new RetryDelayCalculator();
    }

    @Bean
    public RetrySleeper retrySleeper() {

        return Thread::sleep;
    }

    @Bean
    public RetryExecutor retryExecutor(
            ExceptionClassifier classifier,
            RetryDelayCalculator delayCalculator,
            RetrySleeper sleeper) {

        return new RetryExecutor(
                classifier,
                delayCalculator,
                sleeper
        );
    }

    @Bean
    public TimeoutExecutor timeoutExecutor(
            @Value("${flowforge.scheduler.global-concurrency:16}")
            int maxConcurrency) {

        return new TimeoutExecutor(maxConcurrency);
    }

    @Bean
    public ResilientTaskExecutor resilientTaskExecutor(
            RetryExecutor retryExecutor,
            TimeoutExecutor timeoutExecutor) {

        return new ResilientTaskExecutor(
                retryExecutor,
                timeoutExecutor
        );
    }
}
