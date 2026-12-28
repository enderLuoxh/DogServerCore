$ErrorActionPreference='Stop'
Set-Location "$PSScriptRoot\.."
$env:JAVA_HOME='D:\Java\25'
.\gradlew.bat --offline --no-daemon --max-workers=1 --console=plain assemble verifyStage1Boundary :plugin-runtime:matrixBoundaryRegression :pure-support:compileTestJava :platform-config:compileTestJava
if ($LASTEXITCODE){throw 'build failed'}
& .\audit\run.ps1 -Jar (Get-Item build-gradle/libs/*Matrix8Only-803-R3-TEST.jar).FullName