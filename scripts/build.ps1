# jredis build script
$ErrorActionPreference = "Stop"
$rootDir = Split-Path -Parent $PSScriptRoot

Write-Host "==> Building jredis with Gradle..." -ForegroundColor Cyan
Set-Location $rootDir

if (Test-Path "$rootDir\gradlew.bat") {
    & "$rootDir\gradlew.bat" assemble
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
} else {
    Write-Host "Compiling directly with javac..." -ForegroundColor Yellow
    New-Item -ItemType Directory -Path "$rootDir\build\classes\java\main" -Force | Out-Null
    $sources = Get-ChildItem -Path "$rootDir\src\main\java" -Filter "*.java" -Recurse | Select-Object -ExpandProperty FullName
    & javac -d "$rootDir\build\classes\java\main" $sources
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}

Write-Host "==> Build completed successfully!" -ForegroundColor Green
