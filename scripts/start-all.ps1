#Requires -Version 5.1
<#
  朝夕护行 · 一键启动脚本
  ---------------------------------------------------------------
  启动顺序（有依赖关系，不能颠倒）：
    1) MySQL 3306（仅检查，需自行启动服务）
    2) 后端 Spring Boot   -BackendPort   8080  —— 缺少 jar 时自动 mvn package
    3) 前端 Vite          -FrontendPort  5173  —— /api 由 Vite 代理到后端
    4) 算法 FastAPI       -AlgorithmPort 8001  —— 前端 /api/fall-detection 代理到它
    5) 算法测试中转服务    -AlgoDemoPort  8091  —— 管理端「算法测试」页的 WebRTC 信令与 SSE

  用法：
    双击项目根目录 start-all.bat
    或 powershell -ExecutionPolicy Bypass -File scripts\start-all.ps1

  可选参数：
    -BackendPort 8080 -FrontendPort 5173 -AlgorithmPort 8001 -AlgoDemoPort 8091
    -Production      构建前端并用 preview 启动本地演示（默认 4173）
    -SkipAlgorithm   只启动后端 + 前端
    -SkipAlgoDemo    不启动算法测试中转服务（「算法测试」页会没有画面）
    -SkipDbCheck     跳过 MySQL 连通性检查（例如数据库在别的机器上）
#>
param(
    [int]$BackendPort = 8080,
    [int]$FrontendPort = 5173,
    [int]$AlgorithmPort = 8001,
    [int]$AlgoDemoPort = 8091,
    [switch]$SkipAlgorithm,
    [switch]$SkipAlgoDemo,
    [switch]$SkipDbCheck,
    [switch]$Production
)

if ($Production -and -not $PSBoundParameters.ContainsKey('FrontendPort')) { $FrontendPort = 4173 }
$frontendMode = if ($Production) { '演示' } else { '开发' }
$frontendLog = if ($Production) { 'frontend-prod' } else { 'frontend' }

$ErrorActionPreference = 'Stop'
# Invoke-WebRequest 默认会往控制台刷进度条，健康探测时会把输出搅乱
$ProgressPreference = 'SilentlyContinue'
try {
    [Console]::OutputEncoding = [System.Text.Encoding]::UTF8
    $OutputEncoding = [System.Text.Encoding]::UTF8
} catch { }

# Windows PowerShell 5.1 的 Start-Process 会把当前环境变量复制成不区分大小写的字典，
# 若同时存在 HTTPS_PROXY 与 https_proxy 就会抛「字典中的关键字已添加」。
# 这里清掉小写别名，保留大写（java / python / npm 均识别大写形式）。
function Remove-DuplicateEnvAlias {
    $all = [Environment]::GetEnvironmentVariables('Process')
    foreach ($key in @($all.Keys)) {
        $upper = $key.ToUpperInvariant()
        if ($key -cne $upper -and $all.Contains($upper)) {
            [Environment]::SetEnvironmentVariable($key, $null, 'Process')
            Write-Host "    （已清理重复环境变量 $key，保留 $upper）" -ForegroundColor DarkGray
        }
    }
}
Remove-DuplicateEnvAlias

$Root = Split-Path -Parent $PSScriptRoot
$BackendDir = Join-Path $Root 'backend'
$FrontendDir = Join-Path $Root 'frontend'
$AlgorithmDir = Join-Path $Root 'algorithm'
$LogDir = if ($env:ZX_LOG_DIR) { $env:ZX_LOG_DIR } else { Join-Path $Root 'logs' }
$AlgorithmHost = if ($env:FALL_HOST) { $env:FALL_HOST } else { '0.0.0.0' }
$JarPath = Join-Path $BackendDir 'target\javapratice-0.0.2-SNAPSHOT.jar'
$StartedPids = @()

function Write-Title($text) {
    Write-Host ''
    Write-Host '============================================================' -ForegroundColor DarkCyan
    Write-Host " $text" -ForegroundColor Cyan
    Write-Host '============================================================' -ForegroundColor DarkCyan
}
function Write-Step($text) { Write-Host "[..] $text" -ForegroundColor Yellow }
function Write-Ok($text)   { Write-Host "[OK] $text" -ForegroundColor Green }
function Write-Warn2($text){ Write-Host "[!!] $text" -ForegroundColor Yellow }
function Fail($text, $hint) {
    Write-Host "[FAIL] $text" -ForegroundColor Red
    if ($hint) { Write-Host "       处理建议：$hint" -ForegroundColor Gray }
    Write-Host ''
    if ($StartedPids.Count -gt 0) {
        Write-Host '启动已中止。已启动的服务仍在运行，可用下面命令结束：' -ForegroundColor Gray
        foreach ($p in $StartedPids) { Write-Host "  taskkill /PID $p /F" -ForegroundColor Gray }
    }
    exit 1
}

