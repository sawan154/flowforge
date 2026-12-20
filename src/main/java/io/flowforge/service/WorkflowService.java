package io.flowforge.service;

import io.flowforge.core.engine.WorkflowEngine;
import io.flowforge.core.exception.ResourceAlreadyExistsException;
import io.flowforge.core.exception.ResourceNotFoundException;
import io.flowforge.core.graph.WorkflowValidator;
import io.flowforge.core.model.WorkflowDefinition;
import io.flowforge.core.model.WorkflowExecution;
import io.flowforge.repository.ExecutionRepository;
import io.flowforge.repository.WorkflowRepository;
import io.flowforge.core.engine.ExecutionStrategySelector;
import io.flowforge.core.engine.ParallelDagScheduler;
import io.flowforge.core.exception.WorkflowInterruptedException;
import io.flowforge.core.model.ExecutionMode;

import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

@Service
public class WorkflowService {
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private io.flowforge.security.account.WorkflowOwnership ownership;


    private final WorkflowRepository workflowRepository;

    private final ExecutionRepository executionRepository;

    private final WorkflowEngine workflowEngine;

    private final WorkflowValidator workflowValidator;

    private final ParallelDagScheduler parallelScheduler;

    private final ExecutionStrategySelector strategySelector;

    public WorkflowService(
            WorkflowRepository workflowRepository,
            ExecutionRepository executionRepository,
            WorkflowEngine workflowEngine,
            WorkflowValidator workflowValidator,
            ParallelDagScheduler parallelScheduler,
            ExecutionStrategySelector strategySelector) {

        this.workflowRepository = workflowRepository;
        this.executionRepository = executionRepository;
        this.workflowEngine = workflowEngine;
        this.workflowValidator = workflowValidator;
        this.parallelScheduler = parallelScheduler;
        this.strategySelector = strategySelector;
    }

    public WorkflowDefinition createWorkflow(
            WorkflowDefinition workflow) {

        workflowValidator.validate(workflow);

        boolean created
                = ownership == null ? workflowRepository.saveIfAbsent(workflow) : ownership.create(workflow);

        if (!created) {

            throw new ResourceAlreadyExistsException(
                    "Workflow already exists: "
                    + workflow.id()
            );
        }

        return workflow;
    }

    public WorkflowDefinition getWorkflow(String id) {
        if (ownership != null) ownership.checkWorkflow(id);

        return workflowRepository.findById(id)
                .orElseThrow(()
                        -> new ResourceNotFoundException(
                                "Workflow not found: " + id
                        ));
    }

    public List<WorkflowDefinition> getAllWorkflows() {

        if (ownership != null) return ownership.visibleWorkflows();
        return workflowRepository.findAll();
    }

    public WorkflowExecution executeWorkflow(String id) {

        return executeWorkflow(
                id,
                ExecutionMode.SEQUENTIAL
        );
    }

    public WorkflowExecution executeWorkflow(
            String id,
            ExecutionMode requestedMode) {

        WorkflowDefinition definition
                = getWorkflow(id);

        ExecutionMode resolvedMode
                = strategySelector.select(
                        definition,
                        requestedMode
                );

        WorkflowExecution execution
                = switch (resolvedMode) {

            case SEQUENTIAL ->
                workflowEngine.execute(definition);

            case PARALLEL ->
                executeParallel(definition);

            case AUTO ->
                throw new IllegalStateException(
                        "Execution mode was not resolved"
                );
        };

        executionRepository.save(execution);

        return execution;
    }

    private WorkflowExecution executeParallel(
            WorkflowDefinition definition) {

        try {

            return parallelScheduler.execute(definition);

        } catch (InterruptedException exception) {

            Thread.currentThread().interrupt();

            throw new WorkflowInterruptedException(
                    "Workflow execution interrupted: "
                    + definition.id(),
                    exception
            );
        }
    }

    public WorkflowExecution getExecution(
            UUID executionId) {
        if (ownership != null) ownership.checkExecution(executionId);

        return executionRepository.findById(executionId)
                .orElseThrow(()
                        -> new ResourceNotFoundException(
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

        if (ownership != null) return ownership.visibleExecutions();
        return executionRepository.findAll();
    }

    public void deleteWorkflow(String id) {
        if (ownership != null) ownership.requireAdmin();

        if (!workflowRepository.deleteById(id)) {

            throw new ResourceNotFoundException(
                    "Workflow not found: " + id
            );
        }
    }
}
