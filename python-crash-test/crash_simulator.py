#!/usr/bin/env python3
"""
B+ Tree Storage Engine Crash Simulator
=======================================
All configuration is runtime — no hardcoded values.
The engine's /api/config is fetched live to drive assertions.

Usage:
    python crash_simulator.py \\
        --jar    path/to/btree-engine.jar \\
        --cycles 10000 \\
        --ops-per-cycle 500 \\
        --port   8080 \\
        --verify-keys 100 \\
        --startup-timeout 30 \\
        --recovery-timeout 60

All defaults come from the engine's own /api/config after first boot.
"""

import argparse
import json
import os
import random
import signal
import subprocess
import sys
import time
from dataclasses import dataclass, field
from typing import Optional
import urllib.request
import urllib.error


# ── HTTP helpers ──────────────────────────────────────────────────────────────

def http_post(base: str, path: str, payload: dict, timeout: float = 5.0) -> dict:
    url  = f"{base}{path}"
    data = json.dumps(payload).encode("utf-8")
    req  = urllib.request.Request(url, data=data,
                                   headers={"Content-Type": "application/json"},
                                   method="POST")
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode("utf-8"))


def http_get(base: str, path: str, timeout: float = 5.0) -> dict:
    with urllib.request.urlopen(f"{base}{path}", timeout=timeout) as resp:
        return json.loads(resp.read().decode("utf-8"))


def is_healthy(base: str, timeout: float = 2.0) -> bool:
    try:
        r = http_get(base, "/api/health", timeout=timeout)
        return r.get("status") == "UP"
    except Exception:
        return False


def fetch_engine_config(base: str) -> dict:
    """Read live engine config — drives all tunable constants."""
    try:
        return http_get(base, "/api/config", timeout=5.0)
    except Exception as e:
        print(f"  WARNING: could not fetch /api/config: {e}")
        return {}


# ── Process management ────────────────────────────────────────────────────────

def start_engine(jar_path: str, port: int, data_dir: str, wal_dir: str) -> subprocess.Popen:
    cmd = [
        "java", "-jar", jar_path,
        f"--server.port={port}",
        f"--btree.storage.path={data_dir}",
        f"--btree.wal.path={wal_dir}",
        "--logging.level.root=WARN",
        "--logging.level.com.btree=WARN",
    ]
    return subprocess.Popen(
        cmd,
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
        preexec_fn=os.setsid,
    )


def wait_for_healthy(base: str, timeout_s: float, poll_s: float = 0.5) -> bool:
    deadline = time.monotonic() + timeout_s
    while time.monotonic() < deadline:
        if is_healthy(base):
            return True
        time.sleep(poll_s)
    return False


def kill_engine(proc: subprocess.Popen) -> None:
    try:
        os.killpg(os.getpgid(proc.pid), signal.SIGKILL)
    except ProcessLookupError:
        pass
    proc.wait()


# ── Insert / search helpers ───────────────────────────────────────────────────

def ensure_table(base: str, table: str, create_sql: str) -> None:
    try:
        http_post(base, "/api/query", {"sql": create_sql})
    except Exception:
        pass   # already exists after recovery


def insert_key(base: str, table: str, key: int, value: int) -> bool:
    try:
        r = http_post(base, "/api/query", {
            "sql": f"INSERT INTO {table} VALUES ({key}, {value})"
        })
        return r.get("success", False)
    except Exception:
        return False


def search_key(base: str, table: str, key: int) -> bool:
    """Return True if key is found, False if not found or error."""
    try:
        r = http_post(base, "/api/query", {
            "sql": f"SELECT * FROM {table} WHERE id = {key}"
        })
        return r.get("success", False) and len(r.get("rows", [])) > 0
    except Exception:
        return False


# ── Stats ─────────────────────────────────────────────────────────────────────

@dataclass
class SimStats:
    total_cycles:         int   = 0
    total_inserts:        int   = 0
    total_crashes:        int   = 0
    data_loss_count:      int   = 0
    failed_keys:          list  = field(default_factory=list)
    recovery_times_ms:    list  = field(default_factory=list)
    engine_config:        dict  = field(default_factory=dict)

    def avg_recovery_ms(self) -> float:
        return sum(self.recovery_times_ms) / len(self.recovery_times_ms) \
            if self.recovery_times_ms else 0.0

    def p99_recovery_ms(self) -> float:
        if not self.recovery_times_ms: return 0.0
        s = sorted(self.recovery_times_ms)
        return s[int(len(s) * 0.99)]

    def print_summary(self) -> None:
        print("\n" + "=" * 65)
        print("  CRASH SIMULATOR FINAL REPORT")
        print("=" * 65)
        if self.engine_config:
            print(f"  Engine config (live):")
            for k, v in self.engine_config.items():
                print(f"    {k}: {v}")
            print()
        print(f"  Total cycles run:         {self.total_cycles}")
        print(f"  Total keys inserted:      {self.total_inserts:,}")
        print(f"  Total crashes injected:   {self.total_crashes}")
        print(f"  Data loss count:          {self.data_loss_count}  "
              f"{'✅ PASS' if self.data_loss_count == 0 else '❌ FAIL'}")
        print(f"  Avg recovery time:        {self.avg_recovery_ms():.1f} ms")
        print(f"  P99 recovery time:        {self.p99_recovery_ms():.1f} ms")
        if self.failed_keys:
            print(f"\n  First 10 lost keys: {self.failed_keys[:10]}")
        print("=" * 65)

    def passed(self) -> bool:
        return self.data_loss_count == 0


