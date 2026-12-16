# FlowForge Performance Benchmarks

## Benchmark Environment

- Java 21 compilation target
- Java 25 runtime
- Spring Boot 4.2.0
- PostgreSQL 17
- Docker Desktop
- Windows 11
- Global task concurrency limit of 16
- Per-workflow concurrency limit of 4
- Task delay of 1000 milliseconds

## Benchmark Workload

Each workflow contains eight independent DELAY tasks.

Each task simulates one second of blocking work.

## Execution Strategy Comparison

Five measured executions per strategy were performed
after JVM warm-up.

| Strategy | Average Execution | Average HTTP Latency | Speedup |
|---|---:|---:|---:|
| Sequential | 8012.8 ms | 8046 ms | 1.00x |
| Parallel | 2004.8 ms | 2033.8 ms | 4.00x |
| Auto | 2004.4 ms | 2032.2 ms | 4.00x |

Parallel execution reduced average workflow execution
time by 74.98%.

## Concurrent Load Testing

| Clients | Requests | Successful | Average ms | P95 ms | WF/sec |
|---:|---:|---:|---:|---:|---:|
| 1 | 20 | 20 | 2050.80 | 2084.81 | 0.488 |
| 2 | 20 | 20 | 2045.22 | 2105.78 | 0.977 |
| 4 | 20 | 20 | 2038.14 | 2057.23 | 1.955 |
| 8 | 20 | 20 | 3578.01 | 4041.54 | 1.981 |
| 16 | 32 | 32 | 7505.52 | 9058.55 | 1.989 |

## Summary

- 112 measured workflow executions
- 896 task executions
- 100% observed request success rate
- Zero duplicate execution IDs
- Peak throughput of 1.989 workflows per second
- 99.45% of the theoretical delay-workload throughput

## Running the Load Test

Start FlowForge with PostgreSQL enabled.

Create a workflow containing eight independent DELAY
tasks with a configured delay of 1000 milliseconds.

Run the following command using the workflow ID.

```bash
python benchmarks/load_test.py --workflow YOUR_WORKFLOW_ID
```

Results are generated under benchmarks/load-results/.

## Limitations

These benchmarks use synthetic blocking tasks on a
local development machine.

Results depend on hardware, JVM configuration, workload
characteristics and database performance.

The load test uses a closed-loop client model.
Percentile measurements are preliminary because each
configuration contains 20 to 32 requests.

Long-running production workloads, CPU-intensive tasks
and distributed execution require separate evaluation.
