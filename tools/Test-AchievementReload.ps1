# Standalone regression. Reads only API jars from the local test installation.
# No Paper process, world data, deployed configuration or deployed Core jar is used.
param(
    [string]$ApiRoot = 'D:\project\PaperGeyserSurvival',
    [string]$JavaHome = 'D:\Java\25',
    [switch]$BuildCandidate
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$base = Join-Path $root 'build-gradle\cage-fix\DogServerCore-2.0.1-cagefix.jar'
if ((Get-FileHash -LiteralPath $base).Hash -ne '72B37BD8B2BFBD7E35593C0FFFC9FF35C1857AEC120B440C78A1BA43AE5A2748') {
    throw 'Expected the audited local cage-fix build.'
}
$work = Join-Path $env:LOCALAPPDATA ('Temp\dogcore-achievements-' + [guid]::NewGuid().ToString('N'))
$classes = Join-Path $work 'classes'
$tests = Join-Path $work 'tests'
New-Item -ItemType Directory -Path $work,$classes,$tests | Out-Null
$libs = @(Get-ChildItem -LiteralPath "$ApiRoot\libraries" -Recurse -File -Filter '*.jar' |
    Where-Object { $_.Name -notmatch 'paper-api' -or $_.Name -match '26\.3\.build\.273' } |
    ForEach-Object FullName)
$plugins = @(Get-ChildItem -LiteralPath "$ApiRoot\plugins" -File -Filter '*.jar' |
    Where-Object Name -Match 'Residence|Vault|floodgate|Geyser|LuckPerms|Placeholder|LiteSignIn' |
    ForEach-Object FullName)
$apis = ($libs + $plugins) -join ';'
$main = Join-Path $root 'modules\plugin-runtime\src\main\java\cn'
$test = Join-Path $root 'modules\plugin-runtime\src\test'
$fixture = Join-Path $root 'modules\stock-java-view\src\test'
$sources = @(
    "$main\dogserver\core\modules\DogAchievementModule.java"
    "$main\dogcoin\titles\DogTitles.java"
    "$main\dogserver\core\legacy\LegacyPluginAdapter.java"
    "$main\dogserver\core\legacy\LegacyDelegateModule.java"
)
$fixtures = @(
    "$test\java\cn\dogserver\core\modules\AchievementReloadTest.java"
    "$test\java\cn\dogserver\buyback\ItemStackIdentityRuntimeTest.java"
    "$fixture\java\org\heroluex\qRTP\SyntheticInternalAPIBridge.java"
)
Push-Location -LiteralPath $work
try {
    & "$JavaHome\bin\javac.exe" -proc:none -encoding UTF-8 -cp "$base;$apis" -d $classes @sources
    if ($LASTEXITCODE) { throw 'Production source compilation failed' }
    $runtime = "$classes;$base"
    if ($BuildCandidate) {
        # Replace just the compiled classes. Never edit the input jar in place.
        $candidate = Join-Path $work 'DogServerCore-2.0.1-achievement-fix.jar'
        [IO.File]::Copy($base, $candidate, $false)
        $entries = @(Get-ChildItem -LiteralPath $classes -Recurse -File -Filter '*.class' | ForEach-Object {
            '-C'
            $classes
            $_.FullName.Substring($classes.Length + 1).Replace('\','/')
        })
        & "$JavaHome\bin\jar.exe" --update --file $candidate @entries
        if ($LASTEXITCODE) { throw 'Candidate packaging failed' }
        $runtime = $candidate
    }
    & "$JavaHome\bin\javac.exe" -proc:none -encoding UTF-8 -cp "$runtime;$apis" -d $tests @fixtures
    if ($LASTEXITCODE) { throw 'Regression compilation failed' }
    $cp = "$tests;$test\resources;$fixture\resources;$runtime;$apis"
    & "$JavaHome\bin\java.exe" --sun-misc-unsafe-memory-access=allow --enable-native-access=ALL-UNNAMED "-Djava.io.tmpdir=$work" -cp $cp cn.dogserver.core.modules.AchievementReloadTest
    if ($LASTEXITCODE) { throw 'Command regression failed' }
    if ($BuildCandidate) {
        $out = Join-Path $root 'build-gradle\achievement-fix'
        [IO.Directory]::CreateDirectory($out) | Out-Null
        $target = Join-Path $out ([IO.Path]::GetFileName($candidate))
        [IO.File]::Copy($candidate, $target, $false)
        Get-FileHash -LiteralPath $target | Format-List Path,Hash
    }
} finally {
    Pop-Location
    Write-Output "Temporary test directory: $work"
}
