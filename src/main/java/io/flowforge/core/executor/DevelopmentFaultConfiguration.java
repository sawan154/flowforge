package io.flowforge.core.executor;

import io.flowforge.core.exception.NonRetryableTaskException;
import io.flowforge.core.exception.RetryableTaskException;
import io.flowforge.core.model.TaskDefinition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("fault-injection & !prod & !production")
public class DevelopmentFaultConfiguration {
    @Bean
    public AttemptAwareTaskExecutor failTwiceExecutor() {
        return new AttemptAwareTaskExecutor() {
            @Override
            public String getType() {
                return "DEV_FAIL_TWICE";
            }

            @Override
            public Object executeAttempt(TaskDefinition task, int attemptNumber) throws Exception {
                if (attemptNumber <= 2) {
                    throw new RetryableTaskException("Simulated transient failure " + attemptNumber);
                }
                return "Recovered on attempt " + attemptNumber;
            }
        };
    }

    @Bean
    public TaskExecutor permanentFailureExecutor() {
        return new TaskExecutor() {
            @Override
            public String getType() {
                return "DEV_PERMANENT_FAILURE";
            }

            @Override
            public Object execute(TaskDefinition task) throws Exception {
                throw new NonRetryableTaskException("Simulated permanent failure", null);
            }
        };
    }
}
