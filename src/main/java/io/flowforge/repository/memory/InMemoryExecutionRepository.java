
package io.flowforge.repository.memory;

import io.flowforge.core.model.WorkflowExecution;
import io.flowforge.repository.ExecutionRepository;

import org.springframework.stereotype.Repository;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.springframework.context.annotation.Profile;

@Repository
@Profile("!postgres")
public class InMemoryExecutionRepository
        implements ExecutionRepository {

    private final ConcurrentMap<UUID, WorkflowExecution> storage =
            new ConcurrentHashMap<>();

    @Override
    public void save(WorkflowExecution execution) {

        storage.put(
                execution.getExecutionId(),
                execution);
    }

    @Override
    public Optional<WorkflowExecution> findById(
            UUID executionId) {

        return Optional.ofNullable(
                storage.get(executionId));
    }

    @Override
    public List<WorkflowExecution> findByWorkflowId(
            String workflowId) {

        return storage.values()
                .stream()
                .filter(execution ->
                        execution.getDefinition()
                                .id()
                                .equals(workflowId))
                .sorted(Comparator.comparing(
                        WorkflowExecution::getCreatedAt)
                        .reversed())
                .toList();
    }

    @Override
    public List<WorkflowExecution> findAll() {

        return storage.values()
                .stream()
                .sorted(Comparator.comparing(
                        WorkflowExecution::getCreatedAt)
                        .reversed())
                .toList();
    }
}
