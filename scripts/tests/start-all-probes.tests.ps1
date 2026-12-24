# Run without starting services or requiring Pester.
$ErrorActionPreference = 'Stop'
$taskScript = Join-Path $PSScriptRoot '..\start-all.ps1'
$taskTokens = $null
$taskParseErrors = $null
$taskAst = [System.Management.Automation.Language.Parser]::ParseFile(
    (Resolve-Path $taskScript), [ref]$taskTokens, [ref]$taskParseErrors)
if ($taskParseErrors.Count) { throw ($taskParseErrors | Out-String) }
foreach ($taskName in @('Test-HttpOk', 'Wait-Http')) {
    $taskFunction = $taskAst.FindAll({ param($node)
        $node -is [System.Management.Automation.Language.FunctionDefinitionAst] -and $node.Name -eq $taskName
    }, $true)[0]
    Invoke-Expression $taskFunction.Extent.Text
}

$script:probeStatus = 200
$script:probeCalls = 0
function Invoke-WebRequest {
    param($Uri, [switch]$UseBasicParsing, $TimeoutSec)
    $script:probeCalls++
    if ($script:probeStatus -ge 400) {
        $taskException = [System.InvalidOperationException]::new('HTTP probe failed')
        $taskException | Add-Member -NotePropertyName Response -NotePropertyValue ([pscustomobject]@{ StatusCode = $script:probeStatus })
        throw $taskException
    }
    return [pscustomobject]@{ StatusCode = $script:probeStatus }
}
function Start-Sleep { param($Seconds) throw 'An authenticated healthy service should not require retry sleeps' }
function Write-Warn2 { param($Message) throw $Message }

foreach ($taskStatus in @(200, 401, 403)) {
    $script:probeStatus = $taskStatus
    $script:probeCalls = 0
    if (-not (Wait-Http 'http://example.test/status' 1 'test')) { throw "Status $taskStatus was rejected" }
    if ($script:probeCalls -ne 1) { throw "Status $taskStatus required retries" }
}
foreach ($taskStatus in @(404, 500)) {
    $script:probeStatus = $taskStatus
    if (Test-HttpOk 'http://example.test/status') { throw "Invalid readiness status $taskStatus was accepted" }
}

# Execute the actual launch-environment assignments and observe what the first
# frontend Start-Process would inherit, without launching any processes.
$AlgoDemoPort = 18092
$BackendPort = 18080
$AlgorithmPort = 18001
$taskSavedPort = $env:ALGO_DEMO_PORT
$taskSavedBackend = $env:BACKEND_ORIGIN
$taskSavedAlgorithm = $env:ALGORITHM_ORIGIN
try {
    $taskFrontend = $taskAst.FindAll({ param($node)
        $node -is [System.Management.Automation.Language.AssignmentStatementAst] -and $node.Left.Extent.Text -eq '$frontendProc'
    }, $true)[0]
    $env:ALGO_DEMO_PORT = $null
    foreach ($taskAssignment in $taskAst.FindAll({ param($node)
        $node -is [System.Management.Automation.Language.AssignmentStatementAst] -and
        $node.Left.Extent.Text -in @('$env:ALGO_DEMO_PORT', '$env:BACKEND_ORIGIN', '$env:ALGORITHM_ORIGIN')
    }, $true)) {
        if ($taskAssignment.Extent.StartOffset -lt $taskFrontend.Extent.StartOffset) {
            Invoke-Expression $taskAssignment.Extent.Text
        }
    }
    if ($env:ALGO_DEMO_PORT -ne '18092') { throw 'Frontend does not inherit the selected relay port' }
    if ($env:BACKEND_ORIGIN -ne 'http://localhost:18080') { throw 'Backend proxy origin mismatch' }
    if ($env:ALGORITHM_ORIGIN -ne 'http://localhost:18001') { throw 'Algorithm proxy origin mismatch' }
} finally {
    $env:ALGO_DEMO_PORT = $taskSavedPort
    $env:BACKEND_ORIGIN = $taskSavedBackend
    $env:ALGORITHM_ORIGIN = $taskSavedAlgorithm
}
Write-Output 'PASS: HTTP 200/401/403 readiness, 404/500 rejection and frontend custom-port inheritance'
