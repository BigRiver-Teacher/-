param(
    [string]$MySqlHost = '127.0.0.1',
    [int]$MySqlPort = 3306,
    [string]$MySqlUser = 'root'
)

$ErrorActionPreference = 'Stop'
$database = 'elderly_care_e2e'
if ([string]::IsNullOrWhiteSpace($env:DB_PASSWORD)) { throw 'Set DB_PASSWORD in the environment before resetting the E2E database.' }

$repositoryRoot = (Resolve-Path (Join-Path $PSScriptRoot '../../../../../')).Path
$sourceSchemaPath = Join-Path $repositoryRoot 'backend/src/main/resources/init.sql'
$schemaPath = Join-Path $PSScriptRoot 'runtime/init-e2e.sql'
$uploadDirectory = Join-Path $PSScriptRoot 'runtime/uploads'
$fixturePath = Join-Path $PSScriptRoot 'reset-elderly-care-e2e.sql'
$runtimeDirectory = Split-Path -Parent $schemaPath
$mysql = (Get-Command mysql.exe -ErrorAction Stop).Source
$connectionArgs = @('--default-character-set=utf8mb4', '-h', $MySqlHost, '-P', "$MySqlPort", '-u', $MySqlUser)

$schema = Get-Content -Raw -LiteralPath $sourceSchemaPath
$schema = $schema.Replace('CREATE DATABASE IF NOT EXISTS elderly_care DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;', 'CREATE DATABASE IF NOT EXISTS elderly_care_e2e DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;')
$schema = $schema.Replace('USE elderly_care;', 'USE elderly_care_e2e;')
New-Item -ItemType Directory -Path $runtimeDirectory -Force | Out-Null
$e2eRoot = (Resolve-Path -LiteralPath $PSScriptRoot).Path
if (Test-Path -LiteralPath $uploadDirectory) {
    $resolvedUploadDirectory = (Resolve-Path -LiteralPath $uploadDirectory).Path
    $expectedUploadDirectory = Join-Path $e2eRoot 'runtime/uploads'
    if ($resolvedUploadDirectory -ne $expectedUploadDirectory) {
        throw 'Refusing to clear an upload directory outside the E2E fixture.'
    }
    Remove-Item -LiteralPath $resolvedUploadDirectory -Recurse -Force
}
[System.IO.File]::WriteAllText($schemaPath, $schema, [System.Text.UTF8Encoding]::new($false))
$env:MYSQL_PWD = $env:DB_PASSWORD

try {
    & $mysql @connectionArgs -e 'CREATE DATABASE IF NOT EXISTS elderly_care_e2e CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci'
    if ($LASTEXITCODE -ne 0) { throw 'Failed to create the isolated E2E database.' }

    Get-Content -Raw -LiteralPath $schemaPath | & $mysql @connectionArgs $database
    if ($LASTEXITCODE -ne 0) { throw 'Schema initialization failed.' }

    Get-Content -Raw -LiteralPath $fixturePath | & $mysql @connectionArgs $database
    if ($LASTEXITCODE -ne 0) { throw 'E2E fixture initialization failed.' }
}
finally {
    Remove-Item Env:MYSQL_PWD -ErrorAction SilentlyContinue
    Remove-Item -LiteralPath $schemaPath -Force -ErrorAction SilentlyContinue
}

Write-Output "Reset $database with fixed E2E identities and records."
