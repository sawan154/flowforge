package io.flowforge.core.async;

import io.flowforge.core.model.ExecutionMode;
import io.flowforge.core.model.WorkflowExecution;
import io.flowforge.core.model.WorkflowStatus;
import io.flowforge.core.model.WorkflowExecutionSnapshot;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Process-local FIFO. Capacity limits waiting entries. Dispatcher workers bound active work.
 * After acceptance the submitter must leave execution state transitions to the worker.
 * No persistence, retries or task execution happen while holding the queue lock.
 */
public final class WorkflowQueue implements AutoCloseable {
    public enum Admission { ACCEPTED, FULL, DUPLICATE, CLOSED, NOT_PENDING }

    public record Entry(WorkflowExecution execution, ExecutionMode mode) {
        public Entry {
            Objects.requireNonNull(execution, "Execution is required");
            Objects.requireNonNull(mode, "Execution mode is required");
        }
    }

    public record Stats(int capacity, int waiting, int active, boolean closed) {}

    private final int capacity;
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition available = lock.newCondition();
    private final LinkedHashMap<UUID, Entry> waiting = new LinkedHashMap<>();
    private final LinkedHashMap<UUID, Entry> active = new LinkedHashMap<>();
    private final Set<UUID> saving = new HashSet<>();
    private boolean closed;

    public WorkflowQueue(int capacity) {
        if (capacity < 1) throw new IllegalArgumentException("Queue capacity must be positive");
        this.capacity = capacity;
    }

    /** Returns immediately on saturation. A duplicate ID takes precedence over FULL. */
    public Admission offer(WorkflowExecution execution, ExecutionMode mode) {
        return offerAfterSave(execution, mode, () -> {});
    }

    /**
     * Reserve capacity before saving, then publish in save-completion order.
     * A save must return only after its writes are committed. It runs outside the lock.
     * Closing stops new reservations and drains those already in progress.
     */
    public Admission offerAfterSave(WorkflowExecution execution, ExecutionMode mode, Runnable save) {
        Objects.requireNonNull(save, "Save callback is required");
        Entry entry = new Entry(execution, mode);
        UUID id = execution.getExecutionId();
        lock.lock();
        try {
            if (closed) return Admission.CLOSED;
            if (waiting.containsKey(id) || active.containsKey(id) || saving.contains(id)) {
                return Admission.DUPLICATE;
            }
            if (execution.getStatus() != WorkflowStatus.PENDING) return Admission.NOT_PENDING;
            if (waiting.size() + saving.size() >= capacity) return Admission.FULL;
            saving.add(id);
        } finally {
            lock.unlock();
        }

        boolean saved = false;
        try {
            save.run();
            saved = true;
        } finally {
            lock.lock();
            try {
                saving.remove(id);
                if (saved) waiting.put(id, entry);
                if (closed && saving.isEmpty()) available.signalAll();
                else if (saved) available.signal();
            } finally {
                lock.unlock();
            }
        }
        return Admission.ACCEPTED;
    }

    /** Snapshot outside the queue lock so polling never holds it while waiting for a task. */
    public Optional<WorkflowExecutionSnapshot> activeSnapshot(UUID id) {
        Objects.requireNonNull(id, "Execution ID is required");
        Entry entry;
        lock.lock();
        try {
            entry = active.get(id);
        } finally {
            lock.unlock();
        }
        return entry == null ? Optional.empty() : Optional.of(entry.execution().snapshot());
    }

    public enum Cancellation { SAVED, REQUESTED, INACTIVE }

    /** Reserve a waiting slot during commit. A failed save restores the original pending run. */
    public Cancellation cancel(UUID id, java.util.function.Consumer<WorkflowExecution> save) {
        Objects.requireNonNull(id);
        Objects.requireNonNull(save);
        Entry queued;
        Entry running;
        lock.lock();
        try {
            queued = waiting.remove(id);
            if (queued != null) saving.add(id);
            running = active.get(id);
        } finally {
            lock.unlock();
        }
        if (queued == null) {
            return running != null && running.execution().requestCancellation()
                    ? Cancellation.REQUESTED : Cancellation.INACTIVE;
        }
        boolean committed = false;
        try {
            var state = queued.execution().snapshot();
            var tasks = state.tasks().stream().map(t -> io.flowforge.core.model.TaskExecution.restore(
                    t.executionId(), t.definition(), t.createdAt(), t.status(), t.startedAt(),
                    t.completedAt(), t.result(), t.errorMessage(), t.attempts())).toList();
            var copy = WorkflowExecution.restore(id, state.definition(), tasks, state.createdAt(),
                    state.status(), state.startedAt(), state.completedAt(), state.errorMessage());
            copy.requestCancellation();
            copy.finishCancellation();
            save.accept(copy);
            committed = true;
            return Cancellation.SAVED;
        } finally {
            lock.lock();
            try {
                saving.remove(id);
                if (!committed) waiting.putFirst(id, queued);
                available.signalAll();
            } finally {
                lock.unlock();
            }
        }
    }

    /** Slots available for new admissions, accounting for in-flight persistence. */
    public int availableSlots() {
        lock.lock();
        try {
            return closed ? 0 : capacity - waiting.size() - saving.size();
        } finally {
            lock.unlock();
        }
    }

    public int reservations() {
        lock.lock();
        try {
            return saving.size();
        } finally {
            lock.unlock();
        }
    }

    /** Empty only after closure and draining. Workers must close each lease in try-with-resources. */
    public Optional<Lease> take() throws InterruptedException {
        lock.lockInterruptibly();
        try {
            while (waiting.isEmpty() && (!closed || !saving.isEmpty())) available.await();
            var next = waiting.pollFirstEntry();
            if (next == null) return Optional.empty();
            active.put(next.getKey(), next.getValue());
            return Optional.of(new Lease(next.getValue()));
        } finally {
            lock.unlock();
        }
    }

    /** Only removes waiting entries. The caller owns cancellation and persistence. */
    public Optional<Entry> removeWaiting(UUID id) {
        Objects.requireNonNull(id, "Execution ID is required");
        lock.lock();
        try {
            return Optional.ofNullable(waiting.remove(id));
        } finally {
            lock.unlock();
        }
    }

    public Stats stats() {
        lock.lock();
        try {
            return new Stats(capacity, waiting.size(), active.size(), closed);
        } finally {
            lock.unlock();
        }
    }

    /** Stop admission and wake idle workers. Accepted entries remain available to drain. */
    @Override
    public void close() {
        lock.lock();
        try {
            closed = true;
            available.signalAll();
        } finally {
            lock.unlock();
        }
    }

    public final class Lease implements AutoCloseable {
        private final Entry entry;
        private boolean released;

        private Lease(Entry entry) { this.entry = entry; }

        public Entry entry() { return entry; }

        /** Release only this claim, even if the same UUID is subsequently admitted again. */
        @Override
        public void close() {
            lock.lock();
            try {
                if (!released) {
                    active.remove(entry.execution().getExecutionId());
                    released = true;
                }
            } finally {
                lock.unlock();
            }
        }
    }
}
