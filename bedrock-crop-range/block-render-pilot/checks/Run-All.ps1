param(
    [string]$ServerRoot = 'D:\project\PaperGeyserSurvival'
)

$ErrorActionPreference = 'Stop'
$pilotRoot = Split-Path -Parent $PSScriptRoot
$outDir = Join-Path $pilotRoot 'out'

& (Join-Path $PSScriptRoot 'Check-StageIdentity.ps1') -ServerRoot $ServerRoot | Out-Null
& (Join-Path $PSScriptRoot 'Check-MappingSafety.ps1') -ServerRoot $ServerRoot | Out-Null
& (Join-Path $PSScriptRoot 'Check-UpgradeFallback.ps1') -ServerRoot $ServerRoot | Out-Null

$stage = Get-Content -LiteralPath (Join-Path $outDir 'stage-identity.json') -Raw | ConvertFrom-Json
$mapping = Get-Content -LiteralPath (Join-Path $outDir 'mapping-safety.json') -Raw | ConvertFrom-Json
$upgrade = Get-Content -LiteralPath (Join-Path $outDir 'upgrade-compat.json') -Raw | ConvertFrom-Json

$summary = [pscustomobject]@{
    generatedAt = (Get-Date).ToString('o')
    target = 'dumplings_delight:chinese_cabbages'
    serverSideStagesUnique = $stage.serverSideStagesUnique
    stageCount = $stage.stageCount
    distinctRendererIds = $stage.distinctRendererIds
    bedrockBlockEntries = $stage.bedrockBlockEntries
    serverStates = $stage.serverStates
    ageMetadataInBedrockPlan = $stage.ageMetadataInBedrockPlan
    mappingSafe = $mapping.mappingSafe
    nonTargetUnchanged = $mapping.nonTargetUnchanged
    upgradeCompatible = $upgrade.upgradeCompatible
    worldBlockAssetsPresent = $upgrade.worldBlockAssetsPresent
    pilotAllowed = $upgrade.upgradeCompatible
    recommendation = if ($upgrade.upgradeCompatible) { 'candidate may be built default-off' } else { 'do not build a runtime-ID dependent sample; keep display entities' }
}
$json = $summary | ConvertTo-Json -Depth 8
[System.IO.File]::WriteAllText((Join-Path $outDir 'summary.json'), $json, (New-Object System.Text.UTF8Encoding($false)))
Write-Output $json

if (-not $upgrade.upgradeCompatible) { exit 3 }