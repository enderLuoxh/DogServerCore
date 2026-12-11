param(
    [string]$ServerRoot = 'D:\project\PaperGeyserSurvival',
    [switch]$WriteBaseline
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression.FileSystem

$pilotRoot = Split-Path -Parent $PSScriptRoot
$outDir = Join-Path $pilotRoot 'out'
New-Item -ItemType Directory -Force -Path $outDir | Out-Null
$baselinePath = Join-Path $outDir 'baseline.json'

$cedata = Join-Path $ServerRoot 'plugins\Geyser-Spigot\extensions\craftengine\data\craftengine.cedata'
if (-not (Test-Path -LiteralPath $cedata)) { throw "missing CE data: $cedata" }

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
if ($targetEntries.Count -ne 1) {
    throw "expected exactly one target Bedrock block entry, found $($targetEntries.Count)"
}
$target = $targetEntries[0]
$targetIds = @($target.server_states | ForEach-Object { [int]$_.id } | Sort-Object -Unique)

# Every server-state ID should have exactly one owner entry.
$owners = @{}
foreach ($e in $entries) {
    foreach ($s in @($e.server_states)) {
        $id = [int]$s.id
        if (-not $owners.ContainsKey($id)) {
            $owners[$id] = New-Object System.Collections.Generic.List[string]
        }
        if (-not $owners[$id].Contains($e.name)) {
            $owners[$id].Add($e.name)
        }
    }
}

$targetOwners = @()
$targetCollisions = @()
foreach ($id in $targetIds) {
    $list = @()
    if ($owners.ContainsKey($id)) { $list = @($owners[$id]) }
    $targetOwners += [pscustomobject]@{ id = $id; owners = $list }
    if ($list.Count -ne 1 -or $list[0] -ne $target.name) {
        $targetCollisions += [pscustomobject]@{ id = $id; owners = $list }
    }
}

# Non-target fingerprint: names, Java states, geometry, and sorted state IDs.
$nonTarget = @($entries | Where-Object { $_.name -notmatch '^ce/world/.*chinese_cabbages' })
$fingerprints = @()
foreach ($e in $nonTarget) {
    $ids = @($e.server_states | ForEach-Object { [string]$_.id } | Sort-Object) -join ','
    $materials = @()
    if ($null -ne $e.materials) {
        $materials = @($e.materials.PSObject.Properties | ForEach-Object { "$($_.Name)=$($_.Value)" } | Sort-Object)
    }
    $fingerprints += ('{0}|{1}|{2}|{3}|{4}' -f $e.name, $e.java_state, $e.geometry, ($materials -join ';'), $ids)
}
$fingerprints = @($fingerprints | Sort-Object)
$joined = $fingerprints -join "`n"
$sha = [System.Security.Cryptography.SHA256]::Create()
try {
    $nonTargetHash = ([System.BitConverter]::ToString($sha.ComputeHash([System.Text.Encoding]::UTF8.GetBytes($joined)))).Replace('-', '').ToLowerInvariant()
} finally {
    $sha.Dispose()
}

$baseline = $null
if ((Test-Path -LiteralPath $baselinePath) -and -not $WriteBaseline) {
    $baseline = Get-Content -LiteralPath $baselinePath -Raw | ConvertFrom-Json
}

$baselineCreated = $false
if ($null -eq $baseline) {
    $baseline = [pscustomobject]@{
        schema = 'dsh.block-render-pilot.baseline/1'
        planFormat = $plan.format_version
        targetEntry = $target.name
        targetStateIds = @($targetIds)
        nonTargetHash = $nonTargetHash
        nonTargetEntryCount = $nonTarget.Count
        createdAt = (Get-Date).ToString('o')
    }
    $json = $baseline | ConvertTo-Json -Depth 8
    [System.IO.File]::WriteAllText($baselinePath, $json, (New-Object System.Text.UTF8Encoding($false)))
    $baselineCreated = $true
}

$baselineIds = @($baseline.targetStateIds | ForEach-Object { [int]$_ } | Sort-Object -Unique)
$targetIdsMatch = (($targetIds.Count -eq $baselineIds.Count) -and
    (@(Compare-Object -ReferenceObject $baselineIds -DifferenceObject $targetIds).Count -eq 0))
$nonTargetUnchanged = ($nonTargetHash -eq $baseline.nonTargetHash)
$planFormatSame = ([string]$plan.format_version -eq [string]$baseline.planFormat)
$entryNameSame = ($target.name -eq $baseline.targetEntry)
$mappingSafe = $targetIdsMatch -and $nonTargetUnchanged -and $planFormatSame -and $entryNameSame -and ($targetCollisions.Count -eq 0)

$result = [pscustomobject]@{
    check = 'mapping-safety'
    baselineCreated = $baselineCreated
    baselinePath = $baselinePath
    planFormat = $plan.format_version
    targetEntry = $target.name
    targetServerStates = $targetIds.Count
    targetCollisions = $targetCollisions
    targetStateIdsMatchBaseline = $targetIdsMatch
    nonTargetEntryCount = $nonTarget.Count
    nonTargetHash = $nonTargetHash
    nonTargetUnchanged = $nonTargetUnchanged
    planFormatSame = $planFormatSame
    entryNameSame = $entryNameSame
    mappingSafe = $mappingSafe
    verdict = if ($mappingSafe) { 'SAFE (for the observed plan)' } else { 'BLOCKED/CHANGED: mapping is not stable against the baseline' }
    observedAt = (Get-Date).ToString('o')
}

$json = $result | ConvertTo-Json -Depth 8
$path = Join-Path $outDir 'mapping-safety.json'
[System.IO.File]::WriteAllText($path, $json, (New-Object System.Text.UTF8Encoding($false)))
Write-Output $json