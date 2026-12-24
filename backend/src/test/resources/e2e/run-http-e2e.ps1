param(
    [string]$BaseUrl = 'http://127.0.0.1:8080',
    [string]$MySqlHost = '127.0.0.1',
    [int]$MySqlPort = 3306,
    [string]$MySqlUser = 'root',
    [switch]$ResetDatabase
)

$ErrorActionPreference = 'Stop'
$database = 'elderly_care_e2e'
if ([string]::IsNullOrWhiteSpace($env:DB_PASSWORD)) { throw 'Set DB_PASSWORD in the environment.' }
$mysql = (Get-Command mysql.exe -ErrorAction Stop).Source
$mysqlArgs = @('--default-character-set=utf8mb4', '-h', $MySqlHost, '-P', "$MySqlPort", '-u', $MySqlUser, $database)
$env:MYSQL_PWD = $env:DB_PASSWORD

function DbScalar([string]$Query) {
    $result = & $mysql @mysqlArgs -N -e $Query
    if ($LASTEXITCODE -ne 0) { throw "Database query failed: $Query" }
    return (($result | Out-String).Trim())
}

function Api([string]$Method, [string]$Path, [string]$Token, $Body = $null, [string]$FilePath = '') {
    $headers = @{}
    if ($Token) { $headers.Authorization = "Bearer $Token" }
    $requestArgs = @{ Uri = "$BaseUrl$Path"; Method = $Method; Headers = $headers; SkipHttpErrorCheck = $true; TimeoutSec = 30 }
    if ($FilePath) {
        $requestArgs.Form = @{ file = Get-Item -LiteralPath $FilePath }
    } elseif ($null -ne $Body) {
        $requestArgs.Body = $Body | ConvertTo-Json -Depth 8 -Compress
        $requestArgs.ContentType = 'application/json'
    }
    return Invoke-WebRequest @requestArgs
}

function Json($Response) { return ($Response.Content | ConvertFrom-Json -Depth 12) }

function Status($Response, [int]$Expected, [string]$Name) {
    if ([int]$Response.StatusCode -ne $Expected) { throw "$Name expected $Expected, got $($Response.StatusCode): $($Response.Content)" }
    Write-Output "PASS $Name (HTTP $Expected)"
}

