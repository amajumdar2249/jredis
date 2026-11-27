# jredis run script
param(
    [int]$Port = 6379,
    [string]$HostAddress = "127.0.0.1",
    [Parameter(ValueFromRemainingArguments = $true)]
    [string[]]$ExtraArgs
)

$ErrorActionPreference = "Stop"
$rootDir = Split-Path -Parent $PSScriptRoot
Set-Location $rootDir

function Get-JavaMajor([string]$exe) {
    try {
        $prevPref = $ErrorActionPreference
        $ErrorActionPreference = "Continue"
        $out = & $exe -version 2>&1 | Out-String
        $ErrorActionPreference = $prevPref
        if ($out -match 'version "(\d+)') {
            return [int]$Matches[1]
        }
    } catch {}
    return 0
}

function Resolve-Java25 {
    $candidates = @()
    if ($env:JAVA_HOME) { $candidates += "$env:JAVA_HOME\bin\java.exe" }
    $userHome = [Environment]::GetEnvironmentVariable("JAVA_HOME", "User")
    if ($userHome) { $candidates += "$userHome\bin\java.exe" }
    $machineHome = [Environment]::GetEnvironmentVariable("JAVA_HOME", "Machine")
    if ($machineHome) { $candidates += "$machineHome\bin\java.exe" }
    $candidates += "java"
    foreach ($base in @("C:\Program Files\Eclipse Adoptium", "C:\Program Files\Java")) {
        if (Test-Path $base) {
            Get-ChildItem $base -Directory -Filter "jdk-25*" -ErrorAction SilentlyContinue |
                Sort-Object Name -Descending |
                ForEach-Object { $candidates += "$($_.FullName)\bin\java.exe" }
        }
    }
    foreach ($c in $candidates) {
        if ($c -eq "java" -or (Test-Path $c)) {
            if ((Get-JavaMajor $c) -ge 25) { return $c }
        }
    }
    return "java"
}

$javaExe = Resolve-Java25

Write-Host "==> Starting jredis server on $HostAddress`:$Port..." -ForegroundColor Cyan

if (Test-Path "$rootDir\build\libs\jredis.jar") {
    & $javaExe -XX:+UseCompactObjectHeaders -jar "$rootDir\build\libs\jredis.jar" -p $Port -h $HostAddress @ExtraArgs
    exit $LASTEXITCODE
} elseif (Test-Path "$rootDir\build\classes\java\main") {
    & $javaExe -XX:+UseCompactObjectHeaders -cp "$rootDir\build\classes\java\main" com.jredis.Main -p $Port -h $HostAddress @ExtraArgs
    exit $LASTEXITCODE
} else {
    Write-Host "Project not built yet. Building now..." -ForegroundColor Yellow
    & "$PSScriptRoot\build.ps1"
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    if (Test-Path "$rootDir\build\libs\jredis.jar") {
        & $javaExe -XX:+UseCompactObjectHeaders -jar "$rootDir\build\libs\jredis.jar" -p $Port -h $HostAddress @ExtraArgs
    } else {
        & $javaExe -XX:+UseCompactObjectHeaders -cp "$rootDir\build\classes\java\main" com.jredis.Main -p $Port -h $HostAddress @ExtraArgs
    }
    exit $LASTEXITCODE
}
