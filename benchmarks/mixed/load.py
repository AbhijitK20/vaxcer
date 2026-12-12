"""Measure how a synchronous dependency affects requests on other connections."""

import csv
import json
import math
import platform
import subprocess
import sys
import time
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
from http.client import HTTPConnection, HTTPException
from pathlib import Path


FAST_LANES = 8
SLOW_LANES = 2
FAST_RATE = 100
SLOW_RATE = 10
WARMUP_SECONDS = 6
MEASURE_SECONDS = 12
ORDER = ("direct", "offloaded", "offloaded", "direct")


def wait_until(target):
    remaining = target - time.perf_counter_ns()
    if remaining > 0:
        time.sleep(remaining / 1e9)


def sample(conn, kind, lane, mode, duration, start):
    count, rate = (FAST_LANES, FAST_RATE) if kind == "fast" else (SLOW_LANES, SLOW_RATE)
    path = "/fast" if kind == "fast" else "/" + mode
    expected = kind.encode("ascii")
    offset = 0 if kind == "fast" else 5_000_000
    samples = []
    for index in range(lane, duration * rate, count):
        scheduled = start + offset + index * 1_000_000_000 // rate
        wait_until(scheduled)
        sent = time.perf_counter_ns()
        code, error = 0, ""
        try:
            conn.request("GET", path)
            response = conn.getresponse()
            code = response.status
            body = response.read()
            if code != 200 or body != expected:
                error = f"unexpected status {code} or payload {body!r}"
            elif response.will_close:
                error = "server closed the persistent connection"
        except (OSError, HTTPException, ValueError) as exc:
            error = repr(exc)
            conn.close()
        done = time.perf_counter_ns()
        samples.append((kind, lane, index, scheduled - start, sent - scheduled, done - sent, done - scheduled, code, error))
    return samples


def percentile(values, quantile):
    ordered = sorted(values)
    return round(ordered[math.ceil(len(ordered) * quantile) - 1] / 1e6, 3)


def summarize(samples, expected):
    assert len(samples) == expected
    valid = [r for r in samples if not r[-1]]
    result = {"count": len(samples), "errors": len(samples) - len(valid)}
    if valid:
        for field, ix in (("dispatch_lag", 4), ("sent_to_done", 5), ("scheduled_to_done", 6)):
            for q in (50, 95, 99):
                result[f"{field}_p{q}_ms"] = percentile([r[ix] for r in valid], q / 100)
    return result


def measure(port, output):
    connections = []
    results = []
    try:
        for kind, count in (("fast", FAST_LANES), ("slow", SLOW_LANES)):
            for lane in range(count):
                conn = HTTPConnection("127.0.0.1", port, timeout=5)
                connections.append((conn, kind, lane))
                conn.request("GET", "/fast")
                response = conn.getresponse()
                if response.read() != b"fast" or response.status != 200 or response.will_close:
                    raise RuntimeError("Persistent connection preflight failed")

        with ThreadPoolExecutor(max_workers=len(connections)) as pool, (output / "samples.csv").open("w", newline="") as raw:
            writer = csv.writer(raw)
            writer.writerow(("round", "mode", "phase", "lane_group", "lane", "index", "scheduled_from_start_ns",
                             "dispatch_lag_ns", "sent_to_done_ns", "scheduled_to_done_ns", "http_status", "error"))
            for round_no, mode in enumerate(ORDER, 1):
                for phase, duration in (("warmup", WARMUP_SECONDS), ("measure", MEASURE_SECONDS)):
                    start = time.perf_counter_ns() + 250_000_000
                    futures = [pool.submit(sample, conn, kind, lane, mode, duration, start)
                               for conn, kind, lane in connections]
                    samples = [row for future in futures for row in future.result()]
                    writer.writerows((round_no, mode, phase, *row) for row in samples)
                    raw.flush()
                    groups = {kind: summarize([row for row in samples if row[0] == kind], duration * rate)
                              for kind, rate in (("fast", FAST_RATE), ("slow", SLOW_RATE))}
                    result = {"round": round_no, "mode": mode, "phase": phase, **groups}
                    results.append(result)
                    (output / "rounds.json").write_text(json.dumps(results, indent=2) + "\n")
                    print(f"Round {round_no} {mode} {phase}: fast p99 {groups['fast'].get('scheduled_to_done_p99_ms')} ms, "
                          f"errors {sum(g['errors'] for g in groups.values())}", flush=True)
        if any(r[group]["errors"] for r in results for group in ("fast", "slow")):
            raise RuntimeError("A request failed. See samples.csv.")
    finally:
        for conn, _, _ in connections:
            conn.close()


def main():
    java, classpath, results_dir = sys.argv[1:]
    stamp = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%S%fZ")
    output = Path(results_dir).resolve() / stamp
    output.mkdir(parents=True)
    port_path = output / "server.port"
    command = [java, "--enable-native-access=ALL-UNNAMED", "-Xms1g", "-Xmx1g", "-cp", classpath, "mixed.MixedKt", str(port_path)]
    metadata = {
        "utc": stamp,
        "platform": platform.platform(), "python": sys.version,
        "java": subprocess.run([java, "-version"], capture_output=True, text=True, check=True).stderr.strip(),
        "command": command, "order": ORDER, "fast_rate_per_second": FAST_RATE, "slow_rate_per_second": SLOW_RATE,
        "fast_connections": FAST_LANES, "slow_connections": SLOW_LANES, "warmup_seconds_each": WARMUP_SECONDS,
        "measure_seconds_each": MEASURE_SECONDS, "netty_io_threads": 2, "synchronous_wait_ms": 50,
    }
    try:
        metadata["commit"] = subprocess.check_output(
            ["git", "rev-parse", "HEAD"], text=True, stderr=subprocess.DEVNULL
        ).strip()
        metadata["working_tree_dirty"] = bool(subprocess.check_output(
            ["git", "status", "--porcelain"], stderr=subprocess.DEVNULL
        ))
    except (FileNotFoundError, subprocess.CalledProcessError):
        pass  # Source archives have no Git metadata.
    (output / "environment.json").write_text(json.dumps(metadata, indent=2) + "\n")
    with (output / "server.log").open("w") as log:
        server = subprocess.Popen(command, stdout=log, stderr=subprocess.STDOUT)
        try:
            deadline = time.monotonic() + 20
            while not (port_path.exists() and port_path.stat().st_size):
                if server.poll() is not None or time.monotonic() >= deadline:
                    raise RuntimeError(f"Server failed to start. See {output}/server.log.")
                time.sleep(0.05)
            measure(int(port_path.read_text()), output)
        finally:
            if server.poll() is None:
                server.terminate()
                try:
                    server.wait(timeout=20)
                except subprocess.TimeoutExpired:
                    server.kill()
                    server.wait()
    print(output)


if __name__ == "__main__":
    main()
