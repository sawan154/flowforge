import argparse
import csv
import json
import math
import statistics
import time

from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
from pathlib import Path
from threading import Barrier
from urllib.error import HTTPError
from urllib.request import Request, urlopen


TEST_CONFIGURATIONS = [
    (1, 20),
    (2, 20),
    (4, 20),
    (8, 20),
    (16, 32),
]

OUTPUT_DIR = Path(__file__).resolve().parent / "load-results"


def percentile(values, percentage):

    if not values:
        return None

    ordered = sorted(values)

    index = math.ceil(
        percentage / 100 * len(ordered)
    ) - 1

    return round(ordered[max(0, index)], 2)


def execute_workflow(url, request_id, concurrency):

    started = time.perf_counter()

    result = {
        "Concurrency": concurrency,
        "RequestId": request_id,
        "ExecutionId": "",
        "HttpStatus": 0,
        "WorkflowStatus": "",
        "EngineDurationMs": "",
        "HttpDurationMs": 0,
        "TaskCount": 0,
        "Success": False,
        "Error": "",
    }

    try:

        request = Request(
            url,
            data=b"",
            method="POST",
            headers={
                "Accept": "application/json"
            }
        )

        with urlopen(request, timeout=60) as response:

            result["HttpStatus"] = response.status

            payload = response.read()

        data = json.loads(payload)

        tasks = data.get("tasks", [])

        result["ExecutionId"] = data.get(
            "executionId", ""
        )

        result["WorkflowStatus"] = data.get(
            "status", ""
        )

        result["EngineDurationMs"] = data.get(
            "durationMs", ""
        )

        result["TaskCount"] = len(tasks)

        result["Success"] = (
            result["HttpStatus"] == 201
            and result["WorkflowStatus"] == "COMPLETED"
            and bool(result["ExecutionId"])
            and len(tasks) == 8
            and all(
                task.get("status") == "COMPLETED"
                for task in tasks
            )
        )

        if not result["Success"]:

            result["Error"] = (
                "Unexpected workflow execution result"
            )

    except HTTPError as error:

        result["HttpStatus"] = error.code

        result["Error"] = error.read().decode(
            "utf-8",
            errors="replace"
        )[:500]

    except Exception as error:

        result["Error"] = str(error)

    finally:

        result["HttpDurationMs"] = round(
            (time.perf_counter() - started) * 1000,
            2
        )

    return result


def run_load_test(url, concurrency, total_requests):

    print(
        f"\nRunning {concurrency} concurrent clients "
        f"with {total_requests} requests...",
        flush=True
    )

    barrier = Barrier(concurrency + 1, timeout=30)

    def worker(client_id):

        client_results = []

        barrier.wait()

        for request_id in range(
            client_id,
            total_requests,
            concurrency
        ):

            result = execute_workflow(
                url,
                request_id + 1,
                concurrency
            )

            client_results.append(result)

        return client_results

    with ThreadPoolExecutor(
        max_workers=concurrency
    ) as executor:

        futures = [
            executor.submit(worker, client_id)
            for client_id in range(concurrency)
        ]

        started = time.perf_counter()

        barrier.wait()

        results = []

        for future in futures:

            results.extend(future.result())

        elapsed = time.perf_counter() - started

    successful = [
        result for result in results
        if result["Success"]
    ]

    latencies = [
        result["HttpDurationMs"]
        for result in successful
    ]

    execution_ids = [
        result["ExecutionId"]
        for result in successful
    ]

    duplicate_ids = (
        len(execution_ids) - len(set(execution_ids))
    )

    summary = {
        "Concurrency": concurrency,
        "Requests": total_requests,
        "Success": len(successful),
        "Failed": total_requests - len(successful),
        "DuplicateIds": duplicate_ids,

        "SuccessRatePercent": round(
            len(successful) / total_requests * 100,
            2
        ),

        "TotalSeconds": round(elapsed, 3),

        "ThroughputPerSecond": round(
            len(successful) / elapsed,
            3
        ),

        "AverageMs": round(
            statistics.mean(latencies), 2
        ) if latencies else None,

        "MinimumMs": min(latencies)
        if latencies else None,

        "MaximumMs": max(latencies)
        if latencies else None,

        "P50Ms": percentile(latencies, 50),

        "P95Ms": percentile(latencies, 95),

        "P99Ms": percentile(latencies, 99),
    }

    print(
        f"Successful requests : {summary['Success']}"
    )

    print(
        f"Failed requests     : {summary['Failed']}"
    )

    print(
        f"Average latency     : {summary['AverageMs']} ms"
    )

    print(
        f"P95 latency         : {summary['P95Ms']} ms"
    )

    print(
        f"Throughput          : "
        f"{summary['ThroughputPerSecond']} workflows/sec"
    )

    return results, summary


