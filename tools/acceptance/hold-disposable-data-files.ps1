param([Parameter(Mandatory=$true)][ValidateSet('paper','folia','spigot','purpur')][string]$Platform)
# Windows-only fault injection, never production. No file contents are modified.
$ErrorActionPreference='Stop'
$fixtureRoot="C:/Users/ZenBook/.codex/tmp/edx-native-20260915/$Platform"
$ports=@{paper=25579;folia=25580;spigot=25583;purpur=25584}
$listener=Get-NetTCPConnection -LocalPort $ports[$Platform] -State Listen
if($listener.LocalAddress -ne '127.0.0.1'){throw 'Disposable loopback listener required'}
$streams=@()
try {
    foreach($name in @('locations.yml','profiles.yml')) {
        $target=[IO.Path]::GetFullPath("$fixtureRoot/plugins/EssentialsDX/data/$name")
        if(!(Test-Path -LiteralPath $target -PathType Leaf)){throw 'Existing fixture data file required'}
        # Allow readers, but deny replacement/deletion by the native atomic writer.
        $streams+= [IO.FileStream]::new($target,[IO.FileMode]::Open,[IO.FileAccess]::Read,[IO.FileShare]::Read)
    }
    [pscustomobject]@{event='FILE_REPLACEMENT_LOCKED';platform=$Platform;files=2} | ConvertTo-Json -Compress
    # Closed stdin/explicit release/20-second timeout all release the locks.
    $release=[Console]::In.ReadLineAsync()
    if(!$release.Wait(20000)){throw 'Disposable lock timed out; released automatically'}
} finally { foreach($stream in $streams){$stream.Dispose()} }
[pscustomobject]@{event='FILE_REPLACEMENT_RELEASED';platform=$Platform} | ConvertTo-Json -Compress
