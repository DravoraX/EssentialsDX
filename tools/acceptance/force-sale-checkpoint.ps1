param(
    [Parameter(Mandatory=$true)][ValidateSet('paper','folia')][string]$Platform,
    [Parameter(Mandatory=$true)][ValidatePattern('^[a-z0-9-]{1,32}$')][string]$Run,
    [Parameter(Mandatory=$true)][int]$FixtureProcessId
)
$ErrorActionPreference='Stop'
$edxPort=if($Platform -eq 'paper'){25579}else{25580}
$edxManifest=[System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot "../../private/build-20261009-reliability/native/$Platform-receipt-$Run-manifest.json"))
if(Test-Path -LiteralPath $edxManifest){throw 'Prior evidence exists; refusing a stale force-stop'}
function Test-EdxFixtureIdentity {
    $edxListener=Get-NetTCPConnection -LocalPort $edxPort -State Listen
    $edxProcess=Get-CimInstance Win32_Process -Filter "ProcessId = $FixtureProcessId"
    if($edxListener.LocalAddress -ne '127.0.0.1' -or $edxListener.OwningProcess -ne $FixtureProcessId -or
        $edxProcess.Name -ne 'java.exe' -or $edxProcess.CommandLine -notmatch 'edx-jdk21-20260911.*-jar server.jar') {
        throw 'Disposable loopback fixture identity changed; refusing force-stop'
    }
}
Test-EdxFixtureIdentity
$edxDeadline=[DateTime]::UtcNow.AddSeconds(45)
while(-not(Test-Path -LiteralPath $edxManifest)) {
    if([DateTime]::UtcNow -gt $edxDeadline){throw 'No proven checkpoint; fixture was NOT force-stopped'}
    Start-Sleep -Milliseconds 50
}
$edxProof=Get-Content -Raw -LiteralPath $edxManifest | ConvertFrom-Json
if($edxProof.platform -ne $Platform -or $edxProof.state -ne 'DEBIT_INTENT' -or
    $edxProof.nativeInventory.Count -ne 0 -or $edxProof.balanceBeforeCredit -ne 1000 -or
    (([DateTime]::UtcNow)-(Get-Item -LiteralPath $edxManifest).LastWriteTimeUtc).TotalSeconds -gt 5){
    throw 'Checkpoint proof did not match; fixture was NOT force-stopped'
}
Test-EdxFixtureIdentity
Stop-Process -Id $FixtureProcessId -Force
[pscustomobject]@{Event='FORCED_DISPOSABLE_CHECKPOINT';Platform=$Platform;ProcessId=$FixtureProcessId;
    SaleId=$edxProof.id;State=$edxProof.state;At=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()} | ConvertTo-Json -Compress