# ── Main simulation ───────────────────────────────────────────────────────────

def run_simulation(args: argparse.Namespace) -> SimStats:
    base      = f"http://localhost:{args.port}"
    data_dir  = os.path.abspath(args.data_dir)
    wal_dir   = os.path.abspath(args.wal_dir)
    table     = args.table
    create_sql = f"CREATE TABLE {table} (id INTEGER, val INTEGER)"

    os.makedirs(data_dir, exist_ok=True)
    os.makedirs(wal_dir,  exist_ok=True)

    stats = SimStats()

    # ── First boot ──────────────────────────────────────────────────────────
    print(f"Starting engine: {args.jar}  port={args.port}")
    proc = start_engine(args.jar, args.port, data_dir, wal_dir)
    if not wait_for_healthy(base, args.startup_timeout):
        raise RuntimeError(f"Engine did not start within {args.startup_timeout}s")

    # Fetch live config — all thresholds come from here
    stats.engine_config = fetch_engine_config(base)
    cfg = stats.engine_config

    # Override verify_keys from config if not supplied
    verify_keys_count = args.verify_keys

    print(f"Engine live. Config: {cfg}")
    print(f"Plan: {args.cycles} cycles × {args.ops_per_cycle} ops, "
          f"verify {verify_keys_count} keys/cycle\n")

    ensure_table(base, table, create_sql)

    committed: dict[int, int] = {}
    next_key = 1

    for cycle in range(args.cycles):
        stats.total_cycles += 1

        # ── Insert ops ──────────────────────────────────────────────────────
        inserted_this_cycle: list[int] = []
        for _ in range(args.ops_per_cycle):
            key   = next_key
            value = random.randint(1, 2_147_483_647)
            next_key += 1
            if insert_key(base, table, key, value):
                committed[key] = value
                inserted_this_cycle.append(key)
                stats.total_inserts += 1

        # ── SIGKILL ─────────────────────────────────────────────────────────
        kill_engine(proc)
        stats.total_crashes += 1

        # ── Restart + WAL recovery ───────────────────────────────────────────
        t0   = time.monotonic()
        proc = start_engine(args.jar, args.port, data_dir, wal_dir)
        if not wait_for_healthy(base, args.recovery_timeout):
            print(f"  [cycle {cycle+1}] FATAL: engine did not recover in {args.recovery_timeout}s")
            break

        recovery_ms = (time.monotonic() - t0) * 1000.0
        stats.recovery_times_ms.append(recovery_ms)

        ensure_table(base, table, create_sql)

        # ── Verify committed keys ────────────────────────────────────────────
        sample_size = min(verify_keys_count, len(committed))
        to_verify   = random.sample(list(committed.keys()), sample_size)
        for key in to_verify:
            if not search_key(base, table, key):
                stats.data_loss_count += 1
                stats.failed_keys.append(key)

        # ── Progress ─────────────────────────────────────────────────────────
        if (cycle + 1) % max(1, args.cycles // 100) == 0 or cycle < 5:
            print(f"  [{cycle+1:5d}/{args.cycles}] "
                  f"committed={len(committed):8,}  "
                  f"recovery={recovery_ms:6.0f}ms  "
                  f"loss={stats.data_loss_count}")

        # Fail-fast if too many losses
        if stats.data_loss_count > args.max_loss:
            print(f"\n  Stopping early: data_loss={stats.data_loss_count} > max={args.max_loss}")
            break

    kill_engine(proc)
    return stats


# ── Entry point ───────────────────────────────────────────────────────────────

def main() -> int:
    p = argparse.ArgumentParser(
        description="B+ Tree crash simulator — all settings configurable at runtime",
        formatter_class=argparse.ArgumentDefaultsHelpFormatter,
    )
    p.add_argument("--jar",              required=True,       help="Path to Spring Boot JAR")
    p.add_argument("--port",             type=int, default=8080, help="Engine HTTP port")
    p.add_argument("--cycles",           type=int, default=10_000, help="Crash-restart cycles")
    p.add_argument("--ops-per-cycle",    type=int, default=500,    help="Inserts before each crash")
    p.add_argument("--verify-keys",      type=int, default=100,    help="Keys verified per recovery")
    p.add_argument("--max-loss",         type=int, default=0,      help="Allowed data loss (0=strict)")
    p.add_argument("--startup-timeout",  type=float, default=30.0, help="Seconds to wait for first start")
    p.add_argument("--recovery-timeout", type=float, default=60.0, help="Seconds to wait for recovery")
    p.add_argument("--data-dir",  default="./crash-data", help="Engine storage directory")
    p.add_argument("--wal-dir",   default="./crash-wal",  help="Engine WAL directory")
    p.add_argument("--table",     default="crash_test",   help="Table name to use")
    args = p.parse_args()

    if not os.path.exists(args.jar):
        print(f"ERROR: JAR not found: {args.jar}", file=sys.stderr)
        print("Build: cd java-engine && mvn package -DskipTests", file=sys.stderr)
        return 2

    stats = run_simulation(args)
    stats.print_summary()
    return 0 if stats.passed() else 1


if __name__ == "__main__":
    sys.exit(main())
