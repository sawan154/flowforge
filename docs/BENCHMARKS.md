# Parallel scheduling benchmark

[Project overview](../README.md) · [Raw timings](../benchmarks/alert-drill/timings.csv) · [Calculation script](../benchmarks/alert-drill/report.py) · [Repeat the drill](#repeat-the-drill)

**How much time does FlowForge save when independent tasks spend most of their time waiting?** In a local run with eight independent 250 ms delays, parallel scheduling reduced mean workflow duration by **1,502 ms**. Every measured parallel run finished sooner than the fastest sequential run.

![Mean workflow duration for eight independent delays. Sequential took 2,007.6 ms and parallel took 505.6 ms, a 3.97× speedup.](images/parallel-timing.svg)

| Execution mode | Runs | Mean | Median | Minimum | Maximum |
| --- | ---: | ---: | ---: | ---: | ---: |
| Sequential | 12 | 2,007.6 ms | 2,008 ms | 2,006 ms | 2,008 ms |
| Parallel | 12 | 505.6 ms | 505 ms | 503 ms | 510 ms |

## What the numbers measure

The [alert drill](../scripts/verify_alerts.py) submits eight asynchronous sequential runs, then issues 12 pairs of synchronous requests against the same workflow. Each pair runs sequential mode first and parallel mode second. The [monitoring stack](../monitoring/compose.yaml) runs the Spring Boot application in Docker with in-memory storage, Java 25, Prometheus and Grafana.

The [CSV](../benchmarks/alert-drill/timings.csv) transcribes all 24 synchronous `durationMs` values from the successful drill. The other eight runs also completed. Their durations are excluded because the drill only reports their completion status. Some may have competed for resources during the timed runs.

- **Speedup** is the sequential mean divided by the parallel mean. The two groups are the same size, so their totals give the same ratio, `24,091 / 6,067 = 3.97×`.
- **Duration reduction** uses the sequential mean as the baseline, `(1 − 6,067 / 24,091) × 100 = 74.82%`. Calculations use the original integer millisecond values.
- **Interpretation.** Eight consecutive waits take about two seconds. Independent waits can overlap. The observed parallel duration was about two delay intervals. The timings alone cannot identify the exact number of simultaneous tasks.

This workload differs from the [five-task order example](../examples/order-processing.json). Dependencies in that graph force three successive stages even with ample capacity. A fully dependent chain has no independent branches to overlap.

## Recalculate from the saved data

From the repository root, use Python 3.9 or later. This command reads the checked-in CSV offline. It requires no running services or third-party packages.

```powershell
python -B benchmarks/alert-drill/report.py
```

The report rejects missing or out-of-order rounds and nonpositive durations. It prints the sample counts, timing statistics and comparison above.

## Repeat the drill

Use a local Windows PowerShell session with Docker Desktop running Linux containers, JDK 25 and Python 3.9+. Leave ports 18080, 9090 and 3000 available. The [monitoring launcher](../scripts/Start-FlowForgeMonitoring.ps1) builds a local demo with the Maven wrapper. Startup also runs a separate two-task health check.

```powershell
.\scripts\Start-FlowForgeMonitoring.ps1
python -B benchmarks/alert-drill/report.py --rerun
```

Keep the demo idle while the alert window clears. The drill deliberately triggers `FlowForgeSlow` and waits for it to clear. It targets the local in-memory monitoring stack on port 18080. It does not require a hosted account, JWT, Neon database or a running Vercel deployment.

The reporting script runs the existing workload and checks its exit code, completion message and all 12 ordered pairs. On success it writes a timestamped CSV under `target/benchmarks/` and prints its path. The checked-in timings stay unchanged. To read the latest local result again, run the following before a Maven clean.

```powershell
$latest = Get-ChildItem .\target\benchmarks\alert-drill-*.csv |
    Sort-Object LastWriteTime -Descending |
    Select-Object -First 1
python -B benchmarks/alert-drill/report.py --csv $latest.FullName
```

When finished, stop the monitoring demo. This keeps the Prometheus volume.

```powershell
docker compose -p flowforge-monitoring -f monitoring/compose.yaml down
```

## Limits of the comparison

These are application-reported workflow durations from one local session. Browser latency, hosted cold starts and PostgreSQL performance require separate tests. The sample is small, the mode order is fixed, and the drill was designed to exercise alerts. Use this result to describe the benefit of overlapping waits on this workload. CPU-bound work, sustained throughput and tail latency remain separate questions.
