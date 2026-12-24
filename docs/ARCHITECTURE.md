# FlowForge architecture

[Project overview](../README.md) · [Hosted system](#hosted-system) · [Asynchronous execution](#asynchronous-execution) · [Worker recovery](#worker-recovery)

FlowForge makes two decisions at different levels. The **dispatcher** checks whether its process can claim a workflow. The **DAG scheduler** decides which tasks inside that workflow can run together. A workflow can be queued even when none of its tasks have started.

## Hosted system

![The React client calls Vercel, which proxies API requests to Spring Boot on Render. Spring Boot reads and writes PostgreSQL on Neon.](images/hosted-system.svg)

The [console](../frontend/src/main.jsx) sends requests to `/api/v1` on its own origin. The [Vercel rewrite](../frontend/vercel.json) routes them to the API. The service connects to PostgreSQL through JDBC. The browser needs neither a database password nor a signing key.

Two different kinds of ownership matter here.

| Question | How FlowForge answers it |
| --- | --- |
| Who may see this run? | [RoleSecurity](../src/main/java/io/flowforge/security/account/RoleSecurity.java) checks the bearer token and loads the current account. [WorkflowOwnership](../src/main/java/io/flowforge/security/account/WorkflowOwnership.java) scopes access to the owner or an administrator. |
| Which process may start this run? | [DurableDispatch](../src/main/java/io/flowforge/service/DurableDispatch.java) checks the execution ID, process owner, resolved mode and stored state before claiming it. Transferring work between processes leaves account ownership intact. |

The [local Compose stack](../deploy/compose.yaml) also runs Prometheus and Grafana. Prometheus uses a separate credential to scrape `/actuator/prometheus`. Grafana queries Prometheus. The two-worker recovery drill below uses a separate temporary PostgreSQL instance.

## Asynchronous execution

Select **Run workflow** in the console to submit `POST /api/v1/workflows/{id}/execute-async?mode=PARALLEL`. A successful submission returns HTTP `202` with an execution ID and a status URL. The client can then follow the run through `GET /api/v1/executions/{executionId}`.

![The API reserves capacity and commits the pending record before publishing it. The dispatcher claims the run before executing tasks and saving the outcome. The client polls for status.](images/async-execution.svg)

The diagram shows one possible order. Once the queue publishes the entry, dispatch can begin even before the browser receives its receipt. A fast run can finish before the first poll.

1. **Reserve capacity.** [AsyncWorkflowService](../src/main/java/io/flowforge/service/AsyncWorkflowService.java) resolves the execution mode. The [local queue](../src/main/java/io/flowforge/core/async/WorkflowQueue.java) counts waiting entries and in-flight saves against its limit. A full or closed queue returns HTTP `503` with `Retry-After`.
2. **Commit before publishing.** The service stores the `PENDING` run, resolved mode and process owner in one transaction. It releases the queue lock during database I/O. If the save fails, the reservation is released and the entry stays out of the queue.
3. **Claim before executing.** The [dispatcher](../src/main/java/io/flowforge/config/WorkflowDispatcherConfiguration.java) performs a conditional update from `PENDING` to `RUNNING`. Exactly one row must change before the engine starts. A stale entry that loses the claim cannot launch tasks.
4. **Run and record.** The selected engine executes the graph and saves the terminal result with its task history. In lease mode, the final save also checks the process lease and locks the owned execution row.

In the [order example](../examples/order-processing.json), payment, inventory and address checks all depend on A. The parallel scheduler can start B, C and D together once A succeeds. E waits for all three. A retry of B belongs to that task’s attempt history within the same execution.

**Cancellation depends on timing.** A waiting entry can be removed and saved as cancelled. If that save fails, the queue restores the entry. For an active run, the process requests cancellation. Poll for the final outcome before assuming it stopped.

## Worker recovery

The [two-worker drill](../scripts/verify_flowforge_cluster.py) enables `flowforge.async.leases-enabled` and `flowforge.async.reconcile-interrupted`. Both settings default to `false` in the implementation. The drill uses two JVMs with a shared database. Each JVM has its own queue and a fresh worker UUID.

![When A stops renewing its lease, B waits for expiry and revokes the lease. B adopts untouched pending runs, marks interrupted runs failed and preserves terminal history.](images/worker-recovery.svg)

[WorkerLease](../src/main/java/io/flowforge/service/WorkerLease.java) uses the PostgreSQL clock to register and renew a process lease. Once the old lease expires, a recovery sweep can revoke it. Lease-protected writes require a current lease, so a process that loses its lease must restart with a fresh identity.

[PendingRecovery](../src/main/java/io/flowforge/service/PendingRecovery.java) checks that a pending workflow and all of its tasks are untouched. It rejects inconsistent records, including a pending task with an attempt history. A surviving worker with capacity can adopt eligible work and then claim it through the usual path.

### Why stop an interrupted run?

Suppose a payment provider accepted a charge just before the JVM stopped. The database might still show the workflow as `RUNNING`. Replaying the task could charge the customer twice. With reconciliation enabled, FlowForge records `FAILED` with `INTERRUPTED_ON_RESTART` and preserves previously saved terminal task results. An operator can then check the external system before deciding whether to retry.

The claim protects a workflow start. It cannot guarantee exactly-once effects in an external service. A payment integration would still need an idempotency key. The example uses `DELAY` tasks and makes no payments.

### Reproduce the drill

From the repository root in Windows PowerShell, with Docker, JDK 25 and Python 3.9+ available, run the [verification script](../scripts/Verify-FlowForgeCluster.ps1).

```powershell
.\scripts\Verify-FlowForgeCluster.ps1
```

The script launches two test JVMs, waits for both heartbeats and kills only the first test JVM. It checks ownership and claims in PostgreSQL and reads the recovered states through HTTP.

| Observation | Recorded local run |
| --- | --- |
| Configured lease duration | 15 seconds |
| Time from killing A until the interrupted and queued runs both reached terminal states | 14.37 seconds |
| A’s running workflow | `FAILED` |
| A’s queued workflow | `COMPLETED` on B |
| New workflow submitted to B after recovery | `COMPLETED` |
| Ownership transfers after expiry | 1 |
| Duplicate claims observed | 0 |

The lease countdown resets at each successful renewal. The measurement starts later, when the test kills the JVM. That difference explains how recovery can take less than the full lease duration. The observed time also depends on the next recovery sweep and how long the queued work takes.
