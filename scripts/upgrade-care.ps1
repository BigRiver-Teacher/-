#Requires -Version 5.1
<# Read-only preflight unless -Apply is supplied. No init or seed scripts are used here. #>
param(
    [Parameter(Mandatory)][ValidatePattern('^[a-zA-Z0-9_]+$')][string]$Database,
    [string]$MySqlHost='127.0.0.1',
    [int]$Port=3306,
    [string]$Username=$env:DB_USERNAME,
    [switch]$Apply
)
$ErrorActionPreference='Stop'
if (!$Username) { $Username='root' }
if ($Database -in @('sys','mysql','information_schema','performance_schema')) { throw 'Refusing system schema.' }
$mysql=(Get-Command mysql.exe -ErrorAction Stop).Source
$dir=Join-Path (Split-Path -Parent $PSScriptRoot) 'backend/src/main/resources/migrations'
$oldPwd=$env:MYSQL_PWD
$oldEncoding=$OutputEncoding
$OutputEncoding=[Text.UTF8Encoding]::new($false)
function Invoke-CareSql([string]$Sql) {
    $result=$Sql | & $mysql --default-character-set=utf8mb4 --batch --skip-column-names "--host=$MySqlHost" "--port=$Port" "--user=$Username" "--database=$Database"
    if ($LASTEXITCODE -ne 0) { throw 'MySQL failed. Correct the error and rerun the preflight before continuing.' }
    return $result
}
try {
    if($env:DB_PASSWORD){$env:MYSQL_PWD=$env:DB_PASSWORD}
    if(!$env:MYSQL_PWD){
        $secret=Read-Host '请输入 MySQL 密码' -AsSecureString
        $env:MYSQL_PWD=[System.Net.NetworkCredential]::new('', $secret).Password
    }
    Write-Host "Target $MySqlHost port $Port / $Database"
    $server=Invoke-CareSql 'SELECT VERSION();'
    if($server -notmatch '^8\.') {throw "Expected MySQL 8, found $server"}
    $base=@('user','elder','caregiver','expert','elder_family','elder_caregiver','elder_expert','space','space_inspection','alert','schedule_task','fall_record','health_note','gait_record','notification','operation_log','sos_record','conversation','message','caregiver_schedule_apply','expert_schedule_apply')
    $tables=Invoke-CareSql 'SELECT table_name FROM information_schema.tables WHERE table_schema=DATABASE();'
    $missing=@($base | Where-Object {$_ -notin $tables})
    if($missing.Count){throw ('Missing prerequisite tables: '+ ($missing -join ', '))}
    $counts='SELECT COUNT(*) FROM elder UNION ALL SELECT COUNT(*) FROM alert UNION ALL SELECT COUNT(*) FROM elder_caregiver;'
    $before=Invoke-CareSql $counts
    Write-Host "MySQL $server, elders / alerts / relations: $($before -join ' / ')"
    if(!$Apply){Write-Host 'Preflight complete (read-only). Back up database and private files, stop writes, then use -Apply.';return}
    foreach($name in '001_repairs.sql','002_care.sql','003_scope.sql'){
        $sql=[IO.File]::ReadAllText((Join-Path $dir $name),[Text.Encoding]::UTF8)
        if($sql -match '(?im)^\s*(USE|DROP|DELETE|TRUNCATE|INSERT|UPDATE|CREATE\s+DATABASE)\b'){throw "Unexpected statement in $name"}
        Write-Host "Applying $name"
        Invoke-CareSql $sql | Out-Null
    }
    $after=Invoke-CareSql $counts
    if(($before -join ',') -ne ($after -join ',')){throw 'Row counts changed. Check concurrent writers before restarting.'}
    Invoke-CareSql 'SELECT COUNT(*) FROM care_primary; SELECT last_attempt FROM care_delivery LIMIT 0; SELECT assigned_user_id FROM schedule_task LIMIT 0; SELECT resident_id FROM space_inspection LIMIT 0; SELECT open_elder FROM risk_review LIMIT 0;' | Out-Null
    Write-Host 'Care migrations verified. No primary relation has been selected automatically.'
} finally {
    $env:MYSQL_PWD=$oldPwd
    $OutputEncoding=$oldEncoding
}
