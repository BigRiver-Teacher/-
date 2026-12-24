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
    $base=@('user','elder','caregiver','expert','elder_family','elder_caregiver','elder_expert','space','space_inspection','alert','schedule_task','fall_record','health_note','gait_record','notification','operation_log','sos_record','conversation','message','caregiver_schedule_apply','expert_schedule_apply','preference_config','custom_config','data_backup','device','menu','role_menu','intervention','intervention_record','push_log')
    $tables=Invoke-CareSql 'SELECT table_name FROM information_schema.tables WHERE table_schema=DATABASE();'
    $missing=@($base | Where-Object {$_ -notin $tables})
    if($missing.Count){throw ('Missing prerequisite tables: '+ ($missing -join ', '))}
    $counts='SELECT COUNT(*) FROM elder UNION ALL SELECT COUNT(*) FROM alert UNION ALL SELECT COUNT(*) FROM elder_caregiver;'
    $before=Invoke-CareSql $counts
    Write-Host "MySQL $server, elders / alerts / relations: $($before -join ' / ')"
    $review=Invoke-CareSql "SELECT i.id,COUNT(*) FROM intervention i JOIN intervention_record r ON r.intervention_id=i.id WHERE LOWER(i.status)='pending' GROUP BY i.id ORDER BY i.id;"
    foreach ($row in $review) { Write-Host "Manual review required (pending plan ID / record count): $row" }
    if(!$Apply){Write-Host 'Preflight complete (read-only). Back up database and private files, stop writes, then use -Apply.';return}
    foreach($name in '001_repairs.sql','002_care.sql','003_scope.sql','004_alert_archive.sql','005_admin_system.sql','006_device_and_history.sql','007_custom_scope.sql','008_preference_capacity.sql','009_intervention.sql','010_delivery.sql','011_mobile.sql','012_resident.sql','013_resident_voice.sql','014_dispatch_location.sql'){
        $sql=[IO.File]::ReadAllText((Join-Path $dir $name),[Text.Encoding]::UTF8)
        if($sql -match '(?im)^\s*(USE|DROP|DELETE|TRUNCATE|INSERT|UPDATE|CREATE\s+DATABASE)\b'){throw "Unexpected statement in $name"}
        Write-Host "Applying $name"
        Invoke-CareSql $sql | Out-Null
    }
    $after=Invoke-CareSql $counts
    if(($before -join ',') -ne ($after -join ',')){throw 'Row counts changed. Check concurrent writers before restarting.'}
    Invoke-CareSql 'SELECT COUNT(*) FROM care_primary; SELECT last_attempt FROM care_delivery LIMIT 0; SELECT assigned_user_id FROM schedule_task LIMIT 0; SELECT resident_id FROM space_inspection LIMIT 0; SELECT open_elder FROM risk_review LIMIT 0;' | Out-Null
    Invoke-CareSql 'SELECT avatar FROM user LIMIT 0; SELECT archived_at,archived_by,archive_reason FROM alert LIMIT 0; SELECT gender FROM caregiver LIMIT 0; SELECT recovery_date FROM fall_record LIMIT 0; SELECT scope_key,config_version FROM custom_config LIMIT 0; SELECT scheduled_at,cleaned_at FROM backup_run LIMIT 0; SELECT next_run FROM backup_plan LIMIT 0; SELECT result FROM notification_publication LIMIT 0;' | Out-Null
    Invoke-CareSql 'SELECT actual_start_time,paused_at,paused_days,summary,completed_at,completed_by,termination_reason,terminated_at,terminated_by FROM intervention LIMIT 0; SELECT elder_id FROM intervention_record LIMIT 0; SELECT reviewer_id,reviewer_name,review_note,reviewed_at FROM intervention_review LIMIT 0;' | Out-Null
    Invoke-CareSql 'SELECT due_at,notice_type,scene,notice_level,source_kind,recipient_elder FROM care_delivery LIMIT 0; SELECT delivery_key,due_at,recipient,claimed_at,provider_request_id,first_failure,requested_by,recipient_user,recipient_elder,source_kind FROM push_log LIMIT 0;' | Out-Null
    Invoke-CareSql 'SELECT dispatch_version,eta FROM alert LIMIT 0; SELECT proof_version FROM care_visit LIMIT 0; SELECT content_hash FROM care_photo LIMIT 0; SELECT binding_version FROM device LIMIT 0; SELECT id FROM care_case_task LIMIT 0; SELECT active_slot FROM care_camera LIMIT 0;' | Out-Null
    Write-Host 'Care migrations verified. No primary relation has been selected automatically.'
} finally {
    $env:MYSQL_PWD=$oldPwd
    $OutputEncoding=$oldEncoding
}
