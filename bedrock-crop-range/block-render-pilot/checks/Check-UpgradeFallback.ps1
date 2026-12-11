param(
    [string]$ServerRoot = 'D:\project\PaperGeyserSurvival'
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression.FileSystem

$pilotRoot = Split-Path -Parent $PSScriptRoot
$outDir = Join-Path $pilotRoot 'out'
$stagePath = Join-Path $outDir 'stage-identity.json'
$mappingPath = Join-Path $outDir 'mapping-safety.json'
$baselinePath = Join-Path $outDir 'baseline.json'
$mcpack = Join-Path $ServerRoot 'plugins\Geyser-Spigot\extensions\craftengine\cache\client.mcpack'

if (-not (Test-Path -LiteralPath $stagePath)) { throw "missing $stagePath; run Check-StageIdentity.ps1 first" }
if (-not (Test-Path -LiteralPath $mappingPath)) { throw "missing $mappingPath; run Check-MappingSafety.ps1 first" }

$stage = Get-Content -LiteralPath $stagePath -Raw | ConvertFrom-Json
$mapping = Get-Content -LiteralPath $mappingPath -Raw | ConvertFrom-Json
$baseline = $null
if (Test-Path -LiteralPath $baselinePath) {
    $baseline = Get-Content -LiteralPath $baselinePath -Raw | ConvertFrom-Json
}

# The current generated Bedrock pack has no world model/texture for this crop;
# verify that instead of assuming it.
$worldAssetsPresent = $false
$worldAssetPrefixes = @(
    'models/entity/ce/world/dumplings_delight/chinese_cabbages',
    'textures/ce/world/dumplings_delight/chinese_cabbages',
    'textures/blocks/ce/world/dumplings_delight/chinese_cabbages'
)
if (Test-Path -LiteralPath $mcpack) {
    $zip = [System.IO.Compression.ZipFile]::OpenRead($mcpack)
    try {
        foreach ($e in $zip.Entries) {
            foreach ($p in $worldAssetPrefixes) {
                if ($e.FullName.StartsWith($p, [System.StringComparison]::OrdinalIgnoreCase)) {
                    $worldAssetsPresent = $true
                }
            }
        }
    } finally {
        $zip.Dispose()
    }
}

$baselinePresent = $null -ne $baseline
$planFormatSame = $baselinePresent -and ([string]$baseline.planFormat -eq [string]$mapping.planFormat)
$targetEntrySame = $baselinePresent -and ($baseline.targetEntry -eq $mapping.targetEntry)
$idsMatch = $baselinePresent -and ($mapping.targetStateIdsMatchBaseline -eq $true)
$nonTargetUnchanged = $baselinePresent -and ($mapping.nonTargetUnchanged -eq $true)
$rendererStagesUnique = ($stage.serverSideStagesUnique -eq $true)
$bedrockReady = ($stage.blockRenderReady -eq $true)
$mappingSafe = ($mapping.mappingSafe -eq $true)

$compatible = $baselinePresent -and $planFormatSame -and $targetEntrySame -and $idsMatch -and
    $nonTargetUnchanged -and $rendererStagesUnique -and $bedrockReady -and $mappingSafe -and $worldAssetsPresent

$result = [pscustomobject]@{
    check = 'upgrade-fallback'
    baselinePresent = $baselinePresent
    planFormatSame = $planFormatSame
    targetEntrySame = $targetEntrySame
    targetStateIdsMatch = $idsMatch
    nonTargetUnchanged = $nonTargetUnchanged
    rendererStagesUnique = $rendererStagesUnique
    bedrockBlockMappingReady = $bedrockReady
    mappingSafe = $mappingSafe
    worldBlockAssetsPresent = $worldAssetsPresent
    upgradeCompatible = $compatible
    defaultEnabled = $false
    fallback = 'keep the current item_display entity renderer; do not enable block pilot'
    verdict = if ($compatible) { 'PASS' } else { 'BLOCKED: default-off fallback is mandatory on this plan' }
    observedAt = (Get-Date).ToString('o')
}

$json = $result | ConvertTo-Json -Depth 8
$path = Join-Path $outDir 'upgrade-compat.json'
[System.IO.File]::WriteAllText($path, $json, (New-Object System.Text.UTF8Encoding($false)))
Write-Output $json