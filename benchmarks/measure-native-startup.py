"""Measure the first liveness response from fresh JVM and native processes of the native-check sample."""

import argparse
import http.client
import json
import os
import platform
import socket
import subprocess
import tempfile
import time
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
HOST = "127.0.0.1"
ENDPOINT = "/health/live"
POLL_SECONDS = 0.010
ORDER = ("jvm", "native", "native", "jvm", "jvm", "native")


def rss_kib(pid):
    try:
        return int(subprocess.check_output(["ps", "-o", "rss=", "-p", str(pid)], text=True).strip())
    except (OSError, subprocess.CalledProcessError, ValueError):
        return None


def measure(mode, command, output, position):
    with socket.socket() as reserve:
        reserve.bind((HOST, 0))
        port = reserve.getsockname()[1]
    logfile = output / f"{position}-{mode}.log"
    with tempfile.TemporaryDirectory(dir=output) as temp, logfile.open("w") as log:
        settings = [f"-Dvaxcer.server.host={HOST}", f"-Dvaxcer.server.port={port}",
                    "-Dvaxcer.di.mode=generated", "-Dvaxcer.server.transport=nio",
                    f"-Djava.io.tmpdir={temp}", f"-Dvaxcer.server.multipart.location={temp}/uploads"]
        start = time.perf_counter()
        proc = subprocess.Popen([command[0], *settings, *command[1:]], stdout=log, stderr=subprocess.STDOUT)
        try:
            while time.perf_counter() - start < 15:
                if proc.poll() is not None:
                    raise RuntimeError(f"{mode} exited before its first successful response. See {logfile}.")
                conn = http.client.HTTPConnection(HOST, port, timeout=5)
                try:
                    conn.request("GET", ENDPOINT)
                    response = conn.getresponse()
                    body = response.read()
                    elapsed = time.perf_counter() - start
                    if response.status == 200 and json.loads(body) == {"status": "UP"}:
                        return {"position": position, "mode": mode, "first_http_200_ms": round(elapsed * 1000, 3),
                                "rss_kib_after_first_200": rss_kib(proc.pid)}
                except (ConnectionRefusedError, ConnectionResetError):
                    pass
                finally:
                    conn.close()
                time.sleep(POLL_SECONDS)
            raise TimeoutError(f"{mode} did not return a healthy response within 15 seconds. See {logfile}.")
        finally:
            if proc.poll() is None:
                proc.terminate()
                try:
                    proc.wait(timeout=15)
                except subprocess.TimeoutExpired:
                    proc.kill()
                    proc.wait()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--build-dir", type=Path, default=ROOT / "samples/native-check/build",
                        help="sample build directory containing the outputs of installDist and nativeCompile")
    parser.add_argument("--output-dir", type=Path, help="directory for startup.json and process logs")
    args = parser.parse_args()
    build = args.build_dir.resolve()
    if "GRAALVM_HOME" not in os.environ:
        parser.error("Set GRAALVM_HOME to the GraalVM JDK used for nativeCompile.")
    java = Path(os.environ["GRAALVM_HOME"]) / "bin/java"
    image = build / "native/nativeCompile/native-check"
    libs = build / "install/native-check/lib"
    if not java.is_file() or not image.is_file() or not list(libs.glob("native-check-*.jar")):
        parser.error("Check GRAALVM_HOME and run :samples:native-check:installDist and :samples:native-check:nativeCompile.")
    output = args.output_dir
    if output is None:
        parent = ROOT / "build/benchmarks"
        parent.mkdir(parents=True, exist_ok=True)
        output = Path(tempfile.mkdtemp(prefix="native-startup-", dir=parent))
    output = output.resolve()
    output.mkdir(parents=True, exist_ok=True)
    commands = {"jvm": [java, "-cp", str(libs / "*"), "org.vaxcer.samples.nativecheck.NativeCheckApplicationKt"],
                "native": [image]}
    rows = [measure(mode, commands[mode], output, i) for i, mode in enumerate(ORDER, start=1)]
    result = {
        "platform": platform.platform(),
        "java": subprocess.run([java, "-version"], text=True, capture_output=True, check=True).stderr.strip(),
        "endpoint": ENDPOINT, "poll_interval_ms": POLL_SECONDS * 1000,
        "start": "before process launch", "end": "complete HTTP 200 response body",
        "rss": "ps resident set in KiB after first HTTP 200, null if unavailable",
        "configuration": "generated DI, NIO, loopback, default heaps",
        "measurements": rows,
    }
    raw = output / "startup.json"
    raw.write_text(json.dumps(result, indent=2) + "\n")
    print(raw)


if __name__ == "__main__":
    main()
