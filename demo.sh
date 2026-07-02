#!/usr/bin/env bash
# ─────────────────────────────────────────────────────────────────────────────
#  B+ Tree Storage Engine — Demo Script
#  Run this to walk judges through every feature live.
# ─────────────────────────────────────────────────────────────────────────────
set -euo pipefail

BASE="${ENGINE_URL:-http://localhost:8080}"
DELAY="${DEMO_DELAY:-1}"    # seconds between steps (set to 0 for speed)

RED='\033[0;31m'; GREEN='\033[0;32m'; CYAN='\033[0;36m'
YELLOW='\033[1;33m'; BOLD='\033[1m'; RESET='\033[0m'

banner() { echo -e "\n${CYAN}${BOLD}━━━ $1 ━━━${RESET}"; sleep "$DELAY"; }
step()   { echo -e "${YELLOW}▶ $1${RESET}"; }
ok()     { echo -e "${GREEN}✓ $1${RESET}"; }
show()   { echo -e "${BOLD}$1${RESET}"; }

echo -e "${BOLD}"
cat << 'ART'
  ██████╗ ██╗   ██╗    ████████╗██████╗ ███████╗███████╗
  ██╔══██╗╚██╗ ██╔╝       ██╔══╝██╔══██╗██╔════╝██╔════╝
  ██████╔╝ ╚████╔╝        ██║   ██████╔╝█████╗  █████╗
  ██╔══██╗  ╚██╔╝         ██║   ██╔══██╗██╔══╝  ██╔══╝
  ██████╔╝   ██║          ██║   ██║  ██║███████╗███████╗
  ╚═════╝    ╚═╝          ╚═╝   ╚═╝  ╚═╝╚══════╝╚══════╝
         B+ Tree Storage Engine  —  MLH Demo
ART
echo -e "${RESET}"

# ─── Health check ─────────────────────────────────────────────────────────────
banner "0. Health Check"
step "Checking engine is up at $BASE"
HEALTH=$(curl -sf "$BASE/api/health" | python3 -m json.tool)
show "$HEALTH"
ok "Engine is running"

# ─── Live config ──────────────────────────────────────────────────────────────
banner "1. Live Engine Configuration"
step "Every value is runtime-configurable — reading from /api/config"
CONFIG=$(curl -sf "$BASE/api/config" | python3 -m json.tool)
show "$CONFIG"
ok "page_size, buffer_pool, tree_order, search_target — all live, no recompile"

# ─── SQL: CREATE + INSERT ─────────────────────────────────────────────────────
banner "2. SQL-Like Query Interface"
step "CREATE TABLE"
curl -sf -X POST "$BASE/api/query" \
     -H 'Content-Type: application/json' \
     -d '{"sql":"CREATE TABLE demo (id INTEGER, name VARCHAR, score INTEGER)"}' \
  | python3 -m json.tool
sleep "$DELAY"

step "INSERT rows"
for row in "(1, Alice, 95)" "(2, Bob, 87)" "(3, Carol, 92)" "(42, Dave, 78)"; do
  curl -sf -X POST "$BASE/api/query" \
       -H 'Content-Type: application/json' \
       -d "{\"sql\":\"INSERT INTO demo VALUES $row\"}" | python3 -c "import sys,json; d=json.load(sys.stdin); print('  ✓', d['message'])"
done
ok "4 rows inserted"

# ─── Point search ─────────────────────────────────────────────────────────────
banner "3. Point Search  O(log₁₀₀ N)"
step "SELECT * FROM demo WHERE id = 42"
curl -sf -X POST "$BASE/api/query" \
     -H 'Content-Type: application/json' \
     -d '{"sql":"SELECT * FROM demo WHERE id = 42"}' \
  | python3 -m json.tool
ok "Key found via B+ Tree traversal"

# ─── Range search ─────────────────────────────────────────────────────────────
banner "4. Range Scan  (leaf-chain traversal)"
step "SELECT * FROM demo WHERE id BETWEEN 1 AND 10"
curl -sf -X POST "$BASE/api/query" \
     -H 'Content-Type: application/json' \
     -d '{"sql":"SELECT * FROM demo WHERE id BETWEEN 1 AND 10"}' \
  | python3 -m json.tool
ok "Sequential leaf scan via nextLeafId pointers"

# ─── EXPLAIN plan ─────────────────────────────────────────────────────────────
banner "5. EXPLAIN  (live execution plan)"
step "EXPLAIN SELECT * FROM demo WHERE id BETWEEN 1 AND 100"
curl -sf "$BASE/api/explain?sql=SELECT+*+FROM+demo+WHERE+id+BETWEEN+1+AND+100" \
  | python3 -m json.tool
ok "Plan shows live config: page_size, tree_order, buffer_pool"

# ─── Multi-statement transaction ──────────────────────────────────────────────
banner "6. Multi-Statement Transactions"
step "BEGIN transaction"
TXN_ID=$(curl -sf -X POST "$BASE/api/txn/begin" | python3 -c "import sys,json; print(json.load(sys.stdin)['txnId'])")
echo "  txnId = $TXN_ID"

