param(
    [string]$ExePath = (Join-Path (Split-Path -Parent $PSScriptRoot) "KTLanDrop.exe"),
    [int]$Port = 18891
)

$ErrorActionPreference = "Stop"

if (-not (Test-Path $ExePath)) {
    throw "KTLanDrop.exe not found at $ExePath"
}

Add-Type -AssemblyName System.Net.Http
[void][System.Reflection.Assembly]::LoadFrom((Resolve-Path $ExePath).Path)

$lanIp = [KTLanDrop.FirewallHelper]::GetBestLanIp()
if ([string]::IsNullOrWhiteSpace($lanIp) -or $lanIp -eq "127.0.0.1") {
    throw "Cannot detect non-loopback LAN IP for phone-link source IP test."
}

$tempRoot = Join-Path ([System.IO.Path]::GetTempPath()) ("ktlandrop-phonelink-" + [Guid]::NewGuid().ToString("N"))
New-Item -ItemType Directory -Path $tempRoot -Force | Out-Null

$http = New-Object System.Net.Http.HttpClient
$http.Timeout = [TimeSpan]::FromSeconds(15)

function Invoke-JsonPost([string]$Url, $Obj) {
    $json = $Obj | ConvertTo-Json -Compress
    $bytes = [System.Text.Encoding]::UTF8.GetBytes($json)
    $content = New-Object System.Net.Http.ByteArrayContent(,$bytes)
    $content.Headers.ContentType = New-Object System.Net.Http.Headers.MediaTypeHeaderValue("application/json")
    $resp = $http.PostAsync($Url, $content).GetAwaiter().GetResult()
    $body = $resp.Content.ReadAsStringAsync().GetAwaiter().GetResult()
    $parsed = $null
    try { $parsed = $body | ConvertFrom-Json } catch { }
    return @{ Status = [int]$resp.StatusCode; Body = $body; Json = $parsed }
}

function Assert-True([bool]$Cond, [string]$Msg) {
    if (-not $Cond) { throw "ASSERTION FAILED: $Msg" }
}

$server = $null
try {
    $server = New-Object KTLanDrop.HttpServer($tempRoot, $tempRoot, $Port)
    $server.Start()
    Start-Sleep -Milliseconds 300

    $loopbackUrl = "http://127.0.0.1:$Port/api/companion/phone-link"
    $lanUrl = "http://${lanIp}:$Port/api/companion/phone-link"
    $sid1 = "session_1111222233334444"
    $sid2 = "session_9999888877776666"
    $tok1 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghij0123456"

    Write-Host "[1/6] Loopback source rejected with 403 forbidden_source"
    $r1 = Invoke-JsonPost $loopbackUrl @{ sessionId = $sid1; phoneName = "TestPhone"; port = 8890; token = $tok1; active = $true }
    Assert-True ($r1.Status -eq 403 -and $r1.Json.code -eq "forbidden_source") "expected 403 forbidden_source: $($r1.Body)"

    Write-Host "[2/6] Invalid port rejected with 400 invalid_port"
    $r2 = Invoke-JsonPost $lanUrl @{ sessionId = $sid1; phoneName = "TestPhone"; port = 9999; token = $tok1; active = $true }
    Assert-True ($r2.Status -eq 400 -and $r2.Json.code -eq "invalid_port") "expected 400 invalid_port: $($r2.Body)"

    Write-Host "[3/6] Register + renew over LAN IP returns 200 & observedIp"
    $r3 = Invoke-JsonPost $lanUrl @{ sessionId = $sid1; phoneName = "Xiaomi 15 Pro"; port = 8890; token = $tok1; active = $true }
    Assert-True ($r3.Status -eq 200 -and $r3.Json.ok -eq $true -and $r3.Json.observedIp -eq $lanIp) "register failed: $($r3.Body)"

    $pName = $null
    $pUrl = $null
    $hasLink = $server.TryGetActivePhoneLink([ref]$pName, [ref]$pUrl)
    Assert-True ($hasLink -and $pName -eq "Xiaomi 15 Pro" -and $pUrl -eq "http://${lanIp}:8890/#$tok1") "TryGetActivePhoneLink mismatch: $pName / $pUrl"

    # Renew same sessionId
    $r3b = Invoke-JsonPost $lanUrl @{ sessionId = $sid1; phoneName = "Xiaomi 15 Pro"; port = 8890; token = $tok1; active = $true }
    Assert-True ($r3b.Status -eq 200 -and $r3b.Json.expiresInSeconds -eq 60) "renew failed: $($r3b.Body)"

    Write-Host "[4/6] Different sessionId returns 409 session_conflict"
    $r4 = Invoke-JsonPost $lanUrl @{ sessionId = $sid2; phoneName = "OtherPhone"; port = 8890; token = $tok1; active = $true }
    Assert-True ($r4.Status -eq 409 -and $r4.Json.code -eq "session_conflict") "expected 409 session_conflict: $($r4.Body)"

    Write-Host "[5/6] Wrong sessionId cannot unregister active session"
    $r5 = Invoke-JsonPost $lanUrl @{ sessionId = $sid2; active = $false }
    Assert-True ($r5.Status -eq 409 -and $r5.Json.code -eq "session_conflict") "expected 409 on wrong unregister: $($r5.Body)"
    Assert-True ($server.TryGetActivePhoneLink([ref]$pName, [ref]$pUrl)) "active link should still exist"

    Write-Host "[6/6] Matching sessionId unregisters cleanly and idempotently"
    $r6 = Invoke-JsonPost $lanUrl @{ sessionId = $sid1; active = $false }
    Assert-True ($r6.Status -eq 200 -and $r6.Json.active -eq $false) "unregister failed: $($r6.Body)"
    Assert-True (-not $server.TryGetActivePhoneLink([ref]$pName, [ref]$pUrl)) "active link should be cleared"
    $r6b = Invoke-JsonPost $lanUrl @{ sessionId = $sid1; active = $false }
    Assert-True ($r6b.Status -eq 200) "idempotent unregister failed: $($r6b.Body)"

    Write-Host "`n[PASS] All 6 phone-link E2E checks passed!" -ForegroundColor Green
} finally {
    if ($server -ne $null) { $server.Dispose() }
    $http.Dispose()
    if (Test-Path $tempRoot) {
        Remove-Item $tempRoot -Recurse -Force -ErrorAction SilentlyContinue
    }
}
