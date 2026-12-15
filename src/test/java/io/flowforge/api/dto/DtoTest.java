
package io.flowforge.api.dto;

import io.flowforge.core.model.*;

import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DtoTest {

    @Test
    void shouldAcceptValidWorkflowRequest() {

        try (ValidatorFactory factory =
                     Validation.buildDefaultValidatorFactory()) {

            var request = new CreateWorkflowRequest(
                    "w1",
                    "Test Workflow",
                    List.of(
                            new TaskRequest(
                                    "t1", "Log Task", "LOG")
                    )
            );

            assertTrue(
                    factory.getValidator()
                            .validate(request)
                            .isEmpty()
            );
        }
    }

    @Test
    void shouldRejectBlankWorkflowId() {

        try (ValidatorFactory factory =
                     Validation.buildDefaultValidatorFactory()) {

            var request = new CreateWorkflowRequest(
                    "",
                    "Test Workflow",
                    List.of(
                            new TaskRequest(
                                    "t1", "Log Task", "LOG")
                    )
            );

            assertFalse(
                    factory.getValidator()
                            .validate(request)
                            .isEmpty()
            );
        }
    }

    @Test
    void shouldRejectInvalidNestedTask() {

        try (ValidatorFactory factory =
                     Validation.buildDefaultValidatorFactory()) {

            var request = new CreateWorkflowRequest(
                    "w1",
                    "Test Workflow",
                    List.of(
                            new TaskRequest(
                                    "t1", "", "LOG")
                    )
            );

            assertFalse(
                    factory.getValidator()
                            .validate(request)
                            .isEmpty()
            );
        }
    }

    @Test
    void shouldRejectEmptyTaskList() {

        try (ValidatorFactory factory =
                     Validation.buildDefaultValidatorFactory()) {

            var request = new CreateWorkflowRequest(
                    "w1",
                    "Test Workflow",
                    List.of()
            );

            assertFalse(
                    factory.getValidator()
                            .validate(request)
                            .isEmpty()
            );
        }
    }

    @Test
    void shouldMapWorkflowDefinitionToResponse() {

        var definition = new WorkflowDefinition(
                "w1",
                "Test Workflow",
                List.of(
                        new TaskDefinition(
                                "t1", "Log Task", "LOG")
                )
        );

        var response = WorkflowResponse.from(definition);

        assertEquals("w1", response.id());
        assertEquals("Test Workflow", response.name());
        assertEquals(1, response.tasks().size());
        assertEquals("LOG", response.tasks().get(0).type());
    }

    @Test
    void shouldMapWorkflowExecutionToResponse() {

        var definition = new WorkflowDefinition(
                "w1",
                "Test Workflow",
                List.of(
                        new TaskDefinition(
                                "t1", "Log Task", "LOG")
                )
        );

        var execution = new WorkflowExecution(definition);

        execution.start();

        var task = execution.getTaskExecutions().get(0);

        task.start();
        task.complete("Success");

        execution.complete();

        var response =
                WorkflowExecutionResponse.from(execution);

        assertEquals(
                execution.getExecutionId(),
                response.executionId());

        assertEquals(
                WorkflowStatus.COMPLETED,
                response.status());

        assertEquals(
                TaskStatus.COMPLETED,
                response.tasks().get(0).status());

        assertEquals(
                "Success",
                response.tasks().get(0).result());
    }
}
