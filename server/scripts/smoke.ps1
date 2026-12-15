#requires -Version 5.1
<#
.SYNOPSIS
  Local smoke test for the AI Daily extraction backend.

.DESCRIPTION
  Exercises the running server over HTTP only:
    health -> session -> design sample -> idempotent replay -> requestId conflict
    -> missing sourceSentAt -> malformed JSON -> unknown route
  It always obtains a session token and sends it as a Bearer token, so it works both with
  REQUIRE_AUTH=false (local demo) and REQUIRE_AUTH=true.

  Usage (start the server first, e.g. `.\gradlew.bat :server:run`):
    pwsh -File .\server\scripts\smoke.ps1
    pwsh -File .\server\scripts\smoke.ps1 -BaseUrl http://127.0.0.1:18080

  Exit code 0 = all checks passed; 1 = at least one check failed.
#>
[CmdletBinding()]
param(
    [string]$BaseUrl = 'http://127.0.0.1:8080'
)

$ErrorActionPreference = 'Stop'
$script:Failures = 0
$script:Checks = 0

function Write-Check {
    param([string]$Name, [bool]$Condition, [string]$Detail = '')
    $script:Checks += 1
    if ($Condition) {
        Write-Host ("  [PASS] {0}" -f $Name) -ForegroundColor Green
    } else {
        $script:Failures += 1
        Write-Host ("  [FAIL] {0}{1}" -f $Name, $(if ($Detail) { " -- $Detail" } else { '' })) -ForegroundColor Red
    }
}

function Invoke-Api {
    param(
        [string]$Method = 'Get',
        [string]$Path,
        [string]$JsonBody,
        [string]$Token
    )
    $uri = $BaseUrl.TrimEnd('/') + $Path
    $params = @{
        Method = $Method
        Uri = $uri
        UseBasicParsing = $true
        TimeoutSec = 15
    }
    if ($PSBoundParameters.ContainsKey('JsonBody')) {
        $params['Body'] = [System.Text.Encoding]::UTF8.GetBytes($JsonBody)
        $params['ContentType'] = 'application/json; charset=utf-8'
    }
    if ($Token) {
        $params['Headers'] = @{ Authorization = "Bearer $Token" }
    }
    $canSkipHttpError = $PSVersionTable.PSVersion.Major -ge 7
    if ($canSkipHttpError) { $params['SkipHttpErrorCheck'] = $true }

    try {
        $response = Invoke-WebRequest @params
        $content = $response.Content
        if ($content -is [byte[]]) { $content = [System.Text.Encoding]::UTF8.GetString($content) }
        return [pscustomobject]@{
            Status = [int]$response.StatusCode
            Body = [string]$content
            Headers = $response.Headers
        }
    } catch {
        # Windows PowerShell 5.1 path (no -SkipHttpErrorCheck): read the JSON body from the exception.
        $status = 0
        if ($_.Exception.Response) { $status = [int]$_.Exception.Response.StatusCode }
        $content = ''
        if ($_.ErrorDetails -and $_.ErrorDetails.Message) { $content = [string]$_.ErrorDetails.Message }
        return [pscustomobject]@{
            Status = $status
            Body = $content
            Headers = @{}
        }
    }
}

function ConvertTo-JsonBody {
    param([hashtable]$Value)
    return ($Value | ConvertTo-Json -Compress -Depth 8)
}

Write-Host "Smoke testing $BaseUrl" -ForegroundColor Cyan

# 1. Health -------------------------------------------------------------------------------------
$health = Invoke-Api -Method Get -Path '/healthz'
Write-Check 'GET /healthz returns 200' ($health.Status -eq 200) ("got $($health.Status)")
Write-Check 'GET /healthz body is {"status":"ok"}' ($health.Body -match '"status"\s*:\s*"ok"') $health.Body

# 2. Session token ------------------------------------------------------------------------------
$sessionResp = Invoke-Api -Method Post -Path '/api/v1/session' -JsonBody '{"clientId":"smoke-script"}'
Write-Check 'POST /api/v1/session returns 200' ($sessionResp.Status -eq 200) ("got $($sessionResp.Status)")
$token = ''
try {
    $session = $sessionResp.Body | ConvertFrom-Json
    $token = [string]$session.token
    Write-Check 'session response has a non-empty token' ($token.Length -gt 20)
    Write-Check 'session expiresIn is 900' ([int]$session.expiresIn -eq 900) ("got $($session.expiresIn)")
} catch {
    Write-Check 'session response is valid JSON' $false $_.Exception.Message
}

