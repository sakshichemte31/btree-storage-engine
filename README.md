# 🌲 B+ Tree Storage Engine — MLH Edition v2.0

A production-grade disk-based B+ Tree with WAL crash recovery, LRU buffer pool,
bloom filters, and a live React dashboard.

---

## ⚡ Run in 2 steps — no PostgreSQL, no Java, no Node needed

**The only thing you need is [Docker Desktop](https://www.docker.com/products/docker-desktop) (free).**

Docker handles PostgreSQL, Java, and the React frontend automatically.

### Mac / Linux
```bash
./START.sh
```

### Windows
Double-click **START.bat**

That's it. The script:
1. Checks Docker is running
2. Starts PostgreSQL, Java engine, and React dashboard in containers
3. Waits until everything is healthy
4. Opens your browser automatically

First run builds images (~3-5 min). Every run after that takes ~20 seconds.

---

## 🌐 What opens

| URL | What it is |
|-----|-----------|
| http://localhost:3000 | React Dashboard |
| http://localhost:3000/repl | **SQL REPL Terminal** — type SQL live |
| http://localhost:3000/wal | **WAL Replay Visualizer** — animated crash recovery |
| http://localhost:3000/heatmap | **Buffer Pool Heatmap** — live page heat grid |
| http://localhost:3000/chaos | **Chaos Mode** — one-click crash + recovery demo |
| http://localhost:3000/benchmark | Live benchmark charts |
| http://localhost:8080/api/stats | Raw JSON API |

---

## 🎮 Quick demo (60 seconds)

Go to **http://localhost:3000/repl** and paste these one by one:

```sql
CREATE TABLE users (id INTEGER, name VARCHAR, score INTEGER)
INSERT INTO users VALUES (1, alice, 95)
INSERT INTO users VALUES (2, bob, 87)
SELECT * FROM users WHERE id = 1
SELECT * FROM users WHERE id BETWEEN 1 AND 2
EXPLAIN SELECT * FROM users WHERE id = 1
```

Then go to **/chaos** → click **💥 Inject Chaos** → watch WAL REDO recovery live.

---

## ⏹ Stop

### Mac / Linux
```bash
./STOP.sh
```

### Windows
Double-click **STOP.bat**

### Start completely fresh (wipe all data)
```bash
docker compose down -v
```

---

## 🔧 Run inside VS Code (optional)

1. Open this folder in VS Code
2. Press **Ctrl+Shift+B** (or Terminal → Run Build Task)
3. Select **🚀 Start Everything (Docker)**

All tasks are in `.vscode/tasks.json` — start, stop, logs, restart, reset.

---

## 📐 Architecture

```
┌─────────────────┐     WebSocket      ┌──────────────────┐
│  React Dashboard│◄───────────────────│  Spring Boot API  │
│  (port 3000)    │     REST /api/*    │  (port 8080)      │
└─────────────────┘                    └────────┬─────────┘
                                                │
                              ┌─────────────────┼─────────────────┐
                              │                 │                 │
                        ┌─────▼────┐    ┌───────▼──────┐  ┌──────▼──────┐
                        │ B+ Tree  │    │  LRU Buffer  │  │  WAL Manager│
                        │ (order   │    │  Pool        │  │  (REDO-only │
                        │  100)    │    │  (256 pages) │  │   recovery) │
                        └─────┬────┘    └──────────────┘  └─────────────┘
                              │
                        ┌─────▼────┐    ┌──────────────┐
                        │  Disk    │    │  PostgreSQL  │
                        │  (NIO)   │    │  (metadata)  │
                        └──────────┘    └──────────────┘
```

## ✨ Features

| Layer | What's built |
|-------|-------------|
| **Core** | B+ Tree (insert, search, range, delete), node split/merge, order=100 |
| **Storage** | 4096-byte pages, NIO FileChannel, free page list |
| **Buffer Pool** | 256-page LRU cache, pin/unpin, dirty tracking, hit rate metrics |
| **WAL** | Binary append-only log, REDO-only recovery, fuzzy checkpointing |
| **Query** | SQL-like parser: CREATE, INSERT, SELECT, BETWEEN, DELETE, EXPLAIN |
| **Bloom Filter** | Probabilistic pre-filter, 1% FPR, saves disk I/O on misses |
| **Transactions** | BEGIN/COMMIT/ABORT, timeout cleanup, batch operations |
| **Dashboard** | Benchmark charts, SQL REPL, WAL replay, buffer heatmap, chaos mode |
| **CI/CD** | GitHub Actions: unit tests → crash test → 1M benchmark → PR comment |
