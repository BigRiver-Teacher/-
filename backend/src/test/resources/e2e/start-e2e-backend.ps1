param(
    [string]$MySqlHost = '127.0.0.1',
    [int]$MySqlPort = 3306,
    [string]$MySqlUser = 'root',
    [int]$ServerPort = 8080
)

$ErrorActionPreference = 'Stop'
$database = 'elderly_care_e2e'
if ([string]::IsNullOrWhiteSpace($env:DB_PASSWORD)) { throw 'Set DB_PASSWORD in the environment.' }
if ([string]::IsNullOrWhiteSpace($env:JWT_SECRET) -or $env:JWT_SECRET.Length -lt 32) {
    throw 'Set JWT_SECRET to a test-only value of at least 32 characters.'
}

$repositoryRoot = (Resolve-Path (Join-Path $PSScriptRoot '../../../../../')).Path
$backendPath = Join-Path $repositoryRoot 'backend'
$env:DB_URL = "jdbc:mysql://$($MySqlHost):$MySqlPort/$($database)"
$env:DB_USERNAME = $MySqlUser
$env:APP_UPLOAD_DIR = Join-Path $PSScriptRoot 'runtime/uploads'
$logPath = Join-Path $PSScriptRoot 'backend-e2e.log'
$errorLogPath = Join-Path $PSScriptRoot 'backend-e2e-error.log'

Push-Location $backendPath
try {
    mvn -DskipTests package
    if ($LASTEXITCODE -ne 0) { throw 'Backend package build failed.' }

    $jar = Get-ChildItem -LiteralPath (Join-Path $backendPath 'target') -Filter 'javapratice-*.jar' |
        Where-Object { $_.Name -notlike '*.original' } |
        Sort-Object LastWriteTime -Descending |
        Select-Object -First 1
    if (-not $jar) { throw 'Built backend executable jar was not found.' }

    $processArgs = @(
        "-Dserver.port=$ServerPort",
        "-Dspring.datasource.url=$env:DB_URL",
        "-Dspring.datasource.username=$env:DB_USERNAME",
        "-Dspring.datasource.password=$env:DB_PASSWORD",
        "-Djwt.secret=$env:JWT_SECRET",
        '-jar',
        $jar.FullName
    )
    $process = Start-Process -FilePath 'java.exe' -ArgumentList $processArgs -WorkingDirectory $backendPath -RedirectStandardOutput $logPath -RedirectStandardError $errorLogPath -PassThru -WindowStyle Hidden
    Write-Output "Started backend PID $($process.Id) on port $ServerPort. Log: $logPath"
}
finally {
    Pop-Location
}