# 执行原生命令并捕获输出。
# 注意：$ErrorActionPreference='Stop' 时，原生命令写 stderr 会抛 NativeCommandError，
# 而 java -version / mvn / npm 都会往 stderr 写正常信息，必须局部降级。
function Invoke-Native {
    param([string]$Exe, [string[]]$ArgList)
    $old = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $output = & $Exe @ArgList 2>&1
        return [pscustomobject]@{
            Output   = ($output | ForEach-Object { $_.ToString() } | Out-String).Trim()
            ExitCode = $LASTEXITCODE
        }
    } finally {
        $ErrorActionPreference = $old
    }
}

function Get-PortOwnerPid([int]$Port) {
    try {
        $conn = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction Stop | Select-Object -First 1
        if ($conn) { return [int]$conn.OwningProcess }
    } catch {
        $old = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        try {
            $lines = netstat -ano 2>$null | Select-String -Pattern ":$Port\s" | Select-String -Pattern 'LISTENING'
            foreach ($l in $lines) {
                $parts = ($l.ToString().Trim() -split '\s+')
                if ($parts.Length -ge 5) { return [int]$parts[-1] }
            }
        } finally {
            $ErrorActionPreference = $old
        }
    }
    return $null
}

function Wait-Http([string]$Url, [int]$TimeoutSec, [string]$Name) {
    $deadline = (Get-Date).AddSeconds($TimeoutSec)
    while ((Get-Date) -lt $deadline) {
        if (Test-HttpOk $Url) { return $true }
        Start-Sleep -Seconds 2
    }
    Write-Warn2 "$Name 在 ${TimeoutSec}s 内未就绪：$Url"
    return $false
}

function Test-HttpOk([string]$Url, [int]$TimeoutSec = 3) {
    try {
        $resp = Invoke-WebRequest -Uri $Url -UseBasicParsing -TimeoutSec $TimeoutSec
        return (($resp.StatusCode -ge 200 -and $resp.StatusCode -lt 300) -or $resp.StatusCode -in @(401, 403))
    } catch {
        # 401/403 说明服务已在监听，只是拒绝匿名访问
        $r = $_.Exception.Response
        if ($r) {
            $code = [int]$r.StatusCode
            if ($code -in @(401, 403)) { return $true }
        }
        return $false
    }
}

# 仅复用匹配本项目和所选模式的前端，避免演示时误连已有的开发服务。
function Get-FrontendMode([string]$Url) {
    try {
        $response = Invoke-WebRequest -Uri $Url -UseBasicParsing -TimeoutSec 3
        $html = [Text.Encoding]::UTF8.GetString($response.RawContentStream.ToArray())
        if ($html -notmatch '<title>朝夕护行</title>') { return $null }
        if ($html -match '/@vite/client') { return '开发' }
        if ($html -match 'src="/assets/index-[^"/]+\.js"') { return '演示' }
    } catch { return $null }
}

function Show-LogTail([string]$Path, [int]$Lines = 25) {
    if (Test-Path $Path) {
        Write-Host "------ $Path（最后 $Lines 行）------" -ForegroundColor DarkGray
        Get-Content -Path $Path -Tail $Lines -Encoding UTF8 | ForEach-Object { Write-Host "  $_" -ForegroundColor DarkGray }
        Write-Host '------' -ForegroundColor DarkGray
    }
}

# ---------------------------------------------------------------
Write-Title '朝夕护行 · 一键启动（后端 -> 前端 -> 算法）'
Write-Host "项目根目录：$Root"

if (-not (Test-Path $BackendDir) -or -not (Test-Path $FrontendDir)) {
    Fail '目录结构不完整，未找到 backend/ 或 frontend/' '请确认脚本位于项目的 scripts 目录下'
}
New-Item -ItemType Directory -Force -Path $LogDir | Out-Null

