param([string]$RepositoryRoot=(Split-Path $PSScriptRoot -Parent))
$ErrorActionPreference='Stop'
$verificationDir=Join-Path $RepositoryRoot 'validation'
New-Item -ItemType Directory -Force (Join-Path $verificationDir 'tmp')|Out-Null
$jars=Get-ChildItem (Join-Path $RepositoryRoot 'deps'),(Join-Path $RepositoryRoot 'runtime/libraries') -Recurse -Filter '*.jar'|ForEach-Object FullName
$classpath=(@((Join-Path $RepositoryRoot 'modules/plugin-runtime/build/classes/java/templateUiTest'),(Join-Path $RepositoryRoot 'modules/plugin-runtime/build/classes/java/test'),(Join-Path $RepositoryRoot 'modules/plugin-runtime/src/test/resources'),(Join-Path $RepositoryRoot 'build-gradle/libs/DogServerCore-2.0.1.jar'))+$jars)-join ';'
& 'D:\Java\25\bin\java.exe' ('-Djava.io.tmpdir='+(Join-Path $verificationDir 'tmp')) '-DverifyArtifact=true' '-Xverify:all' '-cp' $classpath 'review.TemplateSalesTest'
if($LASTEXITCODE -ne 0){throw 'Artifact template-sale acceptance failed'}