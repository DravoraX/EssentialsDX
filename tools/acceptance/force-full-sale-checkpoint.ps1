param(
    [Parameter(Mandatory=$true)][ValidateSet('paper','folia')][string]$Platform,
    [Parameter(Mandatory=$true)][ValidatePattern('^[a-z0-9-]{1,24}$')][string]$Run,
    [Parameter(Mandatory=$true)][int]$FixtureProcessId
)
$ErrorActionPreference='Stop'
$edxPort=if($Platform -eq 'paper'){25579}else{25580}
$edxRoot="C:/Users/ZenBook/.codex/tmp/edx-native-20260915/$Platform"
$edxManifest=[IO.Path]::GetFullPath((Join-Path $PSScriptRoot "../../private/acceptance-20261015-recovery/native/$Platform-full-$Run-manifest.json"))
if(Test-Path -LiteralPath $edxManifest){throw 'Prior proof exists; refusing stale process stop'}
function Test-EdxFullFixtureIdentity {
    $edxListener=Get-NetTCPConnection -LocalPort $edxPort -State Listen
    $edxProcess=Get-CimInstance Win32_Process -Filter "ProcessId = $FixtureProcessId"
    if($edxListener.LocalAddress -ne '127.0.0.1' -or $edxListener.OwningProcess -ne $FixtureProcessId -or
        $edxProcess.Name -ne 'java.exe' -or $edxProcess.CommandLine -notmatch 'edx-jdk21-20260911.*-jar server.jar'){
        throw 'Disposable loopback process identity changed; refusing force-stop'
    }
}
Test-EdxFullFixtureIdentity
$edxDeadline=[DateTime]::UtcNow.AddSeconds(60)
while(-not(Test-Path -LiteralPath $edxManifest)){
    if([DateTime]::UtcNow -gt $edxDeadline){throw 'No proven checkpoint; fixture NOT force-stopped'}
    Start-Sleep -Milliseconds 25
}
$edxProof=Get-Content -Raw -LiteralPath $edxManifest | ConvertFrom-Json
if($edxProof.platform -ne $Platform -or $edxProof.state -ne 'DEBIT_INTENT' -or
    $edxProof.inventoryCheckpointValidated -ne $true -or $edxProof.nativeInventoryCount -ne 35 -or
    $edxProof.balanceBeforeCredit -ne 1000 -or $edxProof.nativeInventorySha256 -notmatch '^[a-f0-9]{64}$' -or
    $edxProof.artifactSha256 -ne (Get-FileHash -LiteralPath "$edxRoot/plugins/EssentialsDX-0.2.11.jar").Hash.ToLowerInvariant() -or
    (([DateTime]::UtcNow)-(Get-Item -LiteralPath $edxManifest).LastWriteTimeUtc).TotalSeconds -gt 5){
    throw 'Full inventory proof not valid; fixture NOT force-stopped'
}
Test-EdxFullFixtureIdentity
Stop-Process -Id $FixtureProcessId -Force
[pscustomobject]@{Event='FORCED_DISPOSABLE_FULL_CHECKPOINT';Platform=$Platform;ProcessId=$FixtureProcessId;
    SaleId=$edxProof.id;State=$edxProof.state;At=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()} | ConvertTo-Json -Compress
