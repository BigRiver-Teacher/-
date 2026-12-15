@echo off
chcp 65001 >nul
setlocal
cd /d "%~dp0.."

echo ============================================
echo  朝夕护行 · 算法测试中转服务（默认 127.0.0.1:8091）
echo  职责：业务鉴权 - WebRTC 信令代理 - SSE 推送（默认 stream）
echo  依赖：算法服务 8001（aiortc/PyAV 已安装）、后端 8080
echo  摄像头由 Python 独占；新页面不依赖 ffmpeg 切片回放。
echo ============================================

if "%FALL_API_KEY%"=="" (
  if exist "algorithm\.env" (
    for /f "usebackq tokens=1,* delims==" %%A in ("algorithm\.env") do (
      if "%%A"=="FALL_API_KEY" set "FALL_API_KEY=%%B"
    )
  )
)

rem 优先用项目内自带的 ffmpeg（tools\algo-demo\bin），没有才回退系统 PATH。
rem 这样不需要把 ffmpeg 装进系统，删目录即可移除。
if "%FFMPEG_BIN%"=="" (
  if exist "tools\algo-demo\bin\ffmpeg.exe" set "FFMPEG_BIN=%CD%\tools\algo-demo\bin\ffmpeg.exe"
)
if "%FFMPEG_BIN%"=="" (
  echo [WARN] 未找到 tools\algo-demo\bin\ffmpeg.exe，将尝试使用系统 PATH 中的 ffmpeg
)

node tools\algo-demo\server.mjs
pause
