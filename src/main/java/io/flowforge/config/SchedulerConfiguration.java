package io.flowforge.config;

import io.flowforge.core.concurrency.SharedTaskExecutor;
import io.flowforge.core.engine.ParallelDagScheduler;
import io.flowforge.core.executor.TaskExecutorRegistry;
import io.flowforge.core.graph.WorkflowValidator;
import io.flowforge.core.resilience.ResilientTaskExecutor;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(SchedulerProperties.class)
public class SchedulerConfiguration {

    @Bean(destroyMethod = "close")
    public SharedTaskExecutor sharedTaskExecutor(
            SchedulerProperties properties) {

        return new SharedTaskExecutor(properties);
    }

    @Bean
    public ParallelDagScheduler parallelDagScheduler(
            TaskExecutorRegistry registry,
            SharedTaskExecutor sharedExecutor,
            SchedulerProperties properties,
            WorkflowValidator validator,
            ResilientTaskExecutor resilientExecutor) {

        return new ParallelDagScheduler(
                registry,
                sharedExecutor,
                properties,
                validator,
                resilientExecutor
        );
    }
}