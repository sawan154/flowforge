"""Summarize the local FlowForge alert drill. No network calls unless --rerun is set."""
import argparse
import csv
from datetime import datetime, timezone
from pathlib import Path
import re
from statistics import mean, median
import subprocess
import sys

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
FIELDS = ["round", "sequential_ms", "parallel_ms"]
ROUNDS = 12
MODES = ("SEQUENTIAL", "PARALLEL")


def validate(rows):
    if len(rows) != ROUNDS:
        raise ValueError(f"Expected {ROUNDS} pairs, found {len(rows)}")
    for expected, (number, seq, par) in enumerate(rows, 1):
        if expected != number or min(seq, par) <= 0:
            raise ValueError(f"Invalid round or nonpositive duration at row {expected}")
    return rows


def load_csv(path):
    with path.open(encoding="utf-8-sig", newline="") as stream:
        reader = csv.reader(stream)
        if next(reader, None) != FIELDS:
            raise ValueError("Expected columns " + ", ".join(FIELDS))
        return validate([tuple(map(int, row)) for row in reader])


def parse_drill(lines):
    samples = []
    passed = False
    for line in lines:
        match = re.fullmatch(r"(\d+)\s+(SEQUENTIAL|PARALLEL)\s+(\d+)\s+ms", line.strip())
        if match:
            n, mode, ms = match.groups()
            samples.append((int(n), mode, int(ms)))
        if line.strip().startswith("PASS - 32 workflows completed, FlowForgeSlow fired and cleared"):
            passed = True
    expected = [(n, m) for n in range(1, ROUNDS + 1) for m in MODES]
    if not passed or [(n, m) for n, m, _ in samples] != expected:
        raise ValueError("Expected a passing drill and 12 complete, ordered timing pairs")
    return validate([(n, seq, par) for (n, _, seq), (_, _, par)
                     in zip(samples[::2], samples[1::2])])


def rerun():
    # Use the project's existing loopback monitoring workload unchanged.
    drill = ROOT / "scripts" / "verify_alerts.py"
    if not drill.is_file():
        raise FileNotFoundError(f"Missing local drill at {drill}")
    lines = []
    with subprocess.Popen([sys.executable, "-B", "-u", str(drill)], cwd=ROOT,
                          stdout=subprocess.PIPE, text=True) as proc:
        for line in proc.stdout:
            print(line, end="", flush=True)
            lines.append(line)
        if proc.wait() != 0:
            raise RuntimeError("Alert drill failed. Check the local monitoring stack.")
    rows = parse_drill(lines)
    folder = ROOT / "target" / "benchmarks"
    folder.mkdir(parents=True, exist_ok=True)
    stamp = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%S%fZ")
    path = folder / f"alert-drill-{stamp}.csv"
    with path.open("x", newline="", encoding="utf-8") as stream:
        writer = csv.writer(stream)
        writer.writerow(FIELDS)
        writer.writerows(rows)
    return path


def summary(rows):
    _, seq, par = zip(*validate(rows))
    lines = ["Mode           N   Mean ms   Median ms   Min ms   Max ms"]
    for mode, data in zip(MODES, [seq, par]):
        lines.append(f"{mode:<12} {len(data):3d} {mean(data):9.1f} {median(data):11.1f}"
                     f" {min(data):8d} {max(data):8d}")
    lines.append(f"Speedup (ratio of means): {mean(seq) / mean(par):.2f}x")
    lines.append(f"Mean duration reduction: {100 * (1 - mean(par) / mean(seq)):.2f}%")
    return "\n".join(lines)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    source = parser.add_mutually_exclusive_group()
    source.add_argument("--csv", type=Path, default=HERE / "timings.csv",
                        help="read a saved drill CSV, defaulting to the recorded run")
    source.add_argument("--rerun", action="store_true",
                        help="run the local monitoring drill and save a new CSV under target")
    args = parser.parse_args()
    path = rerun() if args.rerun else args.csv
    print(f"Source: {path}")
    print(summary(load_csv(path)))


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, RuntimeError, csv.Error) as error:
        sys.exit(f"Benchmark error: {error}")
