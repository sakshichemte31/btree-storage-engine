#!/usr/bin/env python3
"""
B+ Tree Load Generator
======================
Fires concurrent writers and readers at the engine REST API.
Reports throughput, latency percentiles, and error rate in real time.

Usage:
    python load_generator.py \\
        --url    http://localhost:8080 \\
        --writers 10 \\
        --readers 20 \\
        --duration 60 \\
        --batch-size 100 \\
        --report-interval 5

The generator:
  - Writer threads: INSERT random keys in batches via /api/txn/batch
  - Reader threads: SELECT random keys via /api/query
  - Range threads:  SELECT BETWEEN random ranges via /api/query
  - Reports: ops/sec, p50/p95/p99 latency, error rate every N seconds
"""

import argparse
import json
import random
import sys
import threading
import time
import urllib.request
import urllib.error
from collections import deque
from dataclasses import dataclass, field
from typing import Optional


# ── HTTP helpers ──────────────────────────────────────────────────────────────

def post(url: str, payload: dict, timeout: float = 10.0) -> tuple[dict, float]:
    t0 = time.monotonic()
    data = json.dumps(payload).encode()
    req  = urllib.request.Request(url, data=data,
                                   headers={"Content-Type": "application/json"},
                                   method="POST")
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return json.loads(r.read()), (time.monotonic() - t0) * 1000.0

def get(url: str, timeout: float = 10.0) -> tuple[dict, float]:
    t0 = time.monotonic()
    with urllib.request.urlopen(url, timeout=timeout) as r:
        return json.loads(r.read()), (time.monotonic() - t0) * 1000.0

def is_up(base: str) -> bool:
    try:
        get(f"{base}/api/health", timeout=2.0)
        return True
    except Exception:
        return False


# ── Shared metrics ────────────────────────────────────────────────────────────

@dataclass
class Metrics:
    lock:       threading.Lock = field(default_factory=threading.Lock)
    latencies:  deque          = field(default_factory=lambda: deque(maxlen=100_000))
    ops:        int            = 0
    errors:     int            = 0
    start_time: float          = field(default_factory=time.monotonic)

    def record(self, latency_ms: float, error: bool = False) -> None:
        with self.lock:
            self.ops += 1
            if error:
                self.errors += 1
            else:
                self.latencies.append(latency_ms)

    def snapshot(self) -> dict:
        with self.lock:
            elapsed = time.monotonic() - self.start_time
            ops     = self.ops
            errs    = self.errors
            lats    = sorted(self.latencies)

        tps  = ops / elapsed if elapsed > 0 else 0
        n    = len(lats)
        p50  = lats[int(n * 0.50)] if n > 0 else 0
        p95  = lats[int(n * 0.95)] if n > 0 else 0
        p99  = lats[int(n * 0.99)] if n > 0 else 0
        avg  = sum(lats) / n       if n > 0 else 0
        err_pct = errs * 100.0 / ops if ops > 0 else 0

        return {
            "elapsed_s":  round(elapsed, 1),
            "total_ops":  ops,
            "tps":        round(tps, 1),
            "avg_ms":     round(avg, 3),
            "p50_ms":     round(p50, 3),
            "p95_ms":     round(p95, 3),
            "p99_ms":     round(p99, 3),
            "errors":     errs,
            "error_pct":  round(err_pct, 2),
        }


# ── Worker threads ────────────────────────────────────────────────────────────

class WriterThread(threading.Thread):
    def __init__(self, base: str, metrics: Metrics, batch_size: int,
                 stop: threading.Event, thread_id: int):
        super().__init__(daemon=True, name=f"Writer-{thread_id}")
        self.base       = base
        self.metrics    = metrics
        self.batch_size = batch_size
        self.stop       = stop
        self.next_key   = thread_id * 10_000_000  # partition key space per thread

    def run(self) -> None:
        url = f"{self.base}/api/txn/batch"
        while not self.stop.is_set():
            ops = []
            for _ in range(self.batch_size):
                ops.append({
                    "op":    "INSERT",
                    "key":   self.next_key,
                    "value": f"loadgen-{self.next_key}-{random.randint(0, 999999)}"
                })
                self.next_key += 1
            try:
                _, lat = post(url, ops)
                self.metrics.record(lat)
            except Exception:
                self.metrics.record(0, error=True)


class ReaderThread(threading.Thread):
    def __init__(self, base: str, metrics: Metrics, stop: threading.Event, thread_id: int):
        super().__init__(daemon=True, name=f"Reader-{thread_id}")
        self.base    = base
        self.metrics = metrics
        self.stop    = stop

    def run(self) -> None:
        url = f"{self.base}/api/query"
        while not self.stop.is_set():
            key = random.randint(1, 50_000_000)
            try:
                _, lat = post(url, {"sql": f"SELECT * FROM loadgen WHERE id = {key}"})
                self.metrics.record(lat)
            except Exception:
                self.metrics.record(0, error=True)


