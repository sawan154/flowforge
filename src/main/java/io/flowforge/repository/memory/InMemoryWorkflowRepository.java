
package io.flowforge.repository.memory;

import io.flowforge.core.model.WorkflowDefinition;
import io.flowforge.repository.WorkflowRepository;

import org.springframework.stereotype.Repository;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.springframework.context.annotation.Profile;

@Repository
@Profile("!postgres")
public class InMemoryWorkflowRepository
        implements WorkflowRepository {

    private final ConcurrentMap<String, WorkflowDefinition> storage =
            new ConcurrentHashMap<>();

    @Override
    public boolean saveIfAbsent(WorkflowDefinition workflow) {

        return storage.putIfAbsent(
                workflow.id(), workflow) == null;
    }

    @Override
    public Optional<WorkflowDefinition> findById(String id) {

        return Optional.ofNullable(storage.get(id));
    }

    @Override
    public List<WorkflowDefinition> findAll() {

        return storage.values()
                .stream()
                .sorted(Comparator.comparing(
                        WorkflowDefinition::id))
                .toList();
    }

    @Override
    public boolean existsById(String id) {

        return storage.containsKey(id);
    }

    @Override
    public boolean deleteById(String id) {

        return storage.remove(id) != null;
    }
}
