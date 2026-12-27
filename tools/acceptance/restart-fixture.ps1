param(
    [Parameter(Mandatory=$true)][string]$Java,
    [Parameter(Mandatory=$true)][string]$FixtureDirectory,
    [Parameter(Mandatory=$true)][string]$EvidenceDirectory
)
$ErrorActionPreference = 'Stop'
# Test-only supervisor. Never use this as a production hosting/start script.
$fixturePath = (Resolve-Path -LiteralPath $FixtureDirectory).Path
$evidencePath = (Resolve-Path -LiteralPath $EvidenceDirectory).Path
$properties = Get-Content -LiteralPath (Join-Path $fixturePath 'server.properties')
if ($properties -notcontains 'server-ip=127.0.0.1' -or
    $properties -notcontains 'server-port=25580' -or
    (Split-Path $fixturePath -Leaf) -ne 'folia') {
    throw 'Only the loopback Folia acceptance fixture on port 25580 is allowed.'
}
Push-Location -LiteralPath $fixturePath
try {
    for ($boot = 1; $boot -le 2; $boot++) {
        Write-Output "ESSENTIALSDX FIXTURE BOOT $boot OF 2"
        & $Java '-Xms256M' '-Xmx1200M' '-jar' 'server.jar' '--nogui'
        $serverExit = $LASTEXITCODE
        Copy-Item -LiteralPath (Join-Path $fixturePath 'logs/latest.log') -Destination (Join-Path $evidencePath "folia-final-boot-$boot.log")
        if ($serverExit -ne 0) { throw "Fixture exited with code $serverExit; refusing automatic retry." }
        # Exactly one relaunch after a clean exit, then leave the server stopped.
    }
} finally { Pop-Location }
