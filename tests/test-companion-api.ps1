param(
    [string]$ExePath = (Join-Path (Split-Path -Parent $PSScriptRoot) "KTLanDrop.exe"),
    [int]$Port = 18889
)

$ErrorActionPreference = "Stop"

if (-not (Test-Path $ExePath)) {
    throw "KTLanDrop.exe not found at $ExePath. Run build.bat first."
}

Add-Type -AssemblyName System.Net.Http
[void][System.Reflection.Assembly]::LoadFrom((Resolve-Path $ExePath).Path)

$tempRoot = Join-Path ([System.IO.Path]::GetTempPath()) ("ktlandrop-e2e-" + [Guid]::NewGuid().ToString("N"))
$storeDir = Join-Path $tempRoot "store"
$recvDir1 = Join-Path $tempRoot "recv1"
$recvDir2 = Join-Path $tempRoot "recv2"
New-Item -ItemType Directory -Path $storeDir -Force | Out-Null
New-Item -ItemType Directory -Path $recvDir1 -Force | Out-Null
New-Item -ItemType Directory -Path $recvDir2 -Force | Out-Null
$prevStoreDir = $env:KTLANDROP_STORE_DIR
$env:KTLANDROP_STORE_DIR = $storeDir

$baseUrl = "http://127.0.0.1:$Port"
$http = New-Object System.Net.Http.HttpClient
$http.Timeout = [TimeSpan]::FromSeconds(30)

function Invoke-JsonGet([string]$Url) {
    $resp = $http.GetAsync($Url).GetAwaiter().GetResult()
    $body = $resp.Content.ReadAsStringAsync().GetAwaiter().GetResult()
    $parsed = $null
    try { $parsed = $body | ConvertFrom-Json } catch { }
    return @{ Status = [int]$resp.StatusCode; Body = $body; Json = $parsed }
}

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

function Invoke-RawPut([string]$Url, [byte[]]$Bytes) {
    $content = New-Object System.Net.Http.ByteArrayContent(,$Bytes)
    $content.Headers.ContentType = New-Object System.Net.Http.Headers.MediaTypeHeaderValue("application/octet-stream")
    $resp = $http.PutAsync($Url, $content).GetAwaiter().GetResult()
    $body = $resp.Content.ReadAsStringAsync().GetAwaiter().GetResult()
    $parsed = $null
    try { $parsed = $body | ConvertFrom-Json } catch { }
    return @{ Status = [int]$resp.StatusCode; Body = $body; Json = $parsed }
}

function Get-Sha256Hex([byte[]]$Bytes) {
    $sha = [System.Security.Cryptography.SHA256]::Create()
    try {
        $hash = $sha.ComputeHash($Bytes)
        return ([BitConverter]::ToString($hash).Replace("-", "").ToLowerInvariant())
    } finally {
        $sha.Dispose()
    }
}

function Assert-True([bool]$Cond, [string]$Msg) {
    if (-not $Cond) { throw "ASSERTION FAILED: $Msg" }
}

