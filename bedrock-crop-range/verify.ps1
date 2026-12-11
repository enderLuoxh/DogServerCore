$ErrorActionPreference = 'Stop'

# Local-only verification. It reads the installed server jars (read-only) and
# writes only inside this candidate directory. It never starts a Minecraft
# server and never writes to D:\project\PaperGeyserSurvival.

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $root

$javaHome = 'D:\Java\25'
$javac = Join-Path $javaHome 'bin\javac.exe'
$java = Join-Path $javaHome 'bin\java.exe'
$jarTool = Join-Path $javaHome 'bin\jar.exe'

$paperApi = 'D:/project/PaperGeyserSurvival/libraries/io/papermc/paper/paper-api/26.3.build.273-stable/paper-api-26.3.build.273-stable.jar'
# Resolve the CraftEngine jar by an ASCII-only filter. Keeping non-ASCII text
# out of this script matters: Windows PowerShell 5.1 reads BOM-less UTF-8 .ps1
# files as ANSI, which would corrupt a hard-coded Chinese path.
$ce = (Get-ChildItem 'D:\project\PaperGeyserSurvival\plugins' -Filter '*craft-engine-paper-plugin-26.11-pdcompat.jar' |
       Select-Object -First 1).FullName
if (-not $ce) { throw 'CraftEngine jar not found' }
$proxy = 'D:/project/PaperGeyserSurvival/plugins/CraftEngine/libs/net/momirealms/craft-engine-bukkit-proxy/20261128_0210/craft-engine-bukkit-proxy-20261128_0210.jar'
$libs = (Get-ChildItem 'D:\project\PaperGeyserSurvival\libraries' -Recurse -Filter '*.jar' |
        ForEach-Object { $_.FullName.Replace('\', '/') }) -join ';'
$classpath = @($paperApi, $ce, $proxy, $libs) -join ';'

if (Test-Path 'out/classes') { Remove-Item -LiteralPath 'out/classes' -Recurse -Force }
if (Test-Path 'out/test') { Remove-Item -LiteralPath 'out/test' -Recurse -Force }
New-Item -ItemType Directory -Force -Path 'out/classes', 'out/test' | Out-Null

$sources = (Get-ChildItem 'src\main\java' -Recurse -Filter '*.java').FullName
& $javac -encoding UTF-8 -d 'out/classes' -classpath $classpath $sources
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

$tests = (Get-ChildItem 'test' -Recurse -Filter '*.java').FullName
& $javac -encoding UTF-8 -d 'out/test' -classpath ("$classpath;out/classes") $tests
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

& $java -cp ("out/classes;out/test;$classpath") dev.dsh.bedrockcropview.LogicTest
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

$target = 'out/BedrockCropViewRange-0.1.0.jar'
if (Test-Path $target) { Remove-Item -LiteralPath $target -Force }
& $jarTool --create --file $target -C 'out/classes' . -C 'candidate' 'paper-plugin.yml' -C 'candidate' 'config.yml'
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Write-Host "Built $target"