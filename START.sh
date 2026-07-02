#!/bin/bash
# ─────────────────────────────────────────────────────────────
#  B+ Tree Engine — One-command launcher (Mac / Linux)
#  Just run:  ./START.sh
# ─────────────────────────────────────────────────────────────

set -e
RED='\033[0;31m'; GREEN='\033[0;32m'; YELLOW='\033[1;33m'
CYAN='\033[0;36m'; BOLD='\033[1m'; NC='\033[0m'

echo ""
echo -e "${CYAN}${BOLD}"
echo "  ██████╗ ████████╗██████╗ ███████╗███████╗"
echo "  ██╔══██╗╚══██╔══╝██╔══██╗██╔════╝██╔════╝"
echo "  ██████╔╝   ██║   ██████╔╝█████╗  █████╗  "
echo "  ██╔══██╗   ██║   ██╔══██╗██╔══╝  ██╔══╝  "
echo "  ██████╔╝   ██║   ██║  ██║███████╗███████╗ "
echo "  ╚═════╝    ╚═╝   ╚═╝  ╚═╝╚══════╝╚══════╝"
echo -e "${NC}"
echo -e "${BOLD}  B+ Tree Storage Engine — MLH Edition v2.0${NC}"
echo ""

# ── Step 1: Check Docker ──────────────────────────────────────
echo -e "${YELLOW}[1/3] Checking Docker...${NC}"
if ! command -v docker &>/dev/null; then
  echo -e "${RED}✗ Docker not found.${NC}"
  echo ""
  echo "  Install Docker Desktop from: https://www.docker.com/products/docker-desktop"
  echo "  It's free. Install it, start it, then run this script again."
  exit 1
fi

if ! docker info &>/dev/null; then
  echo -e "${RED}✗ Docker is installed but not running.${NC}"
  echo ""
  echo "  → Open Docker Desktop app and wait for it to say 'Docker is running'"
  echo "  → Then run this script again"
  exit 1
fi

echo -e "${GREEN}✓ Docker is running${NC}"

# ── Step 2: Check docker compose ─────────────────────────────
echo -e "${YELLOW}[2/3] Checking Docker Compose...${NC}"
if docker compose version &>/dev/null 2>&1; then
  COMPOSE="docker compose"
elif command -v docker-compose &>/dev/null; then
  COMPOSE="docker-compose"
else
  echo -e "${RED}✗ Docker Compose not found.${NC}"
  echo "  Update Docker Desktop to get Compose v2 built in."
  exit 1
fi
echo -e "${GREEN}✓ $($COMPOSE version --short 2>/dev/null || echo 'found')${NC}"

# ── Step 3: Launch ────────────────────────────────────────────
echo -e "${YELLOW}[3/3] Starting all services...${NC}"
echo ""
echo "  This will start:"
echo "  • PostgreSQL  (port 5432) — auto-configured, no setup needed"
echo "  • Java Engine (port 8080) — B+ Tree core + REST API"
echo "  • React UI    (port 3000) — live dashboard"
echo ""
echo "  First run builds Docker images (~3-5 min). Subsequent runs: ~20 sec."
echo ""

$COMPOSE up --build -d

# ── Wait for engine to be healthy ────────────────────────────
echo ""
echo -e "${YELLOW}Waiting for engine to be ready...${NC}"
TRIES=0
MAX=60
until curl -sf http://localhost:8080/api/health >/dev/null 2>&1; do
  TRIES=$((TRIES+1))
  if [ $TRIES -ge $MAX ]; then
    echo ""
    echo -e "${RED}✗ Engine didn't start in time. Check logs:${NC}"
    echo "  $COMPOSE logs btree-engine"
    exit 1
  fi
  printf "."
  sleep 3
done

echo ""
echo ""
echo -e "${GREEN}${BOLD}✓ Everything is running!${NC}"
echo ""
echo -e "${CYAN}┌─────────────────────────────────────────────────┐"
echo -e "│                                                 │"
echo -e "│   Dashboard  →  ${BOLD}http://localhost:3000${NC}${CYAN}           │"
echo -e "│   API        →  http://localhost:8080/api       │"
echo -e "│                                                 │"
echo -e "│   Pages:                                        │"
echo -e "│   /repl      →  SQL REPL Terminal               │"
echo -e "│   /wal       →  WAL Replay Visualizer           │"
echo -e "│   /heatmap   →  Buffer Pool Heatmap             │"
echo -e "│   /chaos     →  Chaos Mode (crash simulator)    │"
echo -e "│   /benchmark →  Live benchmark charts           │"
echo -e "│                                                 │"
echo -e "└─────────────────────────────────────────────────┘${NC}"
echo ""
echo -e "  ${BOLD}Quick demo SQL (paste in /repl):${NC}"
echo -e "  ${CYAN}CREATE TABLE users (id INTEGER, name VARCHAR)${NC}"
echo -e "  ${CYAN}INSERT INTO users VALUES (1, alice)${NC}"
echo -e "  ${CYAN}SELECT * FROM users WHERE id = 1${NC}"
echo ""
echo -e "  To stop everything:  ${BOLD}./STOP.sh${NC}"
echo -e "  To view logs:        ${BOLD}$COMPOSE logs -f btree-engine${NC}"
echo ""

# Open browser automatically
if command -v open &>/dev/null; then
  open http://localhost:3000
elif command -v xdg-open &>/dev/null; then
  xdg-open http://localhost:3000
fi
