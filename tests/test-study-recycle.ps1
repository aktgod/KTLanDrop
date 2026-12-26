$ErrorActionPreference='Stop'
# Run with Windows PowerShell. Only the newly created test file goes to the Recycle Bin.
# Compile an isolated loopback-only server without the live companion upload store.
$repo=Split-Path -Parent $PSScriptRoot
$build=Join-Path $env:TEMP ('kt-recycle-'+[guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $build | Out-Null
Copy-Item -Path "$repo\*.cs","$repo\build.bat" -Destination $build
Push-Location $build
try {
 $source=[IO.File]::ReadAllText("$build\HttpServer.cs")
 if(!$source.Contains('new TcpListener(IPAddress.Any, Port)')){throw 'Check listener isolation'}
 $source.Replace('new TcpListener(IPAddress.Any, Port)','new TcpListener(IPAddress.Loopback, Port)').Replace('CompanionUploadManager.Start();','') |
     Set-Content HttpServer.cs -Encoding UTF8
 cmd.exe /c "build.bat <nul"
 if($LASTEXITCODE){throw 'Build failed'}
 [void][Reflection.Assembly]::LoadFrom("$build\KTLanDrop.exe")
} finally { Pop-Location }
$name='kt-recycle-test-'+[guid]::NewGuid().ToString('N')+'.txt'
$file=Join-Path 'E:\study' $name
$server=New-Object KTLanDrop.HttpServer('E:\study','',49358)
$flags=[Reflection.BindingFlags]'Instance,NonPublic'
$r=$server.GetType().GetField("Recycle",$flags).GetValue($server)
$pin=$r.GetType().GetMethod('Enable',$flags).Invoke($r,@())
$base='http://127.0.0.1:49358'
function Test-RecycleRequest($path,$revision,$key,$expected){
 $status=0
 try{
  $resp=Invoke-WebRequest "$base/api/companion/recycle" -UseBasicParsing -Method Post -Headers @{'X-KT-Recycle-Code'=$key} -Body @{path=$path;revision=$revision}
  $status=[int]$resp.StatusCode
 }catch{$status=[int]$_.Exception.Response.StatusCode}
 if($status -ne $expected){throw "unexpected response $status expected $expected"}
}
$created=$false
try{
 New-Item -ItemType File -Path $file -Value 'KTLanDrop recycle integration test' | Out-Null
 $created=$true
 $server.Start()
 $rev=((Invoke-RestMethod "$base/api/files").items | Where-Object name -eq $name).recycleRevision
 if(!$rev){throw 'missing revision'}
 Test-RecycleRequest $name $rev 'wrong' 403
 Add-Content -LiteralPath $file -Value ' changed'
 Test-RecycleRequest $name $rev $pin 409
 $rev=((Invoke-RestMethod "$base/api/files").items | Where-Object name -eq $name).recycleRevision
 Test-RecycleRequest '../study-test/none.txt' $rev $pin 409
 Test-RecycleRequest 'comic' $rev $pin 409
 Test-RecycleRequest '.ktlandrop-staging/none.part' $rev $pin 409
 if(!(Test-Path -LiteralPath $file)){throw 'file gone'}
 'PASS guards'
 Test-RecycleRequest $name $rev $pin 200
 if(Test-Path -LiteralPath $file){throw 'file still there'}
 $shell=New-Object -ComObject Shell.Application
 $bin=$shell.NameSpace(10)
 for($i=0;$i -lt 10;$i++){
  $found=@($bin.Items() | Where-Object { $_.Name -eq $name -or $_.Name -eq [IO.Path]::GetFileNameWithoutExtension($name) })
  if($found){break}
  Start-Sleep -Milliseconds 200
 }
 if(!$found){throw 'not found in bin'}
 'PASS confirmed recycle bin entry'
 Test-RecycleRequest $name $rev $pin 409
 $r.GetType().GetMethod('Disable',$flags).Invoke($r,@())
 Test-RecycleRequest $name $rev $pin 403
 'PASS replay and revoke'
} finally {
 $server.Stop()
 if($created -and (Test-Path -LiteralPath $file) -and [IO.File]::ReadAllText($file).StartsWith('KTLanDrop recycle integration test')){Remove-Item -LiteralPath $file}
}
