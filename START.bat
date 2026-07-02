@echo off
:: ─────────────────────────────────────────────────────────────
::  B+ Tree Engine — One-command launcher (Windows)
::  Just double-click START.bat   OR   run it in any terminal
:: ─────────────────────────────────────────────────────────────

title B+ Tree Engine Launcher
color 0B

echo.
echo   ██████╗ ████████╗██████╗ ███████╗███████╗
echo   ██╔══██╗╚══██╔══╝██╔══██╗██╔════╝██╔════╝
echo   ██████╔╝   ██║   ██████╔╝█████╗  █████╗
echo   ██╔══██╗   ██║   ██╔══██╗██╔══╝  ██╔══╝
echo   ██████╔╝   ██║   ██║  ██║███████╗███████╗
echo   ╚═════╝    ╚═╝   ╚═╝  ╚═╝╚══════╝╚══════╝
echo.
echo   B+ Tree Storage Engine — MLH Edition v2.0
echo.

:: ── Check Docker ─────────────────────────────────────────────
echo [1/3] Checking Docker...
docker --version >nul 2>&1
if errorlevel 1 (
    echo.
    echo  X Docker not found.
    echo.
    echo    Install Docker Desktop from:
    echo    https://www.docker.com/products/docker-desktop
    echo.
    echo    It is free. Install it, start it, then run this script again.
    echo.
    pause
    exit /b 1
)

docker info >nul 2>&1
if errorlevel 1 (
    echo.
    echo  X Docker is installed but not running.
    echo.
    echo    Open Docker Desktop and wait for it to say Docker is running
    echo    Then run this script again.
    echo.
    pause
    exit /b 1
)
echo  OK Docker is running

:: ── Check Compose ─────────────────────────────────────────────
echo [2/3] Checking Docker Compose...
docker compose version >nul 2>&1
if errorlevel 1 (
    echo  X Docker Compose not found. Update Docker Desktop.
    pause
    exit /b 1
)
echo  OK Docker Compose found

:: ── Launch ────────────────────────────────────────────────────
echo [3/3] Starting all services...
echo.
echo   Starting:
echo   * PostgreSQL  (port 5432)  no setup needed - auto-configured
echo   * Java Engine (port 8080)  B+ Tree core + REST API
echo   * React UI    (port 3000)  live dashboard
echo.
echo   First run builds Docker images (3-5 min). After that: 20 sec.
echo.

docker compose up --build -d

:: ── Wait for health ──────────────────────────────────────────
echo.
echo Waiting for engine to be ready...
set TRIES=0
:WAIT_LOOP
curl -sf http://localhost:8080/api/health >nul 2>&1
if not errorlevel 1 goto READY
set /a TRIES+=1
if %TRIES% geq 60 (
    echo.
    echo  X Engine did not start in time.
    echo    Check logs with:  docker compose logs btree-engine
    pause
    exit /b 1
)
timeout /t 3 /nobreak >nul
set /p =.<nul
goto WAIT_LOOP

:READY
echo.
echo.
echo  Everything is running!
echo.
echo  ╔═══════════════════════════════════════════════╗
echo  ║                                               ║
echo  ║   Dashboard  -^>  http://localhost:3000        ║
echo  ║   API        -^>  http://localhost:8080/api   ║
echo  ║                                               ║
echo  ║   Pages:                                      ║
echo  ║   /repl      SQL REPL Terminal                ║
echo  ║   /wal       WAL Replay Visualizer            ║
echo  ║   /heatmap   Buffer Pool Heatmap              ║
echo  ║   /chaos     Chaos Mode crash simulator       ║
echo  ║   /benchmark Live benchmark charts            ║
echo  ║                                               ║
echo  ╚═══════════════════════════════════════════════╝
echo.
echo   Quick demo SQL (paste in /repl):
echo   CREATE TABLE users (id INTEGER, name VARCHAR)
echo   INSERT INTO users VALUES (1, alice)
echo   SELECT * FROM users WHERE id = 1
echo.
echo   To stop:  double-click STOP.bat
echo.

:: Open browser
start http://localhost:3000

echo Press any key to close this window (services keep running in background)
pause >nul
