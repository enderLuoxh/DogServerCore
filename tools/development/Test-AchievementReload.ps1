# Optional regression against the current assembled Core and a locally supplied
# LiteSignIn API JAR. No live server, data directory or production config.
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$LiteSignInJar,
    [string]$JavaHome = 'D:/Java/25'
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$lite = Get-Item -LiteralPath $LiteSignInJar
if ($lite.PSIsContainer) { throw 'Supply a LiteSignIn JAR file.' }
$java = Join-Path $JavaHome 'bin/java.exe'
if (!(Test-Path -LiteralPath $java -PathType Leaf)) { throw 'JDK 25 Java executable not found.' }

$version = [regex]::Match(
    (Get-Content -LiteralPath (Join-Path $root 'build.gradle') -Raw),
    "(?m)^\s*version\s*=\s*'([^']+)'"
)
if (!$version.Success) { throw 'Cannot determine Core version.' }
$artifact = Join-Path $root ("build-gradle/libs/DogServerCore-" + $version.Groups[1].Value + '.jar')
$lock = Get-Content -LiteralPath (Join-Path $root 'gradle/dependencies/target-runtime.json') -Raw | ConvertFrom-Json -AsHashtable
$dependencies = @($lock.Keys | ForEach-Object { Join-Path $root $_ })
$testClasses = Join-Path $root 'modules/plugin-runtime/build/classes/java/test'
$testResources = Join-Path $root 'modules/plugin-runtime/build/resources/test'

Push-Location -LiteralPath $root
try {
    if (!(Test-Path -LiteralPath $artifact -PathType Leaf)) { throw 'Current Core JAR missing; run gradlew.bat --offline check assemble first.' }
    if (!(Test-Path -LiteralPath (Join-Path $testClasses "cn/dogserver/core/modules/AchievementReloadTest.class") -PathType Leaf)) { throw "Test classes missing; run gradlew.bat --offline check assemble first." }
    $classpath = (@($testClasses, $testResources, $artifact, $lite.FullName) + $dependencies) -join ';'
    & $java '--sun-misc-unsafe-memory-access=allow' '--enable-native-access=ALL-UNNAMED' '-Dfile.encoding=UTF-8' -cp $classpath cn.dogserver.core.modules.AchievementReloadTest
    if ($LASTEXITCODE) { throw 'Achievement reload regression failed.' }
} finally {
    Pop-Location
}
