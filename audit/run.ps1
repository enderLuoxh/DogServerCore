param([Parameter(Mandatory)][string]$Jar)
$ErrorActionPreference="Stop"
Set-Location "$PSScriptRoot\.."
$deps=(Get-Content gradle/dependencies/runtime-dependencies.json -Raw -Encoding UTF8 | ConvertFrom-Json).psobject.Properties.Name |Where-Object {$_ -notmatch 'runtime/versions/'}
$cp=(@('modules/plugin-runtime/src/matrixBoundary/resources',$Jar)+@($deps|Where-Object {$_ -match 'runtime/libraries/net/kyori/'})+@($deps)) -join ';'
& D:\Java\25\bin\javac.exe -proc:none -encoding UTF-8 -cp $cp -d audit/classes modules/plugin-runtime/src/test/java/cn/dogserver/core/MatrixBoundaryTest.java modules/platform-config/src/test/java/cn/dogserver/core/compat/HomeRulesDifferentialTest.java
if($LASTEXITCODE){throw 'compile'}
& D:\Java\25\bin\java.exe -Xverify:all -cp "audit/classes;$cp" cn.dogserver.core.MatrixBoundaryTest
if($LASTEXITCODE){throw 'audit failed'}

& D:\Java\25\bin\java.exe -Xverify:all -cp "audit/classes;$cp" cn.dogserver.core.compat.HomeRulesDifferentialTest
if($LASTEXITCODE){throw 'location test failed'}