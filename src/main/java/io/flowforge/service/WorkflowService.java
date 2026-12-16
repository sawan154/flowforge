package io.flowforge.service;

import io.flowforge.core.engine.WorkflowEngine;
import io.flowforge.core.exception.ResourceAlreadyExistsException;
import io.flowforge.core.exception.ResourceNotFoundException;
import io.flowforge.core.graph.WorkflowValidator;
import io.flowforge.core.model.WorkflowDefinition;
import io.flowforge.core.model.WorkflowExecution;
import io.flowforge.repository.ExecutionRepository;
import io.flowforge.repository.WorkflowRepository;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

@Service
public class WorkflowService {

    private final WorkflowRepository workflowRepository;

    private final ExecutionRepository executionRepository;

    private final WorkflowEngine workflowEngine;

    private final WorkflowValidator workflowValidator;

    @Autowired
    public WorkflowService(
            WorkflowRepository workflowRepository,
            ExecutionRepository executionRepository,
            WorkflowEngine workflowEngine,
            WorkflowValidator workflowValidator) {

        this.workflowRepository = workflowRepository;
        this.executionRepository = executionRepository;
        this.workflowEngine = workflowEngine;
        this.workflowValidator = workflowValidator;
    }

    public WorkflowService(
            WorkflowRepository workflowRepository,
            ExecutionRepository executionRepository,
            WorkflowEngine workflowEngine) {

        this(
                workflowRepository,
                executionRepository,
                workflowEngine,
                new WorkflowValidator()
        );
    }

    public WorkflowDefinition createWorkflow(
            WorkflowDefinition workflow) {

        workflowValidator.validate(workflow);

        boolean created =
                workflowRepository.saveIfAbsent(workflow);

        if (!created) {

            throw new ResourceAlreadyExistsException(
                    "Workflow already exists: "
                            + workflow.id()
            );
        }

        return workflow;
    }

    public WorkflowDefinition getWorkflow(String id) {

        return workflowRepository.findById(id)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Workflow not found: " + id
                        ));
    }

    public List<WorkflowDefinition> getAllWorkflows() {

        return workflowRepository.findAll();
    }

    public WorkflowExecution executeWorkflow(String id) {

        WorkflowDefinition definition =
                getWorkflow(id);

        WorkflowExecution execution =
                workflowEngine.execute(definition);

        executionRepository.save(execution);

        return execution;
    }

    public WorkflowExecution getExecution(
            UUID executionId) {

        return executionRepository.findById(executionId)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Execution not found: "
                                        + executionId
                        ));
    }

    public List<WorkflowExecution> getWorkflowExecutions(
            String workflowId) {

        getWorkflow(workflowId);

        return executionRepository
                .findByWorkflowId(workflowId);
    }

    public List<WorkflowExecution> getAllExecutions() {

        return executionRepository.findAll();
    }

    public void deleteWorkflow(String id) {

        if (!workflowRepository.deleteById(id)) {

            throw new ResourceNotFoundException(
                    "Workflow not found: " + id
            );
        }
    }
}