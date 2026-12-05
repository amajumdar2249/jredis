# jredis automated test suite runner
$ErrorActionPreference = "Stop"
$rootDir = Split-Path -Parent $PSScriptRoot
Set-Location $rootDir

Write-Host "=============================================" -ForegroundColor Cyan
Write-Host " 1. Running JUnit 5 Unit & Integration Tests " -ForegroundColor Cyan
Write-Host "=============================================" -ForegroundColor Cyan

& "$rootDir\gradlew.bat" test jar --no-daemon
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Write-Host "`n=============================================" -ForegroundColor Cyan
Write-Host " 2. Running Python E2E Integration Suite     " -ForegroundColor Cyan
Write-Host "=============================================" -ForegroundColor Cyan

& python "$rootDir\tests\integration_test.py"
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Write-Host "`n==> ALL TESTS COMPLETED SUCCESSFULLY!" -ForegroundColor Green