def save_csv(filename, rows):

    if not rows:
        return

    with open(
        filename,
        "w",
        newline="",
        encoding="utf-8"
    ) as file:

        writer = csv.DictWriter(
            file,
            fieldnames=rows[0].keys()
        )

        writer.writeheader()

        writer.writerows(rows)


def main():

    parser = argparse.ArgumentParser(
        description="FlowForge concurrent load benchmark"
    )

    parser.add_argument(
        "--workflow",
        required=True
    )

    parser.add_argument(
        "--base",
        default="http://localhost:8080/api/v1"
    )

    args = parser.parse_args()

    base = args.base.rstrip("/")

    workflow_url = (
        f"{base}/workflows/{args.workflow}"
    )

    execution_url = (
        f"{workflow_url}/execute?mode=PARALLEL"
    )

    print("=" * 60)
    print("FLOWFORGE CONCURRENT LOAD TEST")
    print("=" * 60)

    print(f"Workflow: {args.workflow}")

    print("Validating benchmark workflow...")

    with urlopen(
        workflow_url,
        timeout=10
    ) as response:

        workflow = json.load(response)

    tasks = workflow.get("tasks", [])

    if (
        len(tasks) != 8
        or any(
            task.get("type") != "DELAY"
            or task.get("dependencies")
            for task in tasks
        )
    ):

        raise ValueError(
            "Expected eight independent DELAY tasks"
        )

    print("Workflow validation successful.")

    print("Warming up application...")

    warmup = execute_workflow(
        execution_url,
        0,
        1
    )

    if not warmup["Success"]:

        raise RuntimeError(
            f"Warm-up failed: {warmup['Error']}"
        )

    print("Warm-up completed.")

    OUTPUT_DIR.mkdir(
        parents=True,
        exist_ok=True
    )

    timestamp = datetime.now(
        timezone.utc
    ).strftime("%Y%m%d-%H%M%S")

    raw_file = (
        OUTPUT_DIR /
        f"load-test-raw-{timestamp}.csv"
    )

    summary_file = (
        OUTPUT_DIR /
        f"load-test-summary-{timestamp}.csv"
    )

    all_results = []

    summaries = []

    for concurrency, requests in TEST_CONFIGURATIONS:

        results, summary = run_load_test(
            execution_url,
            concurrency,
            requests
        )

        all_results.extend(results)

        summaries.append(summary)

        save_csv(raw_file, all_results)

        save_csv(summary_file, summaries)

        time.sleep(2)

    print("\n" + "=" * 75)

    print("FINAL BENCHMARK RESULTS")

    print("=" * 75)

    print(
        f"{'Clients':<10}"
        f"{'Success':<10}"
        f"{'Failed':<10}"
        f"{'Avg(ms)':<13}"
        f"{'P95(ms)':<13}"
        f"{'WF/sec':<10}"
    )

    for summary in summaries:

        print(
            f"{summary['Concurrency']:<10}"
            f"{summary['Success']:<10}"
            f"{summary['Failed']:<10}"
            f"{str(summary['AverageMs']):<13}"
            f"{str(summary['P95Ms']):<13}"
            f"{summary['ThroughputPerSecond']:<10}"
        )

    successful = [
        result for result in all_results
        if result["Success"]
    ]

    unique_ids = {
        result["ExecutionId"]
        for result in successful
    }

    print("\nTotal measured requests:", len(all_results))

    print("Successful requests:", len(successful))

    print(
        "Failed requests:",
        len(all_results) - len(successful)
    )

    print("Unique execution IDs:", len(unique_ids))

    print(
        "Duplicate execution IDs:",
        len(successful) - len(unique_ids)
    )

    print("\nRaw results:", raw_file)

    print("Summary:", summary_file)

    if (
        len(successful) != len(all_results)
        or len(unique_ids) != len(successful)
    ):

        raise SystemExit(
            "Benchmark completed with failures or duplicates."
        )


if __name__ == "__main__":

    main()