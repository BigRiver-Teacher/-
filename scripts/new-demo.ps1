#Requires -Version 5.1
# For a brand new local demo only. A plain CREATE DATABASE must succeed first.
param(
    [ValidatePattern('^[a-zA-Z0-9_]+$')][string]$Database='elderly_care',
    [string]$Username=$env:DB_USERNAME,
    [int]$Port=3306
)
$ErrorActionPreference='Stop'
if (!$Username) { $Username='root' }
$mysql=(Get-Command mysql.exe -ErrorAction Stop).Source
$resources=Join-Path (Split-Path -Parent $PSScriptRoot) 'backend/src/main/resources'
$oldPwd=$env:MYSQL_PWD
$oldEncoding=$OutputEncoding
$OutputEncoding=[Text.UTF8Encoding]::new($false)
function Invoke-DemoSql([string]$Sql, [switch]$Create) {
    $options=@('--default-character-set=utf8mb4','--host=127.0.0.1',"--port=$Port","--user=$Username")
    if (!$Create) { $options+="--database=$Database" }
    $Sql | & $mysql @options
    if ($LASTEXITCODE -ne 0) { throw '建库或导入失败，已停止。已有库请使用 upgrade-care.ps1。' }
}
try {
    if ($env:DB_PASSWORD) { $env:MYSQL_PWD=$env:DB_PASSWORD }
    if (!$env:MYSQL_PWD) {
        $secret=Read-Host '请输入 MySQL 密码' -AsSecureString
        $env:MYSQL_PWD=[System.Net.NetworkCredential]::new('', $secret).Password
    }
    $sqlFiles=foreach($name in 'init.sql','seed_data.sql') {
        $sql=[IO.File]::ReadAllText((Join-Path $resources $name),[Text.Encoding]::UTF8)
        $sql=$sql -replace '(?im)^(?:CREATE DATABASE IF NOT EXISTS elderly_care |USE elderly_care;|DROP TABLE IF EXISTS ).*$',''
        if ($sql -match '(?im)^\s*(USE\s|CREATE DATABASE|DROP|TRUNCATE|SOURCE\s)|elderly_care\s*\.') { throw "Unexpected schema operation in $name" }
        $sql
    }
    Invoke-DemoSql "CREATE DATABASE $Database DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;" -Create
    foreach($sql in $sqlFiles) { Invoke-DemoSql $sql }
    & (Join-Path $PSScriptRoot 'upgrade-care.ps1') -Database $Database -Username $Username -Port $Port -Apply
} finally {
    $env:MYSQL_PWD=$oldPwd
    $OutputEncoding=$oldEncoding
}
