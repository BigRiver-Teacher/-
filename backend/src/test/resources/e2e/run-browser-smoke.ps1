param([string]$BaseUrl='http://127.0.0.1:5174',[string]$BackendUrl='http://127.0.0.1:8081')
$ErrorActionPreference='Stop'
$chrome='C:\Program Files\Google\Chrome\Application\chrome.exe'
if(-not (Test-Path $chrome)){throw 'Chrome executable not found.'}
$profile=Join-Path $env:TEMP ('elderly-e2e-chrome-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $profile -Force | Out-Null
$body=@{phone='13999910001';password='123456'}|ConvertTo-Json
$login=Invoke-WebRequest -Uri "$BackendUrl/api/auth/login" -Method Post -Body $body -ContentType 'application/json'
if(-not (($login.Content|ConvertFrom-Json).data.token)){throw 'Admin login returned no token.'}
$urls=@('/login','/home/alert/community','/home/alert/preference','/home/schedule')
try { foreach($url in $urls){$args=@('--headless=new','--disable-gpu','--no-sandbox',"--user-data-dir=$profile",'--virtual-time-budget=5000','--dump-dom',"$BaseUrl$url"); $html=(& $chrome @args 2>$null | Out-String); if($LASTEXITCODE -ne 0){throw "Chrome failed for $url"}; if($url -eq '/login' -and $html -notmatch '登录'){throw 'Login page text missing.'}; if($url -eq '/home/alert/community' -and $html -notmatch '社区处理台账'){throw 'Community route shell text missing.'}; if($url -eq '/home/alert/preference' -and $html -notmatch '通知偏好设置'){throw 'Preference route shell text missing.'}; if($url -eq '/home/schedule' -and $html -notmatch '日常康养日程'){throw 'Schedule route shell text missing.'}; Write-Output "PASS browser smoke $url"} } finally { if(Test-Path $profile){Remove-Item -LiteralPath $profile -Recurse -Force -ErrorAction SilentlyContinue} }
