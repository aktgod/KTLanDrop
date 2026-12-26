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
 $auth=[IO.File]::ReadAllText("$build\StudyRecycle.cs")
 $setting='Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData)'
 if(!$auth.Contains($setting)){throw 'Check pairing store isolation'}
 $auth.Replace($setting,'Path.GetDirectoryName(typeof(StudyRecycle).Assembly.Location)') |
     Set-Content StudyRecycle.cs -Encoding UTF8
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
$rsa=New-Object Security.Cryptography.RSACryptoServiceProvider(2048)
$rsa.PersistKeyInCsp=$false
$modulus=$rsa.ExportParameters($false).Modulus
function Test-Pair($code,$expected){
 try{
  $resp=Invoke-WebRequest "$base/api/companion/recycle/pair" -UseBasicParsing -Method Post -Headers @{'X-KT-Recycle-Code'=$code} -Body @{modulus=[Convert]::ToBase64String($modulus)}
  $status=[int]$resp.StatusCode
 }catch{$status=[int]$_.Exception.Response.StatusCode}
 if($status -ne $expected){throw "unexpected pairing status=$status expected=$expected"}
}
function Test-RecycleRequest($path,$revision,$key,$expected,[switch]$comic){
 $suffix=if($comic){"/comic"}else{""}
 $domain=if($comic){"KTLanDrop-comic-recycle-v1"}else{"KTLanDrop-recycle-v1"}
 $status=0
 if($key -eq 'replay'){
  $body=$script:lastBody
 }else{
  $nonce=(Invoke-RestMethod "$base/api/companion/recycle/challenge" -Method Post -Body '').nonce
  $data=[Text.Encoding]::UTF8.GetBytes("$domain`n$nonce`n$path`n$revision")
  $sig=[Convert]::ToBase64String($rsa.SignData($data,'SHA256'))
  $body=@{path=$path;revision=$revision;nonce=$nonce;signature=$sig}
  if($key -eq 'wrong'){$body.path='invalid'}
  $script:lastBody=$body
 }
 try{
  $resp=Invoke-WebRequest "$base/api/companion/recycle$suffix" -UseBasicParsing -Method Post -Body $body
  $status=[int]$resp.StatusCode
 }catch{$status=[int]$_.Exception.Response.StatusCode}
 if($status -ne $expected){throw "unexpected response $status expected $expected"}
}
$created=$false
try{
 New-Item -ItemType File -Path $file -Value 'KTLanDrop recycle integration test' | Out-Null
 $created=$true
 $server.Start()
 Test-Pair 'incorrect' 403
 Test-Pair $pin 200
 Test-Pair $pin 403
 $server.Stop()
 $server=New-Object KTLanDrop.HttpServer('E:\study','',49358)
 $r=$server.GetType().GetField("Recycle",$flags).GetValue($server)
 $server.Start()
 $id=[Convert]::ToBase64String([Security.Cryptography.SHA256]::Create().ComputeHash($modulus))
 if((Invoke-RestMethod "$base/api/files").recycleKeyId -cne $id){throw 'key missing after restart'}
 'PASS single-use pairing, persisted public key and server restart'
 $rev=((Invoke-RestMethod "$base/api/files").items | Where-Object name -eq $name).recycleRevision
 if(!$rev){throw 'missing revision'}
 Test-RecycleRequest $name $rev 'wrong' 403
 Add-Content -LiteralPath $file -Value ' changed'
 Test-RecycleRequest $name $rev "signed" 409
 $rev=((Invoke-RestMethod "$base/api/files").items | Where-Object name -eq $name).recycleRevision
 Test-RecycleRequest '../study-test/none.txt' $rev "signed" 409
 Test-RecycleRequest 'comic' $rev "signed" 409
 Test-RecycleRequest '.ktlandrop-staging/none.part' $rev "signed" 409
 if(!(Test-Path -LiteralPath $file)){throw 'file gone'}
 'PASS guards'
 Test-RecycleRequest $name $rev "signed" 200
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
 Test-RecycleRequest $name $rev 'replay' 403
 Test-RecycleRequest $name $rev "signed" 409
 # Use only a randomly named synthetic comic library, never an existing series.
 $sandbox=Join-Path 'E:\study' ('kt-books-'+[guid]::NewGuid().ToString('N'))
 $title='kt-comic-'+[guid]::NewGuid().ToString('N')
 $series='comic/jm/'+$title
 $book=Join-Path $sandbox $series
 $neighbor=Join-Path $sandbox 'comic/jm/other'
 New-Item -ItemType Directory -Path "$book\01","$book\02","$neighbor\01" | Out-Null
 foreach($folder in @("$book\01","$book\02","$neighbor\01")){
  [IO.File]::WriteAllText("$folder\1.jpg",'test image')
 }
 $server.ShareRoot=$sandbox
 $shelf=Invoke-RestMethod "$base/api/comic/shelf"
 if($shelf.books.Count -ne 2){throw 'unexpected synthetic shelf'}
 function Get-Preview($series){
  Invoke-RestMethod "$base/api/comic/recycle-preview?series=$([uri]::EscapeDataString($series))"
 }
 $plan=Get-Preview $series
 if($plan.chapters -ne 2 -or $plan.files -ne 2){throw 'scope mismatch'}
 Test-RecycleRequest $series $plan.revision 'signed' 409
 Test-RecycleRequest 'comic/jm' $plan.revision 'signed' 409 -comic
 Test-RecycleRequest 'comic' $plan.revision 'signed' 409 -comic
 Test-RecycleRequest '/' $plan.revision 'signed' 409 -comic
 [IO.File]::WriteAllText("$book\01\extra.txt",'not comic')
 Test-RecycleRequest $series $plan.revision 'signed' 409 -comic
 Remove-Item -LiteralPath "$book\01\extra.txt"
 [IO.File]::WriteAllText("$book\02\2.jpg",'new page')
 Test-RecycleRequest $series $plan.revision 'signed' 409 -comic
 $plan=Get-Preview $series
 Test-RecycleRequest $series $plan.revision 'signed' 200 -comic
 if((Test-Path -LiteralPath $book) -or !(Test-Path -LiteralPath "$neighbor\01\1.jpg")){throw 'wrong folder recycled'}
 if((Invoke-RestMethod "$base/api/comic/shelf").books.Count -ne 1){throw 'stale shelf'}
 $hit=@($bin.Items() | Where-Object { $_.Name -eq $title })
 if($hit.Count -ne 1 -or !$hit[0].IsFolder){throw 'missing folder in recycle bin'}
 'PASS comic scope, stale preview, single folder in Recycle Bin, neighboring book and refreshed shelf'
 $server.ShareRoot='E:\study'
 Remove-Item -LiteralPath "$neighbor\01\1.jpg"
 foreach($empty in @("$neighbor\01",$neighbor,"$sandbox\comic\jm","$sandbox\comic",$sandbox)){[IO.Directory]::Delete($empty)}
 $r.GetType().GetMethod('Revoke',$flags).Invoke($r,@())
 Test-RecycleRequest $name $rev "signed" 403
 if((Invoke-RestMethod "$base/api/files").recycleKeyId){throw 'still authorized'}
 'PASS replay and revoke'
} finally {
 $rsa.Dispose()
 $server.Stop()
 if($created -and (Test-Path -LiteralPath $file) -and [IO.File]::ReadAllText($file).StartsWith('KTLanDrop recycle integration test')){Remove-Item -LiteralPath $file}
}