try {
    if ($ResetDatabase) {
        & (Join-Path $PSScriptRoot 'reset-db.ps1') -MySqlHost $MySqlHost -MySqlPort $MySqlPort -MySqlUser $MySqlUser
        $env:MYSQL_PWD = $env:DB_PASSWORD
    }
    if ((DbScalar 'SELECT DATABASE()') -ne $database) { throw "The active database is not $database." }

    $response = Api 'GET' '/api/map/elders' ''
    Status $response 401 'JWT required for map access'
    $admin = Json (Api 'POST' '/api/auth/login' '' @{ phone = '13999910001'; password = '123456' })
    if (-not $admin.data.token) { throw 'Admin authentication returned no JWT.' }
    $response = Api 'GET' '/api/user/profile' $admin.data.token
    Status $response 200 'Authenticated profile'
    if ((Json $response).data.role -ne 'admin') { throw 'Authenticated role is not admin.' }

    $response = Api 'GET' '/api/map/elders' $admin.data.token
    Status $response 200 'Database-backed map elders'
    $elder = @((Json $response).data | Where-Object { $_.id -eq 920001 }) | Select-Object -First 1
    if (-not $elder -or $elder.address -notlike '江西省南昌市*') { throw 'Map endpoint did not return the seeded Nanchang elder.' }
    if (@($elder.experts).Count -ne 1 -or @($elder.caregivers).Count -ne 1) { throw 'Map endpoint omitted seeded service relations.' }
    Write-Output 'PASS elder point data and service relations read from MySQL'

    $family = Json (Api 'POST' '/api/auth/login' '' @{ phone = '13999910004'; password = '123456' })
    $other = Json (Api 'POST' '/api/auth/login' '' @{ phone = '13999910005'; password = '123456' })
    if (-not $family.data.token -or -not $other.data.token) { throw 'Both isolated family logins must succeed.' }
    $familyToken = $family.data.token
    $otherToken = $other.data.token

    $response = Api 'GET' '/api/chat/peers?type=CONSULT' $familyToken
    Status $response 200 'Expert contact list'
    $consultPeers = (Json $response).data
    if (-not (@($consultPeers | Where-Object { $_.elderId -eq 920001 -and $_.peerUserId -eq 910002 }))) { throw 'The family account cannot find its assigned expert contact.' }
    $response = Api 'GET' '/api/chat/peers?type=CAREGIVER' $familyToken
    Status $response 200 'Caregiver contact list'
    if (-not (@((Json $response).data | Where-Object { $_.elderId -eq 920001 -and $_.peerUserId -eq 910003 }))) { throw 'The family account cannot find its assigned caregiver contact.' }

    $createConversationBody = @{ type = 'CONSULT'; elderId = 920001; serviceUserId = 910002 }
    $response = Api 'POST' '/api/chat/conversations' $familyToken $createConversationBody
    Status $response 200 'Create a new expert conversation'
    $newConversationId = [long](Json $response).data
    if ($newConversationId -le 0 -or $newConversationId -eq 960001) { throw 'New conversation did not receive an independent identifier.' }
    $conversationRow = DbScalar "SELECT COUNT(*) FROM conversation WHERE id = $newConversationId AND elder_id = 920001 AND family_user_id = 910004 AND service_user_id = 910002 AND type = 'CONSULT' AND status = 'OPEN'"
    if ($conversationRow -ne '1') { throw 'Created conversation participants or elder relation did not persist to MySQL.' }
    $newConversationPath = "/api/chat/conversations/$newConversationId/messages"
    $response = Api 'GET' $newConversationPath $familyToken
    Status $response 200 'New conversation initially has no messages'
    if (@((Json $response).data).Count -ne 0) { throw 'A newly created conversation unexpectedly contains messages.' }
    $newConversationMessage = @{ content = 'E2E 新建会话验证消息'; contentType = 'TEXT' }
    $response = Api 'POST' $newConversationPath $familyToken $newConversationMessage
    Status $response 200 'Send the first message in a new conversation'
    $newMessageId = [long](Json $response).data.id
    if ((DbScalar "SELECT COUNT(*) FROM message WHERE id = $newMessageId AND conversation_id = $newConversationId AND content = 'E2E 新建会话验证消息'") -ne '1') { throw 'First conversation message was not stored with its conversation.' }
    if ((DbScalar "SELECT COUNT(*) FROM conversation WHERE id = $newConversationId AND last_message = 'E2E 新建会话验证消息'") -ne '1') { throw 'New conversation summary did not update after its first message.' }
    Write-Output 'PASS new conversation participant persistence and first-message linkage'

    $response = Api 'GET' '/api/chat/conversations' $familyToken
    Status $response 200 'Family conversation list'
    $conversation = @((Json $response).data | Where-Object { $_.id -eq 960001 }) | Select-Object -First 1
    if (-not $conversation -or [int]$conversation.unreadCount -lt 1) { throw 'Conversation or seeded unread count is missing.' }
    Write-Output 'PASS contact list and unread count'

    $response = Api 'GET' '/api/chat/conversations/960001/messages' $familyToken
    Status $response 200 'Conversation messages read'
    $messages = (Json $response).data
    if (-not (@($messages | Where-Object { $_.content -eq 'E2E 初始未读消息' }))) { throw 'Stored initial chat message is missing.' }

    $tempFile = Join-Path $PSScriptRoot 'attachment-fixture.pdf'
    $pdfBytes = [System.Text.Encoding]::ASCII.GetBytes((@('%PDF-1.4', '% E2E fixture', '%%EOF') -join [Environment]::NewLine))
    [System.IO.File]::WriteAllBytes($tempFile, $pdfBytes)
    try { $response = Api 'POST' '/api/chat/upload' $familyToken $null $tempFile; Status $response 200 'Real PDF attachment upload' }
    finally { Remove-Item -LiteralPath $tempFile -Force -ErrorAction SilentlyContinue }
    $attachment = (Json $response).data
    if ($attachment.filePath -notlike 'uploads/attachments/*') { throw 'Attachment service returned an unexpected path.' }

    $messageBody = @{ content = 'E2E 集成验证消息'; contentType = 'TEXT'; attachments = @(@{ fileName = $attachment.fileName; fileType = $attachment.fileType; filePath = $attachment.filePath; fileSize = [long]$attachment.fileSize }) }
    $response = Api 'POST' '/api/chat/conversations/960001/messages' $familyToken $messageBody
    Status $response 200 'Message send with attachment metadata'
    $sentMessage = (Json $response).data
    if (@($sentMessage.attachments).Count -ne 1) { throw 'Sent message did not include persisted attachment metadata.' }
    $sentMessageId = [long]$sentMessage.id
    $storedMessage = DbScalar "SELECT COUNT(*) FROM message WHERE id = $sentMessageId AND content = 'E2E 集成验证消息'"
    if ($storedMessage -ne '1') { throw 'Sent message did not persist to MySQL.' }
    $storedAttachment = DbScalar "SELECT COUNT(*) FROM message_attachment WHERE message_id = $sentMessageId"
    if ($storedAttachment -ne '1') { throw 'Attachment metadata did not persist to MySQL.' }
    $attachmentUrl = '/' + (($attachment.filePath -split '/') | ForEach-Object { [uri]::EscapeDataString($_) } | Join-String -Separator '/')
    $response = Api 'GET' $attachmentUrl ''
    Status $response 200 'Uploaded attachment read'

    $response = Api 'GET' '/api/chat/conversations/960001/messages' $otherToken
    Status $response 403 'Other family cannot read this conversation'
    $response = Api 'POST' '/api/chat/conversations/960001/messages' $otherToken @{ content = 'unauthorized write' }
    Status $response 403 'Other family cannot write this conversation'

    $response = Api 'PUT' '/api/chat/conversations/960001/read' $familyToken
    Status $response 200 'Mark messages as read'
    $unread = DbScalar 'SELECT COUNT(*) FROM message WHERE id = 970001 AND is_read = 0'
    if ($unread -ne '0') { throw 'Mark-as-read did not update the database message.' }
    Write-Output 'PASS mark-as-read reflected in MySQL'
} finally {
    Remove-Item Env:MYSQL_PWD -ErrorAction SilentlyContinue
}
