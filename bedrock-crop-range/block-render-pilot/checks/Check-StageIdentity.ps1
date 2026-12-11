param(
    [string]$ServerRoot = 'D:\project\PaperGeyserSurvival'
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression.FileSystem

$pilotRoot = Split-Path -Parent $PSScriptRoot
$outDir = Join-Path $pilotRoot 'out'
New-Item -ItemType Directory -Force -Path $outDir | Out-Null

$cropYml = Join-Path $ServerRoot 'plugins\CraftEngine\resources\dumplings_delight\configuration\crops_entity.yml'
$cedata = Join-Path $ServerRoot 'plugins\Geyser-Spigot\extensions\craftengine\data\craftengine.cedata'

if (-not (Test-Path -LiteralPath $cropYml)) { throw "missing crop config: $cropYml" }
if (-not (Test-Path -LiteralPath $cedata)) { throw "missing CE data: $cedata" }

# Parse the eight appearances of the target crop from the CE YAML.
$lines = [System.IO.File]::ReadAllLines($cropYml)
$stageItems = @{}
for ($i = 0; $i -lt $lines.Count; $i++) {
    if ($lines[$i] -match '^\s*age=(\d+):\s*$') {
        $age = [int]$Matches[1]
        $item = $null
        $limit = [Math]::Min($i + 10, $lines.Count)
        for ($j = $i + 1; $j -lt $limit; $j++) {
            if ($lines[$j] -match '^\s*item:\s*(\S+)\s*$') {
                $item = $Matches[1]
                break
            }
        }
        if ($null -ne $item -and -not $stageItems.ContainsKey($age)) {
            $stageItems[$age] = $item
        }
    }
}

$expectedAges = 0..7
$missingAges = @($expectedAges | Where-Object { -not $stageItems.ContainsKey($_) })
$badItems = @()
foreach ($age in $expectedAges) {
    if (-not $stageItems.ContainsKey($age)) { continue }
    $expected = "dumplings_delight:entity_renderer/chinese_cabbages_stage$age"
    if ($stageItems[$age] -ne $expected) {
        $badItems += [pscustomobject]@{ age = $age; expected = $expected; actual = $stageItems[$age] }
    }
}
$distinctItems = @($stageItems.Values | Sort-Object -Unique)
$serverSideStagesUnique = (($missingAges.Count -eq 0) -and ($badItems.Count -eq 0) -and ($distinctItems.Count -eq 8))

# Read the generated Geyser block registration plan from the CE data zip.
$zip = [System.IO.Compression.ZipFile]::OpenRead($cedata)
try {
    $entry = $zip.GetEntry('craftengine/blocks.json')
    if ($null -eq $entry) { throw 'craftengine/blocks.json not found in cedata' }
    $reader = New-Object System.IO.StreamReader($entry.Open(), [System.Text.Encoding]::UTF8)
    try { $jsonText = $reader.ReadToEnd() } finally { $reader.Dispose() }
} finally {
    $zip.Dispose()
}

$plan = $jsonText | ConvertFrom-Json
$entries = @($plan.entries)
$targetEntries = @($entries | Where-Object { $_.name -match '^ce/world/.*chinese_cabbages' })
$bedrockBlockCount = $targetEntries.Count

$serverStates = @()
$targetEntryName = $null
$hasAgeMetadata = $false
if ($bedrockBlockCount -ge 1) {
    $targetEntryName = $targetEntries[0].name
    $serverStates = @($targetEntries[0].server_states)
    $flatten = $targetEntries[0].name + '|' + $targetEntries[0].geometry + '|' +
        (($targetEntries[0].materials.PSObject.Properties | ForEach-Object { $_.Value }) -join '|') + '|' +
        (($serverStates | ForEach-Object { $_.state }) -join '|')
    $hasAgeMetadata = $flatten -match '\bage\b|age='
}
$stateIds = @($serverStates | ForEach-Object { [int]$_.id })
$distinctStateIds = @($stateIds | Sort-Object -Unique)

$blockRenderReady = $serverSideStagesUnique -and
    ($bedrockBlockCount -eq 1) -and
    ($distinctStateIds.Count -eq 16) -and
    $hasAgeMetadata

$result = [pscustomobject]@{
    check = 'stage-identity'
    targetCrop = 'dumplings_delight:chinese_cabbages'
    serverSideStagesUnique = $serverSideStagesUnique
    stageCount = $stageItems.Count
    distinctRendererIds = $distinctItems.Count
    missingAges = $missingAges
    badItems = $badItems
    bedrockBlockEntries = $bedrockBlockCount
    targetBedrockEntry = $targetEntryName
    serverStates = $serverStates.Count
    distinctServerStates = $distinctStateIds.Count
    ageMetadataInBedrockPlan = $hasAgeMetadata
    blockRenderReady = $blockRenderReady
    verdict = if ($blockRenderReady) { 'PASS' } else { 'BLOCKED: 8 server-side stages collapse into a single opaque Bedrock block entry' }
    observedAt = (Get-Date).ToString('o')
}

$json = $result | ConvertTo-Json -Depth 8
$path = Join-Path $outDir 'stage-identity.json'
[System.IO.File]::WriteAllText($path, $json, (New-Object System.Text.UTF8Encoding($false)))
Write-Output $json