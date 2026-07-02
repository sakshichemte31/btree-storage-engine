#!/bin/bash
# Stop all B+ Tree Engine services

echo "Stopping B+ Tree Engine..."

if docker compose version &>/dev/null 2>&1; then
  docker compose down
elif command -v docker-compose &>/dev/null; then
  docker-compose down
fi

echo "✓ All services stopped."
echo ""
echo "To remove all data (DB, WAL, pages) and start fresh:"
echo "  docker compose down -v"
