@echo off
chcp 65001>nul
setlocal
rem ============================================================
rem  朝夕护行 · 一键启动（后端 8080 -> 前端 5173 -> 算法 8001）
rem  实际逻辑在 start-all.ps1：环境检查 / 端口检查 / 按序启动 / 健康探测
rem  可透传参数，例如：scripts\start-all.bat -SkipAlgorithm
rem ============================================================
set "PS_EXE=%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe"
if not exist "%PS_EXE%" (
  echo [启动失败] 未找到 Windows PowerShell：%PS_EXE%
  pause
  exit /b 1
)
"%PS_EXE%" -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0start-all.ps1" %*
set "EXIT_CODE=%ERRORLEVEL%"
if not "%EXIT_CODE%"=="0" (
  echo.
  echo [启动失败] 请按上方提示处理；日志在 %~dp0..\logs\
  pause
  exit /b %EXIT_CODE%
)
echo.
pause
endlocal
