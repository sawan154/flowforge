
package io.flowforge.repository;

import io.flowforge.core.model.WorkflowDefinition;

import java.util.List;
import java.util.Optional;

public interface WorkflowRepository {

    boolean saveIfAbsent(WorkflowDefinition workflow);

    Optional<WorkflowDefinition> findById(String id);

    List<WorkflowDefinition> findAll();

    boolean existsById(String id);

    boolean deleteById(String id);
}