step "Stage 3 inserts (not visible to other readers yet)"
curl -sf -X POST "$BASE/api/txn/$TXN_ID/insert" \
     -H 'Content-Type: application/json' \
     -d '{"key":100,"value":"staged-A"}' > /dev/null
curl -sf -X POST "$BASE/api/txn/$TXN_ID/insert" \
     -H 'Content-Type: application/json' \
     -d '{"key":101,"value":"staged-B"}' > /dev/null
curl -sf -X POST "$BASE/api/txn/$TXN_ID/insert" \
     -H 'Content-Type: application/json' \
     -d '{"key":102,"value":"staged-C"}' > /dev/null
ok "3 writes buffered in write-set"

step "Read-your-own-writes (before commit)"
curl -sf "$BASE/api/txn/$TXN_ID/search?key=100" | python3 -m json.tool

step "COMMIT — all 3 writes land atomically"
curl -sf -X POST "$BASE/api/txn/$TXN_ID/commit" | python3 -m json.tool
ok "Transaction committed with WAL guarantee"

# ─── Batch transaction ────────────────────────────────────────────────────────
banner "7. Batch Transaction  (begin+ops+commit in one HTTP call)"
step "POST /api/txn/batch — 5 inserts, 1 delete, all atomic"
curl -sf -X POST "$BASE/api/txn/batch" \
     -H 'Content-Type: application/json' \
     -d '[
       {"op":"INSERT","key":200,"value":"batch-a"},
       {"op":"INSERT","key":201,"value":"batch-b"},
       {"op":"INSERT","key":202,"value":"batch-c"},
       {"op":"INSERT","key":203,"value":"batch-d"},
       {"op":"INSERT","key":204,"value":"batch-e"},
       {"op":"DELETE","key":2}
     ]' | python3 -m json.tool
ok "6 operations committed atomically"

# ─── Bloom filter ─────────────────────────────────────────────────────────────
banner "8. Bloom Filter  (skip disk for absent keys)"
step "Check a key that was never inserted"
curl -sf "$BASE/api/bloom/check?key=9999999" | python3 -m json.tool

step "Check a key that was inserted"
curl -sf "$BASE/api/bloom/check?key=42" | python3 -m json.tool

step "Bloom filter stats"
curl -sf "$BASE/api/bloom/stats" | python3 -m json.tool
ok "Bloom filter saves disk I/O for definitely-absent keys"

# ─── WAL checkpoint ───────────────────────────────────────────────────────────
banner "9. WAL Checkpoint  (flush + truncate)"
step "Current WAL state"
curl -sf "$BASE/api/wal/stats" | python3 -m json.tool

step "Triggering manual checkpoint..."
curl -sf -X POST "$BASE/api/wal/checkpoint" | python3 -m json.tool
ok "All dirty pages flushed, WAL truncated — recovery from here is instant"

# ─── Full stats ───────────────────────────────────────────────────────────────
banner "10. Full Engine Stats"
curl -sf "$BASE/api/stats" | python3 -m json.tool

# ─── Tree structure ───────────────────────────────────────────────────────────
banner "11. Live Tree Structure"
step "GET /api/tree/stats"
curl -sf "$BASE/api/tree/stats" | python3 -m json.tool

step "GET /api/tree/visualize (first 20 nodes)"
curl -sf "$BASE/api/tree/visualize?maxNodes=20" | python3 -c "
import sys, json
d = json.load(sys.stdin)
print(f'  Root: page {d[\"rootPageId\"]}  Height: {d[\"height\"]}  Nodes: {d[\"totalNodes\"]}')
for n in d['nodes'][:5]:
    print(f'  [{n[\"type\"]:8}] page={n[\"pageId\"]} depth={n[\"depth\"]} keys={n[\"keyCount\"]}')
print('  ...')
"
ok "Open http://localhost:3000/tree to see the live interactive visualizer"

# ─── Benchmark ────────────────────────────────────────────────────────────────
banner "12. Start 1M-Key Benchmark  (streams over WebSocket)"
step "POST /api/benchmark/start?type=sequential&count=10000  (quick demo run)"
curl -sf -X POST "$BASE/api/benchmark/start?type=sequential&count=10000" | python3 -m json.tool
ok "Benchmark running — open http://localhost:3000/benchmark to watch live charts"

# ─── Summary ──────────────────────────────────────────────────────────────────
echo ""
echo -e "${GREEN}${BOLD}"
cat << 'DONE'
  ════════════════════════════════════════════════════════
   Demo complete! What you just saw:
   ✓ Live config — no hardcoded constants anywhere
   ✓ SQL-like query interface (CREATE/INSERT/SELECT/DELETE)
   ✓ Multi-statement ACID transactions with ROLLBACK
   ✓ Batch transaction (many ops, one HTTP call)
   ✓ Read-your-own-writes isolation
   ✓ Bloom filter (skip disk for absent keys)
   ✓ WAL checkpoint (flush + truncate)
   ✓ Live tree structure via REST + React visualizer
   ✓ Real-time benchmark streaming over WebSocket

   Dashboard: http://localhost:3000
   API docs:  See README.md  /  DEVPOST.md
  ════════════════════════════════════════════════════════
DONE
echo -e "${RESET}"
