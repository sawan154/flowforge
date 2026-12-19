package io.flowforge.service;

import io.flowforge.core.async.WorkflowQueue;
import io.flowforge.core.model.TaskStatus;
import io.flowforge.core.model.WorkflowStatus;
import io.flowforge.repository.ExecutionRepository;
import jakarta.annotation.PreDestroy;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

@Service
@Profile("postgres")
public class PendingRecovery {
    private static final System.Logger LOG = System.getLogger(PendingRecovery.class.getName());
    private final DurableDispatch store;
    private final ExecutionRepository executions;
    private final WorkflowQueue queue;
    private Thread worker;

    @org.springframework.beans.factory.annotation.Value("${flowforge.async.reconcile-interrupted:false}")
    private boolean reconcileInterrupted;

    public PendingRecovery(DurableDispatch store, ExecutionRepository executions, WorkflowQueue queue) {
        this.store = store;
        this.executions = executions;
        this.queue = queue;
    }


    @EventListener(ApplicationReadyEvent.class)
    public synchronized void start() {
        if (store.leased()) {
            if (worker != null) return;
            worker = Thread.ofVirtual().name("flowforge-lease-recovery").start(() -> {
                while (!Thread.currentThread().isInterrupted()) {
                    try {
                        store.reapExpired();
                        if (reconcileInterrupted) store.interruptPreviousBatch();
                        recoverBatch();
                    } catch (RuntimeException failure) {
                        LOG.log(System.Logger.Level.WARNING, "Recovery sweep will retry", failure);
                    }
                    try {
                        Thread.sleep(2000);
                    } catch (InterruptedException stop) {
                        Thread.currentThread().interrupt();
                    }
                }
            });
            return;
        }
        if (reconcileInterrupted) {
            int count;
            do {
                count = store.interruptPreviousBatch();
                if (count > 0) {
                    LOG.log(System.Logger.Level.WARNING,
                            "Marked " + count + " interrupted workflows FAILED without replay");
                }
            } while (count == 32);
        }
        if (worker == null && recoverBatch()) {
            worker = Thread.ofVirtual().name("flowforge-recovery").start(() -> {
                try {
                    do {
                        Thread.sleep(250);
                    } while (!Thread.currentThread().isInterrupted() && recoverBatch());
                } catch (InterruptedException stop) {
                    Thread.currentThread().interrupt();
                } catch (RuntimeException failure) {
                    LOG.log(System.Logger.Level.ERROR, "Pending recovery stopped", failure);
                }
            });
        }
    }

    public boolean recoverBatch() {
        var batch = store.pending();
        for (var item : batch) {
            var run = executions.findById(item.id()).orElseThrow();
            if (run.getStatus() != WorkflowStatus.PENDING || run.getStartedAt() != null
                    || run.getCompletedAt() != null || run.getErrorMessage() != null
                    || run.getTaskExecutions().stream().map(t -> t.snapshot()).anyMatch(t ->
                        t.status() != TaskStatus.PENDING || t.startedAt() != null || t.completedAt() != null
                        || t.errorMessage() != null || t.result() != null || t.hasAttemptHistory())) {
                throw new IllegalStateException("Unsafe pending execution " + item.id());
            }
            var result = queue.offerAfterSave(run, item.mode(), () -> store.adopt(item));
            if (result == WorkflowQueue.Admission.FULL) return true;
            if (result == WorkflowQueue.Admission.CLOSED) return false;
            if (result != WorkflowQueue.Admission.ACCEPTED) {
                throw new IllegalStateException("Cannot recover " + item.id() + " (" + result + ")");
            }
        }
        return batch.size() == 32;
    }

    @PreDestroy
    public synchronized void stop() throws InterruptedException {
        if (worker != null) {
            worker.interrupt();
            worker.join(5000);
        }
    }
}