# 3. Design sample: two candidates ---------------------------------------------------------------
$sampleText = "器材室通知：明天 18:00 前归还相机。`nB203 窗口 16:00–17:00，记得带电池和借用单。`n另外，请各组长周五前把纸质版交到 B203。"
$sampleBody = ConvertTo-JsonBody @{
    requestId = 'smoke-001'
    schemaVersion = 1
    text = $sampleText
    timezone = 'Asia/Shanghai'
    capturedAt = '2026-12-10T08:10'
    sourceSentAt = '2026-12-09T20:40'
    sourceLabel = '器材室通知群'
}
$sample = Invoke-Api -Method Post -Path '/api/v1/ai/extract-task' -JsonBody $sampleBody -Token $token
Write-Check 'design sample returns 200' ($sample.Status -eq 200) ("got $($sample.Status): $($sample.Body)")
$b = $sample.Body
Write-Check 'candidate 1 is 归还相机 / owner 我' ($b.Contains('"candidateId":"item-1"') -and $b.Contains('"title":"归还相机"') -and $b.Contains('"owner":"我"'))
Write-Check 'camera deadline is 2026-12-10T18:00:00 DATE_TIME' ($b.Contains('"deadline":"2026-12-10T18:00:00"') -and $b.Contains('"deadlineText":"明天 18:00 前"') -and $b.Contains('"deadlinePrecision":"DATE_TIME"'))
Write-Check 'camera window is 16:00-17:00 on 2026-12-10' ($b.Contains('"windowStart":"2026-12-10T16:00:00"') -and $b.Contains('"windowEnd":"2026-12-10T17:00:00"'))
Write-Check 'camera location is B203 and materials are 电池, 借用单' ($b.Contains('"location":"B203"') -and $b.Contains('"materials":["电池","借用单"]'))
Write-Check 'camera evidence has window/location/materials excerpts' ($b.Contains('"window":"16:00–17:00"') -and $b.Contains('"materials":"带电池和借用单"'))
Write-Check 'candidate 2 is 交纸质版 / owner 组长' ($b.Contains('"candidateId":"item-2"') -and $b.Contains('"title":"交纸质版"') -and $b.Contains('"owner":"组长"') -and $b.Contains('"owner":"各组长"'))
Write-Check 'leader deadline is 2026-12-11T23:59:00 with DATE precision + 周五前' ($b.Contains('"deadline":"2026-12-11T23:59:00"') -and $b.Contains('"deadlineText":"周五前"') -and $b.Contains('"deadlinePrecision":"DATE"'))
Write-Check 'resolved sample needs no confirmation' (-not $b.Contains('"needsConfirmation":["'))

# 4. Idempotent replay ---------------------------------------------------------------------------
$replay = Invoke-Api -Method Post -Path '/api/v1/ai/extract-task' -JsonBody $sampleBody -Token $token
Write-Check 'same requestId + same body replays 200' ($replay.Status -eq 200) ("got $($replay.Status)")
Write-Check 'replayed body is byte-identical to the first 200' ($replay.Body -eq $sample.Body)

# 5. Conflict ------------------------------------------------------------------------------------
$conflictBody = $sampleBody.Replace('明天 18:00 前', '明天 19:00 前')
$conflict = Invoke-Api -Method Post -Path '/api/v1/ai/extract-task' -JsonBody $conflictBody -Token $token
Write-Check 'same requestId + different body returns 409' ($conflict.Status -eq 409) ("got $($conflict.Status)")
Write-Check 'conflict uses REQUEST_ID_CONFLICT and never returns candidates' ($conflict.Body.Contains('"code":"REQUEST_ID_CONFLICT"') -and -not $conflict.Body.Contains('"candidates"'))

# 6. Missing sourceSentAt ------------------------------------------------------------------------
$noSourceBody = ConvertTo-JsonBody @{
    requestId = 'smoke-002'
    schemaVersion = 1
    text = "器材室通知：明天 18:00 前归还相机。`nB203 窗口 16:00–17:00，记得带电池和借用单。"
    timezone = 'Asia/Shanghai'
    capturedAt = '2026-12-10T08:10'
    sourceSentAt = $null
}
$noSource = Invoke-Api -Method Post -Path '/api/v1/ai/extract-task' -JsonBody $noSourceBody -Token $token
Write-Check 'missing sourceSentAt still returns 200 with a candidate' ($noSource.Status -eq 200 -and $noSource.Body.Contains('"title":"归还相机"')) ("got $($noSource.Status)")
Write-Check 'missing sourceSentAt leaves deadline and window null (no capturedAt guessing)' ($noSource.Body.Contains('"deadline":null') -and $noSource.Body.Contains('"deadlineText":"明天 18:00 前"') -and $noSource.Body.Contains('"deadlinePrecision":"NONE"') -and $noSource.Body.Contains('"windowStart":null') -and $noSource.Body.Contains('"windowEnd":null'))
Write-Check 'missing sourceSentAt flags sourceSentAt/deadline/window' ($noSource.Body.Contains('"needsConfirmation":["sourceSentAt","deadline","window"]'))

# 7. Error envelopes -----------------------------------------------------------------------------
$badJson = Invoke-Api -Method Post -Path '/api/v1/ai/extract-task' -JsonBody '{"requestId":"smoke-bad-json","schemaVersion":1,' -Token $token
Write-Check 'malformed JSON returns 400 INVALID_JSON without candidates' ($badJson.Status -eq 400 -and $badJson.Body.Contains('"code":"INVALID_JSON"') -and -not $badJson.Body.Contains('"candidates"')) ("got $($badJson.Status): $($badJson.Body)")

$tooLongBody = ConvertTo-JsonBody @{
    requestId = 'smoke-too-long'
    schemaVersion = 1
    text = ('a' * 4001)
    timezone = 'Asia/Shanghai'
    capturedAt = '2026-12-10T08:10'
}
$tooLong = Invoke-Api -Method Post -Path '/api/v1/ai/extract-task' -JsonBody $tooLongBody -Token $token
Write-Check 'text over 4000 chars returns 413 TEXT_TOO_LONG' ($tooLong.Status -eq 413 -and $tooLong.Body.Contains('"code":"TEXT_TOO_LONG"') -and -not $tooLong.Body.Contains('"candidates"')) ("got $($tooLong.Status)")

$notFound = Invoke-Api -Method Get -Path '/api/v1/does-not-exist'
Write-Check 'unknown route returns 404 in the JSON error envelope' ($notFound.Status -eq 404 -and $notFound.Body.Contains('"code":"NOT_FOUND"')) ("got $($notFound.Status)")

# Summary ----------------------------------------------------------------------------------------
Write-Host ''
if ($script:Failures -eq 0) {
    Write-Host ("SMOKE PASSED ({0}/{0} checks)" -f $script:Checks) -ForegroundColor Green
    exit 0
} else {
    Write-Host ("SMOKE FAILED ({0} of {1} checks failed)" -f $script:Failures, $script:Checks) -ForegroundColor Red
    exit 1
}
