# jredis build script
$ErrorActionPreference = "Stop"
$rootDir = Split-Path -Parent $PSScriptRoot

Write-Host "==> Building jredis with Gradle..." -ForegroundColor Cyan
Set-Location $rootDir

function Get-JavacMajor([string]$exe) {
    try {
        $prevPref = $ErrorActionPreference
        $ErrorActionPreference = "Continue"
        $out = & $exe -version 2>&1 | Out-String
        $ErrorActionPreference = $prevPref
        if ($out -match 'javac\s+(\d+)') {
            return [int]$Matches[1]
        }
    } catch {}
    return 0
}

function Resolve-Javac25 {
    $candidates = @()
    if ($env:JAVA_HOME) { $candidates += "$env:JAVA_HOME\bin\javac.exe" }
    $userHome = [Environment]::GetEnvironmentVariable("JAVA_HOME", "User")
    if ($userHome) { $candidates += "$userHome\bin\javac.exe" }
    $machineHome = [Environment]::GetEnvironmentVariable("JAVA_HOME", "Machine")
    if ($machineHome) { $candidates += "$machineHome\bin\javac.exe" }
    $candidates += "javac"
    foreach ($base in @("C:\Program Files\Eclipse Adoptium", "C:\Program Files\Java")) {
        if (Test-Path $base) {
            Get-ChildItem $base -Directory -Filter "jdk-25*" -ErrorAction SilentlyContinue |
                Sort-Object Name -Descending |
                ForEach-Object { $candidates += "$($_.FullName)\bin\javac.exe" }
        }
    }
    foreach ($c in $candidates) {
        if ($c -eq "javac" -or (Test-Path $c)) {
            if ((Get-JavacMajor $c) -ge 25) { return $c }
        }
    }
    return "javac"
}

if (Test-Path "$rootDir\gradlew.bat") {
    & "$rootDir\gradlew.bat" assemble
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
} else {
    Write-Host "Compiling directly with javac (Java 25)..." -ForegroundColor Yellow
    $javacExe = Resolve-Javac25
    New-Item -ItemType Directory -Path "$rootDir\build\classes\java\main" -Force | Out-Null
    $sources = Get-ChildItem -Path "$rootDir\src\main\java" -Filter "*.java" -Recurse | Select-Object -ExpandProperty FullName
    & $javacExe -encoding UTF-8 -d "$rootDir\build\classes\java\main" $sources
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}

Write-Host "==> Build completed successfully!" -ForegroundColor Green
