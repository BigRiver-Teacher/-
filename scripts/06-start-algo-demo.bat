@echo off
chcp 65001 >nul
setlocal
cd /d "%~dp0.."

echo ============================================
echo  朝夕护行 · 算法测试中转服务（默认 127.0.0.1:8091）
echo  职责：摄像头采集 - MJPEG 预览 - 3 秒切片送算法 - SSE 推送
echo  依赖：ffmpeg（PATH 中可用或设置 FFMPEG_BIN）、算法服务 8001、后端 8080
echo ============================================

if "%FALL_API_KEY%"=="" (
  if exist "algorithm\.env" (
    for /f "usebackq tokens=1,* delims==" %%A in ("algorithm\.env") do (
      if "%%A"=="FALL_API_KEY" set "FALL_API_KEY=%%B"
    )
  )
)

node tools\algo-demo\server.mjs
pause
