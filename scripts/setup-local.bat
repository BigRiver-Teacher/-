@echo off
chcp 65001 >nul
setlocal
set "ROOT=%~dp0.."
cd /d "%ROOT%"

echo ============================================================
echo  朝夕护行 - 本地环境一键准备
echo  自动完成：Python 虚拟环境 + 依赖 + 权重解压 + 配置
echo ============================================================
echo.

REM ---------- 1. 检查 Python ----------
where python >nul 2>nul
if errorlevel 1 (
  echo [错误] 未找到 Python，请先安装 Python 3.10 或 3.13
  echo        下载地址: https://www.python.org/downloads/
  echo        安装时务必勾选 "Add Python to PATH"
  pause & exit /b 1
)

for /f "tokens=2" %%v in ('python --version 2^>^&1') do set PYVER=%%v
echo [信息] 检测到 Python %PYVER%

REM ---------- 2. 创建虚拟环境 ----------
echo.
echo [1/5] 创建 Python 虚拟环境 ...
if not exist "algorithm\.venv\Scripts\python.exe" (
  python -m venv algorithm\.venv
  if errorlevel 1 ( echo [失败] 虚拟环境创建失败 & pause & exit /b 1 )
)
set "PY=algorithm\.venv\Scripts\python.exe"

REM ---------- 3. 安装 PyTorch ----------
echo [2/5] 安装 PyTorch + torchvision (CPU 版) ...
echo        若你有 NVIDIA 显卡，可跳过本脚本，手动安装 CUDA 版 torch
"%PY%" -m pip install torch==2.12.0 torchvision==0.27.0
if errorlevel 1 ( echo [失败] PyTorch 安装失败，请检查网络 & pause & exit /b 1 )

REM ---------- 4. 安装其余依赖 ----------
echo [3/5] 安装其余 Python 依赖 ...
"%PY%" -m pip install -r algorithm\requirements.txt
if errorlevel 1 ( echo [失败] 依赖安装失败，请检查网络 & pause & exit /b 1 )

REM ---------- 5. 解压权重 ----------
echo [4/5] 解压权重到 algorithm\models\ ...
if not exist "algorithm\weights\fall-detection-weights.zip" (
  echo [错误] 找不到权重包 algorithm\weights\fall-detection-weights.zip
  pause & exit /b 1
)
"%PY%" -c "import zipfile; zipfile.ZipFile('algorithm/weights/fall-detection-weights.zip').extractall('algorithm/models'); print('权重解压完成')"
if errorlevel 1 ( echo [失败] 权重解压失败 & pause & exit /b 1 )

REM ---------- 6. 生成 .env ----------
echo [5/5] 生成算法配置 algorithm\.env ...
if not exist "algorithm\.env" (
  copy /Y algorithm\.env.example algorithm\.env >nul
  echo [信息] 已从 .env.example 生成 .env（默认 CPU、无鉴权）
) else (
  echo [信息] .env 已存在，保留原配置
)

REM ---------- 7. 自检 ----------
echo.
echo ============ 环境自检 ============
"%PY%" -c "from pathlib import Path; p=Path('algorithm/models'); print('姿态权重:', (p/'yolo11n-pose-fallen.pt').exists()); print('LSTM权重:', (p/'models/checkpoints/v2_hard_samples_20260903/last.pth').exists())"
"%PY%" -c "import torch, ultralytics, cv2, fastapi; print('依赖导入: OK')"

echo.
echo ============================================================
echo  环境准备完成！
echo  下一步：按 docs/QUICK_START.md 启动后端、前端、算法三个服务
echo  算法服务启动命令：
echo    cd algorithm ^&^& .venv\Scripts\python.exe -m uvicorn main:app --host 0.0.0.0 --port 8001
echo ============================================================
pause
endlocal
