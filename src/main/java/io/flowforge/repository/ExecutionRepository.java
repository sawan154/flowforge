
package io.flowforge.repository;

import io.flowforge.core.model.WorkflowExecution;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ExecutionRepository {

    void save(WorkflowExecution execution);

    Optional<WorkflowExecution> findById(UUID executionId);

    List<WorkflowExecution> findByWorkflowId(String workflowId);

    List<WorkflowExecution> findAll();
}
