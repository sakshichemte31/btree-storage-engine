# Contributing to B+ Tree Storage Engine

Thank you for your interest! This is a hackathon project that welcomes PRs, bug reports, and ideas.

---

## Quick Start

```bash
git clone https://github.com/yourteam/btree-engine
cd btree-engine

# Engine
cd java-engine && mvn test

# Dashboard
cd react-dashboard && npm install && npm run dev

# Python tools (no pip needed — stdlib only)
python python-crash-test/crash_simulator.py --help
python python-crash-test/load_generator.py --help
```

---

## Project Layout

```
btree-engine/
├── java-engine/src/main/java/com/btree/
│   ├── engine/          Page, PageSerializer, DiskManager, BPlusTree, NodeSerializer, EngineConfig
│   ├── buffer/          BufferPool (LRU)
│   ├── wal/             WalManager, WalRecord, WalCheckpointer, WalController
│   ├── bloom/           BloomFilter, BloomController
│   ├── freelist/        FreePageList
│   ├── txn/             TransactionManager, TransactionController
│   ├── bench/           BenchmarkRunner, BenchmarkController
│   └── api/             QueryParser, QueryController, TreeVisualizerController,
│                        StatsController, GracefulShutdown, WebSocketConfig
├── react-dashboard/src/
│   ├── pages/           BenchmarkPage, QueryPage, TreeVisualizerPage, StatsPage
│   ├── hooks/           useBenchmarkWS, useEngineConfig
│   ├── lib/             api.ts
│   └── components/      StatCard
├── python-crash-test/
│   ├── crash_simulator.py
│   └── load_generator.py
├── .github/workflows/   ci.yml
├── docker-compose.yml
├── demo.sh
├── DEVPOST.md
└── README.md
```

---

## Adding a Feature

### New Java component

1. Create your class in the appropriate `com.btree.*` package
2. Annotate with `@Component` if it needs Spring injection
3. Add any config values to `application.properties` using `${ENV_VAR:default}` syntax
4. Expose them through `EngineConfig` if other components need them
5. Add a `@RestController` if the feature needs an API endpoint
6. Write a unit test in `src/test/java/com/btree/`

**Rule: no hardcoded numbers in business logic.** All tuning knobs go through `EngineConfig`.

### New React page

1. Create `src/pages/YourPage.tsx`
2. Add a route in `App.tsx`
3. Add a nav link in the navbar
4. Use `useEngineConfig()` for any engine-side constants (never hardcode page size, pool capacity, etc.)
5. Use `useBenchmarkWS()` if you need the live metric stream

### New Python tool

1. Create `python-crash-test/your_tool.py`
2. All config via `argparse` — no hardcoded values
3. Call `GET /api/config` after connecting to read live engine settings
4. Use only Python stdlib — no `pip install` required

---

## Code Style

**Java**
- Java 17 — use records, switch expressions, sealed classes where appropriate
- No `RandomAccessFile` anywhere — NIO `FileChannel` only
- Every `@PostConstruct` method must be idempotent
- Log with `java.util.logging.Logger` (no SLF4J/Logback dependency)

**TypeScript / React**
- Functional components + hooks only
- No inline `style` magic numbers — use CSS variables from `index.css`
- All engine constants read from `useEngineConfig()` or live WebSocket stream

**Python**
- stdlib only (`argparse`, `urllib`, `threading`, `json`, `subprocess`, `signal`)
- Type hints encouraged
- `argparse.ArgumentDefaultsHelpFormatter` on every CLI

---

## Running Tests

```bash
# Java unit tests
cd java-engine
mvn test -Dspring.profiles.active=test

# Python syntax check
python3 -m py_compile python-crash-test/crash_simulator.py
python3 -m py_compile python-crash-test/load_generator.py

# Quick crash test (10 cycles)
python python-crash-test/crash_simulator.py \
  --jar java-engine/target/btree-engine-1.0.0.jar \
  --cycles 10 --ops-per-cycle 100

# Quick load test (10 seconds)
python python-crash-test/load_generator.py \
  --writers 2 --readers 4 --duration 10
```

---

## PR Checklist

- [ ] No hardcoded constants in business logic
- [ ] New config values added to `application.properties` and `EngineConfig`
- [ ] Unit test added for any new Java class
- [ ] `mvn test` passes
- [ ] Python syntax check passes (`python3 -m py_compile`)
- [ ] `docker compose build` succeeds

---

## Reporting Bugs

Open a GitHub issue with:
- Engine version / commit SHA
- Steps to reproduce
- Expected vs actual behavior
- Relevant log lines

---

## Ideas for Future Work

- [ ] Secondary indexes (support `WHERE name = 'Alice'` on non-key columns)
- [ ] Concurrent B+ Tree (OLAP read parallelism via read-write lock per node)
- [ ] MVCC (snapshot isolation, full transaction history)
- [ ] WAL streaming replication (send WAL to replica in real time)
- [ ] Page compression (LZ4 before disk write)
- [ ] Persistent bloom filter (serialize to disk across restarts)
- [ ] Query planner (choose index scan vs full scan based on cardinality)
- [ ] `ALTER TABLE` / schema migration

---

## License

MIT
