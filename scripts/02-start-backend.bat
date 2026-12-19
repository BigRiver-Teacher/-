@echo off
chcp 65001>nul
setlocal
set "ROOT=%~dp0.."
cd /d "%ROOT%\backend"

where java >nul 2>nul
if errorlevel 1 ( echo [ERROR] java not found. Install JDK 17/21 and add to PATH. & pause & exit /b 1 )
where mvn >nul 2>nul
if errorlevel 1 ( echo [ERROR] mvn not found. Install Maven 3.6+ and add to PATH. & pause & exit /b 1 )

rem LocalEnvBootstrap reads backend\.env.local and generates a private JWT file if needed.
echo [INFO] Apply V1 incremental migrations before first startup. See docs.
echo [INFO] Building current backend sources...
call mvn -DskipTests package
if errorlevel 1 ( echo [FAILED] maven build & pause & exit /b 1 )

echo [INFO] starting backend at http://localhost:8080
echo        health check: http://127.0.0.1:8080/api/stats/overview  （需登录态，未登录返回 401 属正常）
echo        api docs    : http://127.0.0.1:8080/doc.html
java -jar "target\javapratice-0.0.2-SNAPSHOT.jar"
pause