$server = $null
try {
    $server = New-Object KTLanDrop.HttpServer($recvDir1, $recvDir1, $Port)
    $server.Start()
    Start-Sleep -Milliseconds 300

    Write-Host "[1/8] GET /api/companion/info"
    $info = Invoke-JsonGet "$baseUrl/api/companion/info"
    Assert-True ($info.Status -eq 200 -and $info.Json.ok -eq $true) "info failed: $($info.Body)"
    Assert-True ($info.Json.pcId.Length -ge 16) "missing pcId"
    Assert-True ($info.Json.libraryId.Length -ge 16) "missing libraryId"
    Assert-True ($info.Json.chunkSizeBytes -eq 4194304) "unexpected chunkSizeBytes"
    $lib1 = $info.Json.libraryId

    Write-Host "[2/8] Multi-chunk upload (5.5 MiB) + SHA-256 verification + archive path"
    $size1 = 4194304 + 1500000
    $data1 = New-Object byte[] $size1
    [System.Random]::new(42).NextBytes($data1)
    $sha1 = Get-Sha256Hex $data1
    $takenMs = [DateTimeOffset]::new(2026, 6, 15, 12, 0, 0, [TimeSpan]::Zero).ToUnixTimeMilliseconds()

    $init1 = Invoke-JsonPost "$baseUrl/api/companion/uploads/init" @{
        fileName = "IMG_TEST_01.jpg"
        category = "photo"
        size = $size1
        sha256 = $sha1
        takenAtMs = $takenMs
        clientKey = "e2e:photo:1"
    }
    Assert-True ($init1.Status -eq 200 -and $init1.Json.status -eq "uploading") "init1 failed: $($init1.Body)"
    $uploadId1 = $init1.Json.uploadId

    $chunk1a = New-Object byte[] 4194304
    [Array]::Copy($data1, 0, $chunk1a, 0, 4194304)
    $c1a = Invoke-RawPut "$baseUrl/api/companion/uploads/chunk?uploadId=$uploadId1&offset=0" $chunk1a
    Assert-True ($c1a.Status -eq 200 -and $c1a.Json.receivedBytes -eq 4194304) "chunk1a failed: $($c1a.Body)"

    Write-Host "[3/8] Wrong offset returns 409 offset_mismatch + resume"
    $chunk1b = New-Object byte[] 1500000
    [Array]::Copy($data1, 4194304, $chunk1b, 0, 1500000)
    $badChunk = Invoke-RawPut "$baseUrl/api/companion/uploads/chunk?uploadId=$uploadId1&offset=1024" $chunk1b
    Assert-True ($badChunk.Status -eq 409 -and $badChunk.Json.code -eq "offset_mismatch" -and $badChunk.Json.receivedBytes -eq 4194304) "expected 409 offset_mismatch: $($badChunk.Body)"

    $c1b = Invoke-RawPut "$baseUrl/api/companion/uploads/chunk?uploadId=$uploadId1&offset=4194304" $chunk1b
    Assert-True ($c1b.Status -eq 200 -and $c1b.Json.receivedBytes -eq $size1) "chunk1b failed: $($c1b.Body)"

    $comp1 = Invoke-JsonPost "$baseUrl/api/companion/uploads/complete" @{ uploadId = $uploadId1 }
    Assert-True ($comp1.Status -eq 200 -and $comp1.Json.status -eq "completed") "complete1 failed: $($comp1.Body)"
    Assert-True ($comp1.Json.relativePath -eq "Photos/2026-06/IMG_TEST_01.jpg") "unexpected relativePath: $($comp1.Json.relativePath)"
    $savedFile1 = Join-Path $recvDir1 ($comp1.Json.relativePath.Replace("/", "\"))
    Assert-True (Test-Path $savedFile1) "saved file missing"
    Assert-True ((Get-Sha256Hex ([System.IO.File]::ReadAllBytes($savedFile1))) -eq $sha1) "saved file sha mismatch"

    Write-Host "[4/8] Duplicate init hits instant dedup"
    $dupInit = Invoke-JsonPost "$baseUrl/api/companion/uploads/init" @{
        fileName = "IMG_TEST_01_COPY.jpg"
        category = "photo"
        size = $size1
        sha256 = $sha1
        takenAtMs = $takenMs
    }
    Assert-True ($dupInit.Status -eq 200 -and $dupInit.Json.status -eq "duplicate") "expected duplicate: $($dupInit.Body)"

    Write-Host "[5/8] Deleted archived target invalidates stale dedup index"
    Remove-Item $savedFile1 -Force
    $reInit = Invoke-JsonPost "$baseUrl/api/companion/uploads/init" @{
        fileName = "IMG_TEST_01.jpg"
        category = "photo"
        size = $size1
        sha256 = $sha1
        takenAtMs = $takenMs
    }
    Assert-True ($reInit.Status -eq 200 -and $reInit.Json.status -eq "uploading") "expected uploading after target delete: $($reInit.Body)"
    $reId = $reInit.Json.uploadId
    $null = Invoke-RawPut "$baseUrl/api/companion/uploads/chunk?uploadId=$reId&offset=0" $chunk1a
    $null = Invoke-RawPut "$baseUrl/api/companion/uploads/chunk?uploadId=$reId&offset=4194304" $chunk1b
    $reComp = Invoke-JsonPost "$baseUrl/api/companion/uploads/complete" @{ uploadId = $reId }
    Assert-True ($reComp.Status -eq 200 -and $reComp.Json.status -eq "completed") "reComp failed: $($reComp.Body)"

    Write-Host "[6/8] Server restart: half-chunk resume + idempotent complete"
    $data2 = New-Object byte[] 200000
    [System.Random]::new(99).NextBytes($data2)
    $sha2 = Get-Sha256Hex $data2
    $init2 = Invoke-JsonPost "$baseUrl/api/companion/uploads/init" @{
        fileName = "song.flac"
        category = "music"
        size = 200000
        sha256 = $sha2
    }
    $uploadId2 = $init2.Json.uploadId
    $half1 = New-Object byte[] 100000
    [Array]::Copy($data2, 0, $half1, 0, 100000)
    $null = Invoke-RawPut "$baseUrl/api/companion/uploads/chunk?uploadId=$uploadId2&offset=0" $half1

    # Restart HttpServer
    $server.Dispose()
    $server = New-Object KTLanDrop.HttpServer($recvDir1, $recvDir1, $Port)
    $server.Start()
    Start-Sleep -Milliseconds 300

    # Idempotent complete retry after restart
    $idemComp = Invoke-JsonPost "$baseUrl/api/companion/uploads/complete" @{ uploadId = $reId }
    Assert-True ($idemComp.Status -eq 200 -and $idemComp.Json.relativePath -eq "Photos/2026-06/IMG_TEST_01.jpg") "idempotent complete failed: $($idemComp.Body)"
    Assert-True (-not (Test-Path (Join-Path $recvDir1 "Photos\2026-06\IMG_TEST_01 (1).jpg"))) "should not create duplicate (1) file"

    # Resume half-uploaded session after restart
    $st2 = Invoke-JsonGet "$baseUrl/api/companion/uploads/status?uploadId=$uploadId2"
    Assert-True ($st2.Status -eq 200 -and $st2.Json.receivedBytes -eq 100000) "status after restart failed: $($st2.Body)"
    $half2 = New-Object byte[] 100000
    [Array]::Copy($data2, 100000, $half2, 0, 100000)
    $null = Invoke-RawPut "$baseUrl/api/companion/uploads/chunk?uploadId=$uploadId2&offset=100000" $half2
    $comp2 = Invoke-JsonPost "$baseUrl/api/companion/uploads/complete" @{ uploadId = $uploadId2 }
    Assert-True ($comp2.Status -eq 200 -and $comp2.Json.relativePath -eq "Music/song.flac") "comp2 failed: $($comp2.Body)"

    Write-Host "[7/8] ReceiveRoot switch triggers 409 library_mismatch"
    $data3 = [System.Text.Encoding]::UTF8.GetBytes("library switch test payload")
    $init3 = Invoke-JsonPost "$baseUrl/api/companion/uploads/init" @{
        fileName = "clip.mp4"
        category = "video"
        size = $data3.Length
        sha256 = (Get-Sha256Hex $data3)
    }
    $uploadId3 = $init3.Json.uploadId
    $server.ReceiveRoot = $recvDir2
    $st3 = Invoke-JsonGet "$baseUrl/api/companion/uploads/status?uploadId=$uploadId3"
    Assert-True ($st3.Status -eq 409 -and $st3.Json.code -eq "library_mismatch") "expected 409 library_mismatch: $($st3.Body)"
    $server.ReceiveRoot = $recvDir1

    Write-Host "[8/8] Staging folder hidden from /api/files and legacy /api/upload intact"
    $files = Invoke-JsonGet "$baseUrl/api/files"
    Assert-True ($files.Status -eq 200 -and ($files.Body -notmatch "ktlandrop-staging")) "staging leaked in /api/files: $($files.Body)"
    $legacyBytes = [System.Text.Encoding]::UTF8.GetBytes("legacy hello")
    $legacyContent = New-Object System.Net.Http.ByteArrayContent(,$legacyBytes)
    $legacyResp = $http.PostAsync("$baseUrl/api/upload?name=legacy.txt", $legacyContent).GetAwaiter().GetResult()
    Assert-True ([int]$legacyResp.StatusCode -eq 200) "legacy /api/upload regressed"

    Write-Host "`n[PASS] All 8 Companion API E2E checks passed!" -ForegroundColor Green
} finally {
    $env:KTLANDROP_STORE_DIR = $prevStoreDir
    if ($server -ne $null) { $server.Dispose() }
    $http.Dispose()
    if (Test-Path $tempRoot) {
        Remove-Item $tempRoot -Recurse -Force -ErrorAction SilentlyContinue
    }
}
