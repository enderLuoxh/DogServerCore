param(
    [string]$Server = 'D:\project\PaperGeyserSurvival',
    [string]$JavaHome = 'D:\Java\25',
    [switch]$RunPaper
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$serverPath = [IO.Path]::GetFullPath($Server)
if ($serverPath.TrimEnd('\') -ne 'D:\project\PaperGeyserSurvival') { throw 'Use the one existing local test server only.' }
$out = Join-Path $root 'build-gradle\cage-fix'
$classes = Join-Path $out 'classes'
$testClasses = Join-Path $out 'test-classes'
$plugins = Join-Path $out 'plugins'
New-Item -ItemType Directory -Force $classes,$testClasses,$plugins | Out-Null
$baseline = Get-ChildItem -LiteralPath (Join-Path $serverPath 'plugins') -File | Where-Object Name -Match 'DogServerCore\.jar$' | Select-Object -First 1
if (-not $baseline) { throw 'Existing local Core not found.' }
$baselineHash = (Get-FileHash -LiteralPath $baseline.FullName -Algorithm SHA256).Hash
if ($baselineHash -ne 'E98AFD43C1BDEDAA555B10E6BBD276F0781187D4002B46DCF7C20878C94D02F5') { throw 'Core input differs from the audited production/local artifact.' }
$api = Get-ChildItem -LiteralPath (Join-Path $serverPath 'libraries\io\papermc\paper\paper-api') -Recurse -File -Filter '*273*.jar' | Select-Object -First 1
if (-not $api) { throw 'Audited Paper 26.3 build273 API not found.' }
$libraries = @(Get-ChildItem -LiteralPath (Join-Path $serverPath 'libraries') -Recurse -File -Filter '*.jar' | ForEach-Object FullName)
$pluginApis = @(Get-ChildItem -LiteralPath (Join-Path $serverPath 'plugins') -File -Filter '*.jar' | Where-Object Name -Match 'Residence|Vault' | ForEach-Object FullName)
$cp = (@($api.FullName,$baseline.FullName) + $libraries + $pluginApis) -join ';'
$sources = @(
    (Join-Path $root 'modules\plugin-runtime\src\main\java\cn\dogserver\core\modules\CreatureTransportModule.java'),
    (Join-Path $root 'modules\plugin-runtime\src\main\java\cn\dogserver\core\modules\CreatureTransportPersistentData.java')
)
& (Join-Path $JavaHome 'bin\javac.exe') -encoding UTF-8 -cp $cp -d $classes @sources
if ($LASTEXITCODE) { throw 'Production repair compilation failed.' }

# This narrowly scoped candidate keeps every unrelated entry byte-for-byte. It is
# not presented as a clean Gradle assemble, which requires the pinned local deps.
Add-Type -AssemblyName System.IO.Compression.FileSystem
$candidate = Join-Path $out 'DogServerCore-2.0.1-cagefix.jar'
if (Test-Path -LiteralPath $candidate) { Remove-Item -LiteralPath $candidate }
$inputZip = [IO.Compression.ZipFile]::OpenRead($baseline.FullName)
$outputZip = [IO.Compression.ZipFile]::Open($candidate, [IO.Compression.ZipArchiveMode]::Create)
try {
    $replace = @{}
    Get-ChildItem -LiteralPath $classes -Recurse -File -Filter '*.class' | ForEach-Object {
        $relative = $_.FullName.Substring($classes.Length + 1).Replace('\','/')
        $replace[$relative] = $_.FullName
    }
    foreach ($entry in $inputZip.Entries) {
        if ($replace.ContainsKey($entry.FullName)) { continue }
        $new = $outputZip.CreateEntry($entry.FullName, [IO.Compression.CompressionLevel]::Optimal)
        $new.LastWriteTime = $entry.LastWriteTime
        $source = $entry.Open(); $target = $new.Open()
        try { $source.CopyTo($target) } finally { $source.Dispose(); $target.Dispose() }
    }
    foreach ($name in ($replace.Keys | Sort-Object)) {
        $entry = $outputZip.CreateEntry($name, [IO.Compression.CompressionLevel]::Optimal)
        $entry.LastWriteTime = [DateTimeOffset]::new(2000,1,1,0,0,0,[TimeSpan]::Zero)
        $source = [IO.File]::OpenRead($replace[$name]); $target = $entry.Open()
        try { $source.CopyTo($target) } finally { $source.Dispose(); $target.Dispose() }
    }
} finally { $inputZip.Dispose(); $outputZip.Dispose() }
$hash = (Get-FileHash -LiteralPath $candidate -Algorithm SHA256).Hash
"CANDIDATE=$candidate"; "SHA256=$hash"
if (-not $RunPaper) { return }

$testSource = Join-Path $root 'modules\plugin-runtime\src\test\java\cn\dogserver\core\modules\CreatureTransportPaperRegression.java'
& (Join-Path $JavaHome 'bin\javac.exe') -encoding UTF-8 -cp ($candidate + ';' + $cp) -d $testClasses $testSource
if ($LASTEXITCODE) { throw 'Paper regression compilation failed.' }
[IO.File]::WriteAllText((Join-Path $testClasses 'plugin.yml'), "name: CageRegression`nversion: 1`nmain: cn.dogserver.core.modules.CreatureTransportPaperRegression`napi-version: '1.21'`ndepend: [DogServerCore]`n", [Text.UTF8Encoding]::new($false))
$testJar = Join-Path $plugins 'CageRegression.jar'
& (Join-Path $JavaHome 'bin\jar.exe') cf $testJar -C $testClasses .
if ($LASTEXITCODE) { throw 'Paper regression packaging failed.' }
$coreLink = Join-Path $plugins 'DogServerCore.jar'
if (Test-Path -LiteralPath $coreLink) { Remove-Item -LiteralPath $coreLink }
New-Item -ItemType HardLink -Path $coreLink -Target $candidate | Out-Null
$vault = Get-ChildItem -LiteralPath (Join-Path $serverPath 'plugins') -File -Filter '*Vault*.jar' | Select-Object -First 1
$vaultLink = Join-Path $plugins 'Vault.jar'
if (-not (Test-Path -LiteralPath $vaultLink)) { New-Item -ItemType HardLink -Path $vaultLink -Target $vault.FullName | Out-Null }

# A generated test-only Core config has no external connectors or automatic
# maintenance. The original local plugin configs and databases are not copied.
$ids = [Collections.Generic.HashSet[string]]::new()
Get-ChildItem -LiteralPath (Join-Path $root 'modules') -Recurse -File -Filter '*.java' | ForEach-Object {
    $text = [IO.File]::ReadAllText($_.FullName)
    foreach ($m in [regex]::Matches($text, '(?s)String\s+id\(\)\s*\{\s*return\s+"([^"]+)"')) { [void]$ids.Add($m.Groups[1].Value) }
}
$defaults = Get-Content -LiteralPath (Join-Path $root 'modules\plugin-resources\src\main\resources\config.yml')
$inModules = $false
foreach ($line in $defaults) {
    if ($line -eq 'modules:') { $inModules=$true; continue }
    if ($inModules -and $line -match '^\S') { break }
    if ($inModules -and $line -match '^  ([\w-]+):') { [void]$ids.Add($Matches[1]) }
}
$config = @('config-version: 4','locale: zh_CN','logging:','  quiet-startup-console: false','chunk-maintenance:','  enabled: false','  auto-delete: false','modules:')
foreach ($id in ($ids | Sort-Object)) { $config += "  ${id}: " + $(if ($id -eq 'creature-transport') {'true'} else {'false'}) }
$config += @('settings:','  gameplay:','    creature-transport:','      capture-worlds: [home_world]','      require-residence-on-release: false','      owner-only-release: true','      reject-plugin-entities: true','      allowed-entity-types: [CHICKEN, NAUTILUS, DOLPHIN, POLAR_BEAR]')
$data = Join-Path $plugins 'DogServerCore'
New-Item -ItemType Directory -Force $data | Out-Null
[IO.File]::WriteAllLines((Join-Path $data 'config.yml'), $config, [Text.UTF8Encoding]::new($false))
$resultFile = Join-Path $plugins 'CageRegression\result.txt'
if (Test-Path -LiteralPath $resultFile) { Remove-Item -LiteralPath $resultFile }
$stdout = Join-Path $out 'paper-stdout.log'; $stderr = Join-Path $out 'paper-stderr.log'
$process = Start-Process -FilePath (Join-Path $JavaHome 'bin\java.exe') -ArgumentList @('-Xms1G','-Xmx2G','-jar','paper.jar','--nogui','--plugins',$plugins) -WorkingDirectory $serverPath -WindowStyle Hidden -RedirectStandardOutput $stdout -RedirectStandardError $stderr -PassThru
"PAPER_PID=$($process.Id)"
if (-not $process.WaitForExit(120000)) { throw 'Paper regression did not stop within two minutes; inspect the local process before retrying.' }
Get-Content -LiteralPath $stdout | Select-String -Pattern 'CAGE_PAPER_REGRESSION|CageRegression|生物自定义数据' | ForEach-Object Line
if (-not (Test-Path -LiteralPath $resultFile) -or (Get-Content -LiteralPath $resultFile -Raw) -notmatch '^PASS') { throw 'Paper regression did not pass; inspect logs.' }
Get-Content -LiteralPath $resultFile
