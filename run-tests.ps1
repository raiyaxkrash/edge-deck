$ErrorActionPreference = "Stop"
$proj = $PSScriptRoot
$tc = "c:\Projects\android-toolchain"
$jdk = if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME "bin\javac.exe"))) { $env:JAVA_HOME } else { Join-Path $tc "jdk" }
$testOut = Join-Path $proj "build\test_classes"

if (Test-Path $testOut) { Remove-Item -Recurse -Force $testOut }
New-Item -ItemType Directory -Force -Path $testOut | Out-Null

Write-Output ">>> 1. Compiling core classes & unit tests..."
& "$jdk\bin\javac.exe" --release 11 -encoding UTF-8 -d $testOut `
  (Join-Path $proj "src\com\digma\edgedeck\SafetyManager.java") `
  (Join-Path $proj "src\com\digma\edgedeck\FlightRecorder.java") `
  (Join-Path $proj "src\com\digma\edgedeck\MiniJson.java") `
  (Join-Path $proj "src\com\digma\edgedeck\ProfileEngine.java") `
  (Join-Path $proj "src\com\digma\edgedeck\AutomationEngine.java") `
  (Join-Path $proj "src\com\digma\edgedeck\StreamLab.java") `
  (Join-Path $proj "src\com\digma\edgedeck\BenchmarkLab.java") `
  (Join-Path $proj "src\com\digma\edgedeck\hal\HardwareAdapter.java") `
  (Join-Path $proj "src\com\digma\edgedeck\hal\DigmaProEdgeAdapter.java") `
  (Join-Path $proj "src\com\digma\edgedeck\hal\GenericAndroidReadOnlyAdapter.java") `
  (Join-Path $proj "src\com\digma\edgedeck\hal\MockDeviceAdapter.java") `
  (Join-Path $proj "src\com\digma\edgedeck\hal\AdapterRegistry.java") `
  (Join-Path $proj "src\com\digma\edgedeck\core\EdgeEventBus.java") `
  (Join-Path $proj "src\com\digma\edgedeck\core\EdgePlatform.java") `
  (Join-Path $proj "src\com\digma\edgedeck\link\EdgeLinkProtocol.java") `
  (Join-Path $proj "tests\SafetyManagerTest.java") `
  (Join-Path $proj "tests\FlightRecorderTest.java") `
  (Join-Path $proj "tests\SmartCockpitTest.java") `
  (Join-Path $proj "tests\StreamBenchmarkTest.java") `
  (Join-Path $proj "tests\ModularCoreHalTest.java") `
  (Join-Path $proj "tests\EdgeLinkProtocolTest.java")
if ($LASTEXITCODE -ne 0) { throw "Test compilation failed" }

Write-Output ">>> 2. Running Host JVM unit tests (SafetyManager + FlightRecorder + SmartCockpit + StreamBenchmark + ModularCoreHal + EdgeLink)..."
& "$jdk\bin\java.exe" -cp $testOut SafetyManagerTest
if ($LASTEXITCODE -ne 0) { throw "SafetyManagerTest failed" }
& "$jdk\bin\java.exe" -cp $testOut FlightRecorderTest
if ($LASTEXITCODE -ne 0) { throw "FlightRecorderTest failed" }
& "$jdk\bin\java.exe" -cp $testOut SmartCockpitTest
if ($LASTEXITCODE -ne 0) { throw "SmartCockpitTest failed" }
& "$jdk\bin\java.exe" -cp $testOut StreamBenchmarkTest
if ($LASTEXITCODE -ne 0) { throw "StreamBenchmarkTest failed" }
& "$jdk\bin\java.exe" -cp $testOut ModularCoreHalTest
if ($LASTEXITCODE -ne 0) { throw "ModularCoreHalTest failed" }
& "$jdk\bin\java.exe" -cp $testOut EdgeLinkProtocolTest
if ($LASTEXITCODE -ne 0) { throw "EdgeLinkProtocolTest failed" }

Write-Output ">>> 3. Verifying LF line endings on Android shell scripts..."
$shellFiles = @(
  "$proj\scripts\digma-ctrl",
  "$proj\scripts\charge-limit-loop.sh",
  "$proj\scripts\98-digma-charge-limit.sh",
  "$proj\scripts\99-digma-optimize.sh",
  "$proj\scripts\restore-system-apps.sh",
  "$proj\magisk-module\customize.sh",
  "$proj\magisk-module\service.sh",
  "$proj\magisk-module\uninstall.sh"
)
foreach ($f in $shellFiles) {
  $bytes = [System.IO.File]::ReadAllBytes($f)
  if ($bytes -contains 13) {
    throw "CRLF detected in $f"
  }
}

Write-Output ">>> 4. Verifying PowerShell AST syntax for Windows Companion..."
foreach ($psf in @("$proj\windows-companion\edge-link.ps1", "$proj\windows-companion\EdgeLinkCompanion.ps1")) {
  $tok = $null; $err = $null
  [void][System.Management.Automation.Language.Parser]::ParseFile($psf, [ref]$tok, [ref]$err)
  if ($err -and $err.Count -gt 0) {
    throw "PowerShell syntax error in ${psf}: $($err[0].Message)"
  }
}
Write-Output "ALL_TESTS_PASSED"
