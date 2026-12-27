param(
    [Parameter(Mandatory=$true)][ValidateSet('paper','folia')][string]$Platform,
    [Parameter(Mandatory=$true)][ValidateSet('intent-abort','credit-abort')][string]$Scenario,
    [Parameter(Mandatory=$true)][ValidatePattern('^[a-z0-9-]{1,24}$')][string]$Run,
    [Parameter(Mandatory=$true)][int]$FixtureProcessId
)
$ErrorActionPreference='Stop'
$edxPort=if($Platform -eq 'paper'){25579}else{25580}
$edxRoot="C:/Users/ZenBook/.codex/tmp/edx-native-20260915/$Platform"
$edxProofFile=[IO.Path]::GetFullPath((Join-Path $PSScriptRoot "../../private/acceptance-20261015-boundaries/native/$Platform-$Scenario-$Run-proof.json"))
if(Test-Path -LiteralPath $edxProofFile){throw 'Prior proof exists; refusing stale process stop'}
function Test-EdxBoundaryIdentity {
    $edxListener=Get-NetTCPConnection -LocalPort $edxPort -State Listen
    $edxProcess=Get-CimInstance Win32_Process -Filter "ProcessId = $FixtureProcessId"
    if($edxListener.LocalAddress -ne '127.0.0.1' -or $edxListener.OwningProcess -ne $FixtureProcessId -or
        $edxProcess.Name -ne 'java.exe' -or $edxProcess.CommandLine -notmatch 'edx-jdk21-20260911.*-jar server.jar'){
        throw 'Disposable loopback Java identity changed; refusing force-stop'
    }
}
Test-EdxBoundaryIdentity
$edxDeadline=[DateTime]::UtcNow.AddSeconds(90)
while(-not(Test-Path -LiteralPath $edxProofFile)){
    if([DateTime]::UtcNow -gt $edxDeadline){throw 'No proven checkpoint; fixture NOT force-stopped'}
    Start-Sleep -Milliseconds 25
}
$edxProof=Get-Content -Raw -LiteralPath $edxProofFile | ConvertFrom-Json
$edxExpectedState=if($Scenario -eq 'credit-abort'){'ITEMS_SAVED'}else{'PREPARED'}
$edxExpectedCount=if($Scenario -eq 'credit-abort'){35}else{36}
if($edxProof.platform -ne $Platform -or $edxProof.scenario -ne $Scenario -or $edxProof.run -ne $Run -or
    $edxProof.state -ne $edxExpectedState -or $edxProof.nativeInventoryCount -ne $edxExpectedCount -or
    $edxProof.balanceBeforeCredit -ne 1000 -or $edxProof.nativeInventorySha256 -notmatch '^[a-f0-9]{64}$' -or
    $edxProof.artifactSha256 -ne (Get-FileHash -LiteralPath "$edxRoot/plugins/EssentialsDX-0.2.12.jar").Hash.ToLowerInvariant() -or
    (([DateTime]::UtcNow)-(Get-Item -LiteralPath $edxProofFile).LastWriteTimeUtc).TotalSeconds -gt 5){
    throw 'Invalid/stale native boundary proof; fixture NOT force-stopped'
}
Test-EdxBoundaryIdentity
Stop-Process -Id $FixtureProcessId -Force
[pscustomobject]@{Event='FORCED_DISPOSABLE_SALE_BOUNDARY';Platform=$Platform;Scenario=$Scenario;
    ProcessId=$FixtureProcessId;SaleId=$edxProof.id;State=$edxProof.state;
    At=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()} | ConvertTo-Json -Compress
