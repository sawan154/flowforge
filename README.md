# FlowForge

FlowForge is a **Java and Spring Boot workflow engine** that runs independent tasks in parallel, records retry history and recovers queued work after a worker failure.

[Open the live console](https://flowforge-console.vercel.app/) · [Architecture](docs/ARCHITECTURE.md) · [Benchmarks](docs/BENCHMARKS.md) · [Run locally](#run-locally) · [Try the API](#try-the-api) · [Check the results](#verification)

A workflow is a directed acyclic graph (DAG). Each task declares what must finish before it can start. In this example, payment, inventory and address checks can run together. Order confirmation waits for all three to succeed.

![Order processing. Receive order branches into three independent checks that join at Confirm order.](docs/images/order-processing.svg)

With enough concurrency, this [five-task example](examples/order-processing.json) takes **three delay intervals in parallel** and **five in sequence**, plus scheduling overhead. Each task simulates work with a delay. No external payment or inventory services are involved.

**Measured performance.** In a separate [local scheduling benchmark](docs/BENCHMARKS.md), eight independent 250 ms delay tasks averaged **2,007.6 ms sequentially** and **505.6 ms in parallel** across 12 runs per mode. The **3.97× speedup** comes from overlapping waits. Results depend on the graph and available concurrency.

## Try it in the console

1. [Create an account and sign in](https://flowforge-console.vercel.app/). Use a password of at least 15 characters and at most 72 UTF-8 bytes. The hosted API may take over a minute to wake up after inactivity.
2. Select **New workflow**, name it **Order processing** and add the five tasks shown above. Set every task to `DELAY`, including A.
3. Under **Depends on**, select only A for each of B, C and D. Select B, C and D for E. Each new task initially depends on the previous one.
4. Choose **Create workflow**, then **Run workflow → Parallel → Start run**. Return to **Overview** and repeat in **Sequential** mode.
5. Open **Executions** to compare durations. Select a run, then a task to inspect its attempts and retry delays.

The console keeps access tokens in memory. After refreshing, sign in again to see your saved workflows and history.

## What happens when a worker stops?

A worker claims a pending execution in PostgreSQL before running its tasks. That transition determines what another worker can safely recover.

| State at failure | Behavior with worker leases and interruption reconciliation enabled |
| --- | --- |
| Queued and unclaimed | After the owner's lease expires, a surviving worker can take ownership and claim the run. |
| Already running | Recovery records `FAILED` with `INTERRUPTED_ON_RESTART`. It avoids replaying a task that may have already changed an external system. |
| Completed | The stored execution remains available in history. |

In one [local test](scripts/verify_flowforge_cluster.py) with two JVMs and a 15-second lease, the harness killed a worker with one running workflow and one queued. After **14.37 seconds**, the interrupted run had failed and the survivor had finished the queued run. The audit recorded **one transfer and zero duplicate claims**.

A task can still perform an external action before its result is saved. Use idempotency keys for side effects that may be retried.

## Engine and deployment

![The browser loads the React console from Vercel. Vercel routes API requests to Spring Boot on Render, which uses PostgreSQL on Neon.](docs/images/hosted-system.svg)

[Follow an asynchronous run](docs/ARCHITECTURE.md#asynchronous-execution) · [Trace worker recovery](docs/ARCHITECTURE.md#worker-recovery)

| Component | Responsibility |
| --- | --- |
| [React console](frontend/src/) | Builds dependency graphs, starts runs, polls execution status and displays per-task attempt history. |
| [Spring Boot API](src/main/java/io/flowforge/api/) | Validates requests and exposes synchronous execution, asynchronous submission, cancellation and history. JWT authentication and ownership checks scope access to each account. |
| [Execution engine](src/main/java/io/flowforge/core/) | Checks dependencies and cycles, schedules tasks on Java virtual threads with bounded concurrency, and applies timeouts, retry limits, exponential backoff and jitter. |
| [Durable dispatch](src/main/java/io/flowforge/service/DurableDispatch.java) | Persists asynchronous submissions and coordinates claims and ownership transfers in PostgreSQL. [Flyway migrations](src/main/resources/db/migration/) version the schema. |
| [Local monitoring](deploy/PLATFORM.md) | Prometheus collects Micrometer metrics. Eleven Grafana panels show throughput, latency, queue usage, retries, timeouts and JVM activity. Four alert rules cover availability, failures, queue pressure and latency. |

The [Vercel rewrite](frontend/vercel.json) keeps API calls on the console’s origin. The monitoring stack and the two-worker failover drill run locally, each with its own database.

## Run locally

Run commands from the repository root. Use Node.js 22.12+ or 24 with npm. For the full stack, start Docker with Compose v2 and Linux containers, and install Python 3.9+. The [Docker build](deploy/Dockerfile) supplies Java 25.

### Full stack

**Windows PowerShell**

```powershell
.\scripts\FlowForgePlatform.ps1 start
Set-Location frontend
npm.cmd ci
$env:VITE_LIVE = "true"
npm.cmd run dev
```

**Linux**

```bash
python3 -B scripts/flowforge_platform.py start
cd frontend
npm ci
VITE_LIVE=true npm run dev
```

Wait for `PASS - FlowForge platform verified`, then open the URL printed by Vite, usually [localhost:5173](http://localhost:5173). Create a local account. The local database is separate from the hosted service.

[API health](http://127.0.0.1:18081/actuator/health) · [Grafana dashboard](http://127.0.0.1:13000/d/flowforge-overview) · [Prometheus alerts](http://127.0.0.1:19090/alerts)

The launcher stores local credentials in `~/.flowforge/platform/settings.json`. Keep that file outside the repository. Each startup check adds a workflow and two runs under a dedicated test account.

To stop, press **Ctrl+C**, return to the repository root and run `.\scripts\FlowForgePlatform.ps1 stop` or `python3 -B scripts/flowforge_platform.py stop`. Docker retains the volumes.

### Browser-only demo

In a fresh terminal with `VITE_LIVE` unset, run `npm ci` and `npm run dev` inside `frontend/`. This mode simulates scheduling with sample data in memory. Refreshing resets it. Use the full stack to test retry policies, authentication and persistence.

## Try the API

The console submits work asynchronously. To try the synchronous route, run the example below with the local stack running. Each invocation saves a new test account, workflow and execution in the local database.

<details>
<summary>Run the five-task example in PowerShell from the repository root</summary>

```powershell
& {
    $ErrorActionPreference = "Stop"
    $api = "http://127.0.0.1:18081/api/v1"
    $id = [guid]::NewGuid().ToString("N")
    $credentials = @{
        email = "example-$id@example.org"
        password = [guid]::NewGuid().ToString("N")
    } | ConvertTo-Json

    $post = @{ Method = "Post"; ContentType = "application/json" }
    Invoke-RestMethod @post -Uri "$api/auth/register" -Body $credentials | Out-Null
    $session = Invoke-RestMethod @post -Uri "$api/auth/login" -Body $credentials
    $post.Headers = @{ Authorization = "Bearer $($session.accessToken)" }

    $workflow = Get-Content -Raw .\examples\order-processing.json | ConvertFrom-Json
    $workflow.id = "order-$id"
    $body = $workflow | ConvertTo-Json -Depth 8
    Invoke-RestMethod @post -Uri "$api/workflows" -Body $body | Out-Null

    $url = "$api/workflows/$($workflow.id)/execute?mode=PARALLEL"
    $run = Invoke-RestMethod @post -Uri $url -Body "{}"
    Invoke-RestMethod -Uri "$api/executions/$($run.executionId)" -Headers $post.Headers |
        Select-Object executionId, status, durationMs
}
```

Expect a unique execution ID, `COMPLETED` and the measured duration.

</details>

For asynchronous runs, send the access token as a bearer token in the `Authorization` header.

| Method and path under `/api/v1` | Result |
| --- | --- |
| `POST /workflows/{id}/execute-async?mode=PARALLEL` | Returns `202` with an execution ID and status URL. A full or closed queue returns `503` with `Retry-After`. |
| `GET /executions/{executionId}` | Returns the current workflow and task states, including attempt history. |
| `POST /executions/{executionId}/cancel` | Requests cancellation of an eligible execution. |
| `GET /workflows/{id}/executions` | Lists past runs for a workflow the caller can access. |

## Verification

**Recorded test results** · 828 Maven tests and 7 console tests passed with zero failures, errors or skips.

[GitHub Actions](.github/workflows/flowforge-ci.yml) runs Maven verification with Testcontainers, summarizes Surefire results and validates an authenticated workflow against the built Docker image. The frontend suite runs separately.

Run these checks from the repository root in PowerShell with JDK 25, Python, Docker and Node.js installed.

```powershell
.\mvnw.cmd -B -ntp clean verify
npm.cmd --prefix frontend ci
npm.cmd --prefix frontend test
npm.cmd --prefix frontend run build
```

| Local drill | What it checks |
| --- | --- |
| [Verify-FlowForgeCrash.ps1](scripts/Verify-FlowForgeCrash.ps1) | Interrupts a JVM, verifies pending work recovers and checks stability across a second restart. |
| [Verify-FlowForgeCluster.ps1](scripts/Verify-FlowForgeCluster.ps1) | Kills one of two workers and audits lease expiry, ownership transfer and claims. |
| [Verify-FlowForgeSecurity.ps1](scripts/Verify-FlowForgeSecurity.ps1) | Checks account isolation, retained history, role changes and deactivation across authenticated sessions. |

[CI guide](docs/CI.md) · [Local platform guide](deploy/PLATFORM.md) · [Alert drill](monitoring/ALERTS.md)
