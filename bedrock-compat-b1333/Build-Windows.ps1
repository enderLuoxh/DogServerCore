[CmdletBinding()]
param(
  [Parameter(Mandatory)][string]$JdkBin,
  [Parameter(Mandatory)][string]$Geyser1318,
  [Parameter(Mandatory)][string]$Geyser1328,
  [Parameter(Mandatory)][string]$PapersDelightCompatBase,
  [Parameter(Mandatory)][string]$CraftEngineExtensionBase,
  [Parameter(Mandatory)][string]$LibrariesRoot,
  [Parameter(Mandatory)][string]$OutputDirectory
)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression.FileSystem
function Verify-Input([string]$Path, [string]$Sha) {
  $file = (Get-Item -LiteralPath $Path).FullName
  if ((Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash -ne $Sha) { throw "Unexpected input SHA-256: $file" }
  return $file
}
$Geyser1318 = Verify-Input $Geyser1318 '665869e0b9d0a039a2610f5173b80a6ce44e4e1cf7277d9e90e083729d3dc7f8'
$Geyser1328 = Verify-Input $Geyser1328 'f2fe091a36aec06c686ea4fcff5a988273022b45ea7b703e779b193e7bd4b3c3'
$PapersDelightCompatBase = Verify-Input $PapersDelightCompatBase 'ed0f3858d965072b9f4f4076fe4bfb9db59ae19ea4e15292645e13ae3b23c279'
$CraftEngineExtensionBase = Verify-Input $CraftEngineExtensionBase 'a22e5181d4105c0e7c24c4efe4ee33fce6d69cd20d3ecd62c8971e6b22e34eab'
$javac = (Get-Item -LiteralPath (Join-Path $JdkBin 'javac.exe')).FullName
$libraries = @(Get-ChildItem -LiteralPath $LibrariesRoot -Recurse -File -Filter '*.jar' | Sort-Object FullName -Descending | ForEach-Object FullName)
if ($libraries.Count -eq 0) { throw 'No local Paper libraries found' }
if (Test-Path -LiteralPath $OutputDirectory) { throw 'Output directory already exists; choose a new isolated directory' }
$OutputDirectory = (New-Item -ItemType Directory -Path $OutputDirectory).FullName
function Build-Patch($InputJar, $GeyserJar, $SourceFile, $ClassEntry, $Name) {
  $classes = (New-Item -ItemType Directory -Path (Join-Path $OutputDirectory ($SourceFile + '-classes'))).FullName
  $source = (Get-Item -LiteralPath (Join-Path $PSScriptRoot ('src/' + $SourceFile + '.java'))).FullName
  $argsFile = Join-Path $classes 'javac.args'
  $cp = (@($GeyserJar, $InputJar) + $libraries) -join [IO.Path]::PathSeparator
  $compile = @('-proc:none','-encoding','UTF-8','-cp',$cp,'-d',$classes,$source)
  [IO.File]::WriteAllLines($argsFile, @($compile | ForEach-Object { '"' + $_.Replace('\','/') + '"' }), [Text.UTF8Encoding]::new($false))
  & $javac "@$argsFile"
  if ($LASTEXITCODE -ne 0) { throw "Compilation failed: $SourceFile" }
  $classFile = (Get-Item -LiteralPath (Join-Path $classes $ClassEntry)).FullName
  $out = Join-Path $OutputDirectory $Name
  Copy-Item -LiteralPath $InputJar -Destination $out
  $zip = [IO.Compression.ZipFile]::Open($out, [IO.Compression.ZipArchiveMode]::Update)
  try {
    $entry = $zip.GetEntry($ClassEntry)
    if ($null -eq $entry) { throw "Missing class in base jar: $ClassEntry" }
    $date = $entry.LastWriteTime
    $attrs = $entry.ExternalAttributes
    $entry.Delete()
    $entry = [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $classFile, $ClassEntry, [IO.Compression.CompressionLevel]::Optimal)
    $entry.LastWriteTime = $date
    $entry.ExternalAttributes = $attrs
  } finally { $zip.Dispose() }
  Get-FileHash -LiteralPath $out -Algorithm SHA256
}
Build-Patch -InputJar $PapersDelightCompatBase -GeyserJar $Geyser1318 -SourceFile Cracks -ClassEntry 'dev/enderluoxh/pdcompat/Cracks.class' -Name 'PapersDelightCompat-1.0.0-local.jar'
Build-Patch -InputJar $CraftEngineExtensionBase -GeyserJar $Geyser1328 -SourceFile GeyserSoundMappings -ClassEntry 'net/momirealms/craftengine/bedrock/geyser/sound/GeyserSoundMappings.class' -Name 'craft-engine-geyser-extension-26.11-b1328.jar'