# ---------------------------------------------------------------
Write-Step '检查运行环境（JDK / Node / Python / MySQL）'

# --- JDK ---
$javaCmd = Get-Command java -ErrorAction SilentlyContinue
if (-not $javaCmd) {
    Fail '未找到 java，后端无法启动' '安装 JDK 17 或 21，并把 bin 目录加入 PATH；或设置 JAVA_HOME'
}
$javaResult = Invoke-Native $javaCmd.Source @('-version')
$javaVerLine = ($javaResult.Output -split "`r?`n" | Select-Object -First 1)
$javaVerLine = ($javaVerLine -replace '^java(\.exe)?\s*:\s*', '').Trim()
$javaMajor = 0
if ($javaVerLine -match 'version "(\d+)') { $javaMajor = [int]$Matches[1] }
if ($javaMajor -eq 0) {
    Fail "无法识别 JDK 版本：$javaVerLine" '在命令行执行 java -version 确认 JDK 可用'
}
if ($javaMajor -lt 17) {
    Fail "JDK 版本过低（当前 $javaVerLine）" 'Spring Boot 3.3 需要 JDK 17 及以上，推荐 JDK 17/21'
}
if ($javaMajor -gt 23) {
    Write-Warn2 "当前 JDK 主版本 $javaMajor 高于项目验证范围（17/21，上限约 23）；如编译报错请换 JDK 21"
}
Write-Ok "JDK $javaMajor（$javaVerLine）"

# --- Node / npm ---
$nodeCmd = Get-Command node -ErrorAction SilentlyContinue
$npmCmd = Get-Command npm.cmd -ErrorAction SilentlyContinue
if (-not $npmCmd) { $npmCmd = Get-Command npm -ErrorAction SilentlyContinue }
if (-not $nodeCmd -or -not $npmCmd) {
    Fail '未找到 node / npm，前端无法启动' '安装 Node.js 22.18+ 或 24.12+，并把 bin 目录加入 PATH'
}
$nodeResult = Invoke-Native $nodeCmd.Source @('-v')
$nodeVersion = ($nodeResult.Output -split "`r?`n" | Select-Object -First 1).Trim().TrimStart('v')
$nodeMajor = 0
if ($nodeVersion -match '^(\d+)') { $nodeMajor = [int]$Matches[1] }
if ($nodeMajor -gt 0 -and $nodeMajor -lt 22) {
    Write-Warn2 "Node 版本 $nodeVersion 低于 package.json 要求（^22.18.0 或 >=24.12.0），启动失败时请升级"
} else {
    Write-Ok "Node $nodeVersion"
}

# --- MySQL ---
if (-not $SkipDbCheck) {
    if (Get-PortOwnerPid 3306) {
        Write-Ok 'MySQL 3306 已监听'
    } else {
        Fail 'MySQL 3306 未监听，后端连接数据库会失败' '启动 MySQL 服务（net start mysql）；首次使用请先运行 scripts\01-init-db.bat 建库'
    }
} else {
    Write-Warn2 '已跳过 MySQL 检查（-SkipDbCheck）'
}

# --- Python ---
$pythonExe = $null
if (-not $SkipAlgorithm) {
    $candidates = @(
        (Join-Path $AlgorithmDir '.venv\Scripts\python.exe'),
        (Join-Path $Root '.venv\Scripts\python.exe')
    )
    $pyCmd = Get-Command python -ErrorAction SilentlyContinue
    if ($pyCmd) { $candidates += $pyCmd.Source }

    foreach ($cand in $candidates) {
        if (-not $cand -or -not (Test-Path $cand)) { continue }
        $probe = Invoke-Native $cand @('-c', 'import fastapi, uvicorn')
        if ($probe.ExitCode -eq 0) { $pythonExe = $cand; break }
    }
    if (-not $pythonExe) {
        Write-Warn2 '未找到已安装 fastapi/uvicorn 的 Python 解释器，算法服务将被跳过'
        Write-Host '       修复：cd algorithm; python -m venv .venv; .venv\Scripts\activate; pip install -r requirements.txt' -ForegroundColor Gray
    } else {
        $deep = Invoke-Native $pythonExe @('-c', 'import torch, ultralytics')
        if ($deep.ExitCode -ne 0) {
            Write-Warn2 "Python（$pythonExe）缺少 torch/ultralytics，算法服务可启动但模型加载会失败"
            Write-Host '       修复：pip install torch torchvision -r requirements.txt' -ForegroundColor Gray
        } else {
            Write-Ok "Python $pythonExe"
        }
        if (-not $SkipAlgoDemo) {
            $video = Invoke-Native $pythonExe @('-c', 'import aiortc, av, aioice, OpenSSL')
            if ($video.ExitCode -ne 0) {
                Write-Warn2 "Python（$pythonExe）无法加载实时视频依赖，算法测试页的连续视频不可用"
                Write-Host '       请将 algorithm\requirements.txt 中的实时视频依赖安装到上方 Python，然后重启算法服务。' -ForegroundColor Gray
                Write-Host $video.Output -ForegroundColor DarkGray
            }
        }
    }
}

