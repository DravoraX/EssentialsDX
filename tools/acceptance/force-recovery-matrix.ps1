param(
    [Parameter(Mandatory=$true)][ValidateSet('paper','folia','spigot','purpur')][string]$Platform,
    [Parameter(Mandatory=$true)][ValidatePattern('^[0-9a-f]{12}$')][string]$Run,
    [Parameter(Mandatory=$true)][int]$FixtureProcessId
)
$ErrorActionPreference='Stop'
$edxPorts=@{paper=25579;folia=25580;spigot=25583;purpur=25584}
$edxRoot="C:/Users/ZenBook/.codex/tmp/edx-native-20260915/$Platform"
$edxProofPath=[IO.Path]::GetFullPath((Join-Path $PSScriptRoot "../../private/acceptance-20261015-recovery-matrix/$Platform-$Run/crash-proof.json"))
$edxProof=Get-Content -LiteralPath $edxProofPath -Raw | ConvertFrom-Json
if($edxProof.platform -ne $Platform -or $edxProof.run -ne $Run -or $edxProof.pid -ne $FixtureProcessId -or
    $edxProof.state -ne 'ITEMS_SAVED' -or $edxProof.balance -ne 1000 -or $edxProof.credits -ne 0 -or
    $edxProof.inventoryCount -ne 35 -or $edxProof.inventorySha256 -notmatch '^[a-f0-9]{64}$' -or
    $edxProof.receipt -ne $edxProof.saleId -or $edxProof.failedRecoveryLogCount -lt 2 -or
    ([DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()-$edxProof.at) -gt 15000 -or
    $edxProof.artifactSha256 -ne 'fc8eda6591127c45a43d131b3917ba64a970360c0fc87b406fa23ff3e86cf2cc' -or
    $edxProof.artifactSha256 -ne (Get-FileHash -LiteralPath "$edxRoot/plugins/EssentialsDX-0.2.14.jar").Hash.ToLowerInvariant()){
    throw 'Invalid/stale recovery proof; no process stopped'
}
$edxListener=@(Get-NetTCPConnection -LocalPort $edxPorts[$Platform] -State Listen)
$edxProcess=Get-CimInstance Win32_Process -Filter "ProcessId = $FixtureProcessId"
if($edxListener.Count -ne 1 -or $edxListener[0].LocalAddress -ne '127.0.0.1' -or
    $edxListener[0].OwningProcess -ne $FixtureProcessId -or $edxProcess.Name -ne 'java.exe' -or
    $edxProcess.CommandLine -notmatch 'edx-jdk21-20260911.*-jar server.jar'){
    throw 'Disposable Java/listener identity mismatch; no process stopped'
}
Stop-Process -Id $FixtureProcessId -Force
[pscustomobject]@{event='FORCED_DISPOSABLE_RECOVERY';platform=$Platform;pid=$FixtureProcessId;
    saleId=$edxProof.saleId;at=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()} | ConvertTo-Json -Compress
