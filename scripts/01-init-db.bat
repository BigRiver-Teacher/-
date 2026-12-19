@echo off
chcp 65001>nul
setlocal
if not defined DB_USERNAME if defined DB_USER set "DB_USERNAME=%DB_USER%"
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0new-demo.ps1"
if errorlevel 1 ( echo [FAILED] Existing databases must use upgrade-care.ps1. & pause & exit /b 1 )
echo [OK] Created a new elderly_care demo database with V1 migrations.
pause