# ---------------------------------------------------------------
Write-Step '检查端口与服务状态'
$backendUrl = "http://127.0.0.1:$BackendPort/doc.html"
$frontendUrl = "http://localhost:$FrontendPort/"
$algoHealthUrl = "http://127.0.0.1:$AlgorithmPort/api/fall-detection/health"

# 先探测「服务是否已经活着」：活着就跳过启动，避免把已运行的三端再次拉起导致端口冲突
$backendAlive = Test-HttpOk $backendUrl
$detectedMode = Get-FrontendMode $frontendUrl
if ($detectedMode -and $detectedMode -ne $frontendMode) {
    Fail "端口 $FrontendPort 正在运行$($detectedMode)前端" "当前选择$($frontendMode)模式，请用 -FrontendPort 指定空闲端口"
}
$frontendAlive = $detectedMode -eq $frontendMode
$algoAlive = (-not $SkipAlgorithm) -and (Test-HttpOk $algoHealthUrl)

$portCheck = @(
    [pscustomobject]@{ Port = $BackendPort; Name = '后端'; Alive = $backendAlive },
    [pscustomobject]@{ Port = $FrontendPort; Name = '前端'; Alive = $frontendAlive }
)
if (-not $SkipAlgorithm -and $pythonExe) {
    $portCheck += [pscustomobject]@{ Port = $AlgorithmPort; Name = '算法'; Alive = $algoAlive }
}
foreach ($item in $portCheck) {
    $ownerPid = Get-PortOwnerPid $item.Port
    if (-not $ownerPid) { continue }
    if ($item.Alive) {
        Write-Ok "$($item.Name)已在运行（端口 $($item.Port)，PID $ownerPid），本次跳过启动"
        continue
    }
    $procName = '未知进程'
    try { $procName = (Get-Process -Id $ownerPid -ErrorAction Stop).ProcessName } catch { }
    Fail ("$($item.Name)端口 $($item.Port) 已被占用（PID $ownerPid / $procName），且健康检查未通过，可能不是本项目服务") `
         ("结束占用进程：taskkill /PID $ownerPid /F；或改端口重跑，例如 scripts\start-all.ps1 -BackendPort 8081")
}
if (-not ($backendAlive -or $frontendAlive -or $algoAlive)) {
    Write-Ok '端口全部可用'
}

# ---------------------------------------------------------------
# 后端
if ($backendAlive) {
    Write-Step '后端已在运行，跳过启动（需要重启请先 taskkill 对应 PID）'
} else {
Write-Step '准备后端'
Write-Step '升级旧库前，请先备份并按 docs/智慧照护V1交付.md 执行增量迁移。启动不会重置或初始化原库。'
$backendBuildInputs = @(
    (Get-Item (Join-Path $BackendDir 'pom.xml'))
)
$backendSourceDir = Join-Path (Join-Path $BackendDir 'src') 'main'
if (Test-Path $backendSourceDir) {
    $backendBuildInputs += @(Get-ChildItem $backendSourceDir -Recurse -File)
}
$backendNeedsBuild = -not (Test-Path $JarPath)
if (-not $backendNeedsBuild) {
    $jarLastWrite = (Get-Item $JarPath).LastWriteTime
    $backendNeedsBuild = (Get-Item $JarPath).Length -lt 1MB -or @($backendBuildInputs | Where-Object { $_.LastWriteTime -gt $jarLastWrite }).Count -gt 0
}
if ($backendNeedsBuild) {
    $mvnCmd = Get-Command mvn -ErrorAction SilentlyContinue
    if (-not $mvnCmd) {
        Fail '未找到后端 jar，且没有 mvn 可用' '安装 Maven 3.6+ 后执行 mvn -DskipTests package；或向项目作者索取 target 下的 jar'
    }
    Write-Step '首次运行，正在构建后端（mvn -DskipTests package，约 1-2 分钟）...'
    Push-Location $BackendDir
    $build = Invoke-Native $mvnCmd.Source @('-q', '-DskipTests', 'package')
    Pop-Location
    if ($build.ExitCode -ne 0 -or -not (Test-Path $JarPath)) {
        Write-Host $build.Output -ForegroundColor DarkGray
        Fail '后端构建失败' '查看上方 Maven 报错；常见原因是 JDK 版本不匹配或依赖下载失败'
    }
    Write-Ok '后端构建完成'
}

# 数据库密码：优先让后端读取 backend\.env.local，缺失时才用演示默认值
$envFile = Join-Path $BackendDir '.env.local'
if (-not $env:DB_PASSWORD -and -not (Test-Path $envFile)) {
    $env:DB_PASSWORD = '123456'
    Write-Warn2 '未找到 backend\.env.local，已使用演示默认数据库密码 123456（可用环境变量 DB_PASSWORD 覆盖）'
}

$backendOut = Join-Path $LogDir 'backend.log'
$backendErr = Join-Path $LogDir 'backend.error.log'
if ($FrontendPort -notin @(5173, 4173) -and !$env:APP_CORS_ALLOWED_ORIGINS) {
    $env:APP_CORS_ALLOWED_ORIGINS = "http://localhost:$FrontendPort,http://127.0.0.1:$FrontendPort"
}
Write-Step "启动后端（端口 $BackendPort，日志 logs\backend.log）..."
$backendProc = Start-Process -FilePath $javaCmd.Source `
    -ArgumentList @('-jar', "`"$JarPath`"", "--server.port=$BackendPort") `
    -WorkingDirectory $BackendDir `
    -RedirectStandardOutput $backendOut -RedirectStandardError $backendErr `
    -WindowStyle Hidden -PassThru
$StartedPids += $backendProc.Id
if (-not (Wait-Http "http://127.0.0.1:$BackendPort/doc.html" 150 '后端')) {
    Show-LogTail $backendErr
    Show-LogTail $backendOut
    Fail '后端启动失败或超时' '常见原因：数据库密码错误、3306 不通、端口被占用；JWT_SECRET 会由后端自动生成到 backend\.jwt-secret.local'
}
Write-Ok "后端已就绪：http://127.0.0.1:$BackendPort/doc.html"
}

# ---------------------------------------------------------------
# 前端
if ($frontendAlive) {
    Write-Step "$($frontendMode)前端已在运行，复用当前服务"
    if ($Production) { Write-Step '如需更新演示版本，请停止该前端后重新运行 start-all-prod.bat' }
} else {
Write-Step '准备前端'
$nodeModules = Join-Path $FrontendDir 'node_modules'
$frontendPackageFiles = @(
    (Get-Item (Join-Path $FrontendDir 'package.json'))
)
$packageLock = Join-Path $FrontendDir 'package-lock.json'
if (Test-Path $packageLock) { $frontendPackageFiles += Get-Item $packageLock }
$installedLock = Join-Path $nodeModules '.package-lock.json'
$frontendNeedsInstall = -not (Test-Path $installedLock)
if (-not $frontendNeedsInstall) {
    $installedLockLastWrite = (Get-Item $installedLock).LastWriteTime
    $frontendNeedsInstall = @($frontendPackageFiles | Where-Object { $_.LastWriteTime -gt $installedLockLastWrite }).Count -gt 0
}
if ($frontendNeedsInstall) {
    Write-Step '首次运行，正在安装前端依赖（npm install，可能较慢）...'
    Push-Location $FrontendDir
    $install = Invoke-Native $npmCmd.Source @('install')
    Pop-Location
    if ($install.ExitCode -ne 0) {
        Write-Host $install.Output -ForegroundColor DarkGray
        Fail '前端依赖安装失败' '检查网络或切换镜像：npm config set registry https://registry.npmmirror.com'
    }
    Write-Ok '前端依赖安装完成'
}

# 子进程启动时继承环境；三个代理目标都必须在启动 Vite 之前确定。
$env:BACKEND_ORIGIN = "http://localhost:$BackendPort"
$env:ALGORITHM_ORIGIN = "http://localhost:$AlgorithmPort"
$env:ALGO_DEMO_PORT = "$AlgoDemoPort"

$frontendOut = Join-Path $LogDir "$frontendLog.log"
$frontendErr = Join-Path $LogDir "$frontendLog.error.log"
$frontendArgs = @('node_modules/vite/bin/vite.js')
if ($Production) {
    Write-Step '构建演示版前端（npm run build）...'
    $buildLog = Join-Path $LogDir 'frontend-build.log'
    Push-Location $FrontendDir
    try { $build = Invoke-Native $npmCmd.Source @('run', 'build') } finally { Pop-Location }
    Set-Content -LiteralPath $buildLog -Value $build.Output -Encoding UTF8
    if ($build.ExitCode -ne 0 -or -not (Test-Path (Join-Path $FrontendDir 'dist/index.html'))) {
        Show-LogTail $buildLog
        Fail '前端生产构建失败，未启动演示服务' "请检查 $buildLog"
    }
    $frontendArgs += 'preview'
}
# 直接记录 Vite 监听进程 PID，结束演示后不会遗留 npm 子进程。
$frontendArgs += @('--port', "$FrontendPort", '--strictPort')
Write-Step "启动$($frontendMode)前端（端口 $FrontendPort，日志 $frontendOut）..."
$frontendProc = Start-Process -FilePath $nodeCmd.Source `
    -ArgumentList $frontendArgs `
    -WorkingDirectory $FrontendDir `
    -RedirectStandardOutput $frontendOut -RedirectStandardError $frontendErr `
    -WindowStyle Hidden -PassThru
$StartedPids += $frontendProc.Id
if (-not (Wait-Http "http://localhost:$FrontendPort/" 120 '前端')) {
    Show-LogTail $frontendErr
    Show-LogTail $frontendOut
    Fail '前端启动失败或超时' '查看日志；常见原因：Node 版本过低、依赖不完整（删掉 node_modules 后重装）'
}
if ((Get-FrontendMode $frontendUrl) -ne $frontendMode) {
    Fail '前端响应与所选模式不匹配' '请检查前端日志和端口占用'
}
Write-Ok "$($frontendMode)前端已就绪：http://localhost:$FrontendPort"
}

# ---------------------------------------------------------------
# 算法
$algoStarted = $false
$demoStarted = $false
if ($algoAlive) {
    Write-Ok '算法服务已在运行，跳过启动'
    $algoStarted = $true
} elseif ($SkipAlgorithm) {
    Write-Warn2 '已跳过算法服务（-SkipAlgorithm）'
} elseif (-not $pythonExe) {
    Write-Warn2 '跳过算法服务：缺少可用的 Python 环境'
} else {
    $algoOut = Join-Path $LogDir 'algorithm.log'
    $algoErr = Join-Path $LogDir 'algorithm.error.log'
    Write-Step "启动算法服务（端口 $AlgorithmPort，日志 logs\algorithm.log）..."
    $algoProc = Start-Process -FilePath $pythonExe `
        -ArgumentList @('-m', 'uvicorn', 'main:app', '--host', $AlgorithmHost, '--port', "$AlgorithmPort") `
        -WorkingDirectory $AlgorithmDir `
        -RedirectStandardOutput $algoOut -RedirectStandardError $algoErr `
        -WindowStyle Hidden -PassThru
    $StartedPids += $algoProc.Id
    if (Wait-Http "http://127.0.0.1:$AlgorithmPort/api/fall-detection/health" 240 '算法服务') {
        $algoStarted = $true
        try {
            $health = Invoke-RestMethod -Uri "http://127.0.0.1:$AlgorithmPort/api/fall-detection/health" -TimeoutSec 5
            if ($health.data.loaded -eq $true) {
                Write-Ok '算法服务已就绪，模型加载成功'
            } else {
                Write-Warn2 '算法服务已启动，但模型未加载（/health loaded=false）'
                Write-Host '       处理：按 algorithm\README.md 第三节放置 yolo11n-pose-fallen.pt 与 v2 的 last.pth' -ForegroundColor Gray
            }
        } catch {
            Write-Warn2 '算法服务已启动，但健康检查返回异常'
        }
    } else {
        Show-LogTail $algoErr
        Write-Warn2 '算法服务未就绪，其余模块不受影响（前端跌倒检测入口会提示 8001 无响应）'
    }
}

# ---------------------------------------------------------------
# 算法测试中转服务（tools\algo-demo）
# 管理端「算法测试」页的鉴权、WebRTC 信令与 SSE 由此代理；
# 摄像头和连续模型状态由 Python 8001 持有，漏启时页面会提示连接失败。
if ($SkipAlgoDemo) {
    Write-Warn2 '已跳过算法测试中转服务（-SkipAlgoDemo），「算法测试」页会没有画面'
} elseif (-not $algoStarted) {
    Write-Warn2 '算法服务未就绪，跳过算法测试中转服务（该页需要 8001 才能出检测结果）'
} else {
    $demoUrl = "http://127.0.0.1:$AlgoDemoPort/status"
    if (Test-HttpOk $demoUrl) {
        Write-Ok "算法测试中转服务已在运行（端口 $AlgoDemoPort），跳过启动"
        $demoStarted = $true
    } else {
        $nodeCmd = Get-Command node -ErrorAction SilentlyContinue
        $demoScript = Join-Path $Root 'tools\algo-demo\server.mjs'
        if (-not $nodeCmd) {
            Write-Warn2 '未找到 node，跳过算法测试中转服务'
        } elseif (-not (Test-Path $demoScript)) {
            Write-Warn2 "未找到 $demoScript，跳过算法测试中转服务"
        } else {
            $demoOut = Join-Path $LogDir 'algo-demo.log'
            $demoErr = Join-Path $LogDir 'algo-demo.error.log'
            Write-Step "启动算法测试中转服务（端口 $AlgoDemoPort，日志 logs\algo-demo.log）..."
            $env:ALGO_DEMO_PORT = "$AlgoDemoPort"
            $env:ALGORITHM_ORIGIN = "http://127.0.0.1:$AlgorithmPort"
            $env:BACKEND_ORIGIN = "http://127.0.0.1:$BackendPort"
            $demoProc = Start-Process -FilePath $nodeCmd.Source `
                -ArgumentList @((Join-Path $Root 'tools\algo-demo\server.mjs')) `
                -WorkingDirectory $Root `
                -RedirectStandardOutput $demoOut -RedirectStandardError $demoErr `
                -WindowStyle Hidden -PassThru
            $StartedPids += $demoProc.Id
            if (Wait-Http $demoUrl 25 '算法测试中转服务') {
                Write-Ok '算法测试中转服务已就绪（算法测试页可直接开始演示）'
                $demoStarted = $true
            } else {
                Show-LogTail $demoErr
                Write-Warn2 '算法测试中转服务未就绪，「算法测试」页点开始演示会报无法连接'
            }
        }
    }
}

# ---------------------------------------------------------------
Write-Title '启动完成'
Write-Host "$($frontendMode)前端      http://localhost:$FrontendPort" -ForegroundColor Green
Write-Host "后端接口文档  http://127.0.0.1:$BackendPort/doc.html" -ForegroundColor Green
if ($algoStarted) {
    Write-Host "算法接口文档  http://127.0.0.1:$AlgorithmPort/docs" -ForegroundColor Green
}
if ($demoStarted) {
    Write-Host "算法测试页    http://localhost:$FrontendPort/home/algo-test（点「开始演示」独占摄像头）" -ForegroundColor Green
}
Write-Host ''
Write-Host '演示账号（密码均为 123456）：' -ForegroundColor Cyan
Write-Host '  管理员 13800000000 | 专家 13800001001 | 陪护 13800002101 | 家属 13800003001'
Write-Host ''
Write-Host "日志目录：$LogDir" -ForegroundColor Gray
if ($StartedPids.Count -gt 0) {
    Set-Content -Path (Join-Path $LogDir 'pids.txt') -Value ($StartedPids -join "`r`n") -Encoding UTF8
    Write-Host ("本次新启动 PID：" + ($StartedPids -join ', ') + "（已写入 logs\pids.txt）") -ForegroundColor Gray
    Write-Host '停止本次启动的服务：' -ForegroundColor Gray
    foreach ($p in $StartedPids) { Write-Host "  taskkill /PID $p /F" -ForegroundColor Gray }
} else {
    Write-Host '三端均已在运行，本次没有新启动任何进程。' -ForegroundColor Gray
}
Write-Host ''
Write-Host '提示：前端请用 localhost 访问（Vite 默认绑定 IPv6，127.0.0.1 可能打不开）。' -ForegroundColor Gray
