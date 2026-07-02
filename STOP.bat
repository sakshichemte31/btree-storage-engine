@echo off
echo Stopping B+ Tree Engine...
docker compose down
echo.
echo All services stopped.
echo.
echo To remove all data and start fresh:
echo   docker compose down -v
echo.
pause
