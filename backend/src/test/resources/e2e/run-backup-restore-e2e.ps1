param(
    [string]$BaseUrl = 'http://127.0.0.1:8081',
    [string]$MySqlHost = '127.0.0.1',
    [int]$MySqlPort = 3306,
    [string]$MySqlUser = 'root'
)

$ErrorActionPreference = 'Stop'
if ([string]::IsNullOrWhiteSpace($env:DB_PASSWORD)) { throw 'Set DB_PASSWORD in the process environment.' }
$mysql = (Get-Command mysql.exe -ErrorAction Stop).Source
$oldDatabase = 'elderly_care_e2e'
$restoreDatabase = 'elderly_care_e2e_backup_restore_' + [guid]::NewGuid().ToString('N')
$backupId = $null
$mysqlArgs = @('--default-character-set=utf8mb4', '-h', $MySqlHost, '-P', "$MySqlPort", '-u', $MySqlUser)
$env:MYSQL_PWD = $env:DB_PASSWORD

function Scalar([string]$Database, [string]$Query) {
    $value = & $mysql @mysqlArgs $Database -N -e $Query
    if ($LASTEXITCODE -ne 0) { throw 'Isolated database verification query failed.' }
    return (($value | Out-String).Trim())
}

function CallApi([string]$Method, [string]$Path, [string]$Token, $Body = $null) {
    $headers = @{ Authorization = "Bearer $Token" }
    $arguments = @{ Uri = "$BaseUrl$Path"; Method = $Method; Headers = $headers; SkipHttpErrorCheck = $true; TimeoutSec = 120 }
    if ($null -ne $Body) { $arguments.Body = $Body | ConvertTo-Json -Compress; $arguments.ContentType = 'application/json' }
    return Invoke-WebRequest @arguments
}

try {
    if ((Scalar $oldDatabase 'SELECT DATABASE()') -ne $oldDatabase) { throw 'Backup source is not the isolated E2E database.' }
    $login = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/auth/login" -ContentType 'application/json' -Body '{"phone":"13999910001","password":"123456"}'
    $token = $login.data.token
    if (-not $token) { throw 'Isolated admin login failed.' }

    $response = CallApi 'POST' '/api/backup' $token @{ type = 'FULL' }
    if ([int]$response.StatusCode -ne 200) { throw "Backup API failed with HTTP $($response.StatusCode)." }
    $backup = $response.Content | ConvertFrom-Json -Depth 8
    $backupId = [long]$backup.data.id
    if ($backup.data.status -ne 'success' -or [long]$backup.data.fileSize -le 0 -or $backup.data.checksum.Length -ne 64) { throw 'Backup metadata is incomplete.' }
    if ($response.Content -match 'filePath|DB_PASSWORD|MYSQL_PWD') { throw 'Backup response exposed an internal path or credential marker.' }

    $before = Scalar $oldDatabase 'SELECT COUNT(*) FROM user'
    $response = CallApi 'POST' "/api/backup/restore/$($backup.data.id)/isolated?database=$restoreDatabase" $token
    if ([int]$response.StatusCode -ne 200) { throw "Isolated restore failed with HTTP $($response.StatusCode)." }
    $after = Scalar $restoreDatabase 'SELECT COUNT(*) FROM user'
    if ($before -ne $after) { throw 'Restored user count does not match the source fixture.' }
    foreach ($table in @('elder', 'elder_expert', 'elder_caregiver', 'elder_family', 'conversation', 'message', 'alert', 'community_record', 'caregiver_schedule_apply', 'notification')) {
        $sourceCount = Scalar $oldDatabase "SELECT COUNT(*) FROM ``$table``"
        $restoredCount = Scalar $restoreDatabase "SELECT COUNT(*) FROM ``$table``"
        if ($sourceCount -ne $restoredCount) { throw "Restored relation/table count differs for $table." }
    }
    $sourceUser = Scalar $oldDatabase "SELECT CONCAT_WS('|',id,phone,role,username) FROM user WHERE id=910001"
    $restoredUser = Scalar $restoreDatabase "SELECT CONCAT_WS('|',id,phone,role,username) FROM user WHERE id=910001"
    if ($sourceUser -ne $restoredUser) { throw 'Restored admin identity differs from the source row.' }
    $sourceRelation = Scalar $oldDatabase 'SELECT CONCAT_WS("|",elder_id,expert_id) FROM elder_expert WHERE id=950001'
    $restoredRelation = Scalar $restoreDatabase 'SELECT CONCAT_WS("|",elder_id,expert_id) FROM elder_expert WHERE id=950001'
    if ($sourceRelation -ne $restoredRelation) { throw 'Restored expert assignment differs from the source relation.' }
    $charset = Scalar $restoreDatabase "SELECT DEFAULT_CHARACTER_SET_NAME FROM information_schema.SCHEMATA WHERE SCHEMA_NAME='$restoreDatabase'"
    if ($charset -ne 'utf8mb4') { throw "Restored database charset mismatch: $charset" }
    Write-Output 'PASS backup file size, SHA-256 metadata, table and relationship counts, sample identity, isolated restore and utf8mb4 charset'

    $backupFile = Join-Path (Join-Path $PSScriptRoot 'runtime/backups') $backup.data.fileName
    if (-not (Test-Path -LiteralPath $backupFile)) {
        $backendDirectory = (Resolve-Path (Join-Path $PSScriptRoot '../../../..')).Path
        $compiledBackupDirectory = Join-Path $backendDirectory 'target/test-classes/e2e/runtime/backups'
        $backupFile = Join-Path $compiledBackupDirectory $backup.data.fileName
    }
    if (-not (Test-Path -LiteralPath $backupFile)) { throw 'Backup SQL file is missing.' }
    $bytes = [System.IO.File]::ReadAllBytes($backupFile)
    if ($bytes.Length -lt 32) { throw 'Backup SQL file is unexpectedly short.' }
    $bytes[0] = $bytes[0] -bxor 1
    [System.IO.File]::WriteAllBytes($backupFile, $bytes)
    $response = CallApi 'POST' "/api/backup/restore/$($backup.data.id)/isolated?database=$restoreDatabase" $token
    if ([int]$response.StatusCode -ne 400) { throw "Corrupt backup should be rejected with HTTP 400, got $($response.StatusCode)." }
    Write-Output 'PASS corrupted backup rejected before restore'

    $invalid = CallApi 'POST' "/api/backup/restore/$($backup.data.id)/isolated?database=elderly_care" $token
    if ([int]$invalid.StatusCode -ne 400) { throw 'Production database name was not rejected as an isolated restore target.' }
    Write-Output 'PASS non-isolated restore target rejected'
} finally {
    if ($token -and $backupId) {
        try {
            $cleanup = CallApi 'DELETE' "/api/backup/$backupId" $token
            if ([int]$cleanup.StatusCode -ne 200) { throw 'Temporary backup record cleanup failed.' }
        } catch {
            Write-Warning 'Temporary backup record cleanup failed.'
        }
    }
    if ($restoreDatabase -match '^elderly_care_e2e_backup_restore_[a-f0-9]{32}$') {
        & $mysql @mysqlArgs -e "DROP DATABASE IF EXISTS ``$restoreDatabase``"
        if ($LASTEXITCODE -ne 0) { Write-Warning 'Temporary isolated restore database cleanup failed.' }
    }
    Remove-Item Env:MYSQL_PWD -ErrorAction SilentlyContinue
}