class RangeThread(threading.Thread):
    def __init__(self, base: str, metrics: Metrics, stop: threading.Event, thread_id: int):
        super().__init__(daemon=True, name=f"Range-{thread_id}")
        self.base    = base
        self.metrics = metrics
        self.stop    = stop

    def run(self) -> None:
        url = f"{self.base}/api/query"
        while not self.stop.is_set():
            start = random.randint(1, 49_000_000)
            end   = start + random.randint(100, 10_000)
            try:
                _, lat = post(url, {"sql": f"SELECT * FROM loadgen WHERE id BETWEEN {start} AND {end}"})
                self.metrics.record(lat)
            except Exception:
                self.metrics.record(0, error=True)


# ── Reporter ──────────────────────────────────────────────────────────────────

class Reporter(threading.Thread):
    def __init__(self, metrics: Metrics, interval_s: int, stop: threading.Event):
        super().__init__(daemon=True, name="Reporter")
        self.metrics    = metrics
        self.interval_s = interval_s
        self.stop       = stop

    def run(self) -> None:
        while not self.stop.is_set():
            time.sleep(self.interval_s)
            snap = self.metrics.snapshot()
            print(
                f"  [{snap['elapsed_s']:6.1f}s] "
                f"tps={snap['tps']:8.1f}  "
                f"avg={snap['avg_ms']:7.3f}ms  "
                f"p50={snap['p50_ms']:7.3f}ms  "
                f"p95={snap['p95_ms']:7.3f}ms  "
                f"p99={snap['p99_ms']:7.3f}ms  "
                f"ops={snap['total_ops']:9,}  "
                f"err={snap['error_pct']:.2f}%",
                flush=True
            )


# ── Setup ─────────────────────────────────────────────────────────────────────

def ensure_table(base: str, table: str) -> None:
    try:
        post(f"{base}/api/query",
             {"sql": f"CREATE TABLE {table} (id INTEGER, val VARCHAR)"})
    except Exception:
        pass


# ── Main ──────────────────────────────────────────────────────────────────────

def main() -> int:
    p = argparse.ArgumentParser(
        description="B+ Tree load generator — concurrent writers + readers",
        formatter_class=argparse.ArgumentDefaultsHelpFormatter,
    )
    p.add_argument("--url",             default="http://localhost:8080")
    p.add_argument("--writers",   type=int, default=5,  help="Writer thread count")
    p.add_argument("--readers",   type=int, default=10, help="Point-read thread count")
    p.add_argument("--ranges",    type=int, default=2,  help="Range-scan thread count")
    p.add_argument("--duration",  type=int, default=60, help="Test duration in seconds")
    p.add_argument("--batch-size",type=int, default=50, help="Inserts per writer batch")
    p.add_argument("--report-interval", type=int, default=5, help="Report interval in seconds")
    p.add_argument("--table",           default="loadgen")
    args = p.parse_args()

    print(f"Checking engine at {args.url}...")
    if not is_up(args.url):
        print("ERROR: Engine not reachable.", file=sys.stderr)
        return 1
    print(f"Engine up. Starting load: {args.writers}W + {args.readers}R + {args.ranges}Range "
          f"for {args.duration}s\n")

    ensure_table(args.url, args.table)

    metrics = Metrics()
    stop    = threading.Event()

    threads = []
    for i in range(args.writers):
        threads.append(WriterThread(args.url, metrics, args.batch_size, stop, i))
    for i in range(args.readers):
        threads.append(ReaderThread(args.url, metrics, stop, i))
    for i in range(args.ranges):
        threads.append(RangeThread(args.url, metrics, stop, i))

    reporter = Reporter(metrics, args.report_interval, stop)
    threads.append(reporter)

    print(f"  {'elapsed':>8}  {'tps':>10}  {'avg':>10}  {'p50':>10}  {'p95':>10}  {'p99':>10}  {'ops':>12}  {'err%':>7}")
    print("  " + "-" * 90)

    for t in threads:
        t.start()

    try:
        time.sleep(args.duration)
    except KeyboardInterrupt:
        print("\nInterrupted.")

    stop.set()
    for t in threads:
        t.join(timeout=3.0)

    # Final summary
    snap = metrics.snapshot()
    print("\n" + "=" * 65)
    print("  LOAD GENERATOR FINAL SUMMARY")
    print("=" * 65)
    print(f"  Duration:    {snap['elapsed_s']}s")
    print(f"  Total ops:   {snap['total_ops']:,}")
    print(f"  Throughput:  {snap['tps']:,.1f} ops/sec")
    print(f"  Avg latency: {snap['avg_ms']:.3f} ms")
    print(f"  P50:         {snap['p50_ms']:.3f} ms")
    print(f"  P95:         {snap['p95_ms']:.3f} ms")
    print(f"  P99:         {snap['p99_ms']:.3f} ms")
    print(f"  Errors:      {snap['errors']} ({snap['error_pct']:.2f}%)")
    print("=" * 65)
    return 0


if __name__ == "__main__":
    sys.exit(main())
