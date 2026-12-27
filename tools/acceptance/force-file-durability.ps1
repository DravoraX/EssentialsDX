param(
    [Parameter(Mandatory=$true)][ValidateSet('paper','folia','spigot','purpur')][string]$Platform,
    [Parameter(Mandatory=$true)][ValidatePattern('^[a-z0-9-]{1,20}$')][string]$Run,
    [Parameter(Mandatory=$true)][int]$FixtureProcessId
)
$ErrorActionPreference='Stop'
$ports=@{paper=25579;folia=25580;spigot=25583;purpur=25584}
$fixtureRoot="C:/Users/ZenBook/.codex/tmp/edx-native-20260915/$Platform"
$proofPath=[IO.Path]::GetFullPath((Join-Path $PSScriptRoot "../../private/acceptance-20261015-file-durability/native/$Platform-$Run-proof.json"))
if(Test-Path -LiteralPath $proofPath){throw 'Prior proof exists; refusing stale process stop'}
function Assert-FixtureIdentity {
    $listener=Get-NetTCPConnection -LocalPort $ports[$Platform] -State Listen
    $process=Get-CimInstance Win32_Process -Filter "ProcessId = $FixtureProcessId"
    if($listener.LocalAddress -ne '127.0.0.1' -or $listener.OwningProcess -ne $FixtureProcessId -or
        $process.Name -ne 'java.exe' -or $process.CommandLine -notmatch 'edx-jdk21-20260911.*-jar server.jar'){
        throw 'Disposable Java identity changed; refusing process stop'
    }
}
Assert-FixtureIdentity
$deadline=[DateTime]::UtcNow.AddSeconds(90)
while(!(Test-Path -LiteralPath $proofPath)){
    if([DateTime]::UtcNow -gt $deadline){throw 'No fresh proof; fixture NOT force-stopped'}
    Start-Sleep -Milliseconds 25
}
$proof=Get-Content -LiteralPath $proofPath -Raw | ConvertFrom-Json
if($proof.platform -ne $Platform -or $proof.run -ne $Run -or !$proof.failedWritesRejected -or
    $proof.profile.nickname -ne 'EDXCommitted' -or !$proof.savedHome -or
    $proof.artifactSha256 -ne (Get-FileHash -LiteralPath "$fixtureRoot/plugins/EssentialsDX-0.2.13.jar").Hash.ToLowerInvariant() -or
    $proof.locationsSha256 -ne (Get-FileHash -LiteralPath "$fixtureRoot/plugins/EssentialsDX/data/locations.yml").Hash.ToLowerInvariant() -or
    (([DateTime]::UtcNow)-(Get-Item -LiteralPath $proofPath).LastWriteTimeUtc).TotalSeconds -gt 5){
    throw 'Invalid/stale file proof; fixture NOT force-stopped'
}
Assert-FixtureIdentity
Stop-Process -Id $FixtureProcessId -Force
[pscustomobject]@{Event='FORCED_DISPOSABLE_FILE_DURABILITY';Platform=$Platform;ProcessId=$FixtureProcessId;
    At=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()} | ConvertTo-Json -Compress
