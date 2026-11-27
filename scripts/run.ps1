# jredis run script
param(
    [int]$Port = 6379,
    [string]$HostAddress = "127.0.0.1"
)

$ErrorActionPreference = "Stop"
$rootDir = Split-Path -Parent $PSScriptRoot
Set-Location $rootDir

$regJavaHome = [Environment]::GetEnvironmentVariable("JAVA_HOME", "User")
if (-not $regJavaHome) { $regJavaHome = [Environment]::GetEnvironmentVariable("JAVA_HOME", "Machine") }
$javaExe = "java"
if ($regJavaHome -and (Test-Path "$regJavaHome\bin\java.exe")) {
    $javaExe = "$regJavaHome\bin\java.exe"
}

Write-Host "==> Starting jredis server on $HostAddress`:$Port..." -ForegroundColor Cyan

if (Test-Path "$rootDir\build\libs\jredis.jar") {
    & $javaExe -XX:+UseCompactObjectHeaders -jar "$rootDir\build\libs\jredis.jar" -p $Port -h $HostAddress
} elseif (Test-Path "$rootDir\build\classes\java\main") {
    & $javaExe -XX:+UseCompactObjectHeaders -cp "$rootDir\build\classes\java\main" com.jredis.Main -p $Port -h $HostAddress
} else {
    Write-Host "Project not built yet. Building now..." -ForegroundColor Yellow
    & "$PSScriptRoot\build.ps1"
    & $javaExe -XX:+UseCompactObjectHeaders -cp "$rootDir\build\classes\java\main" com.jredis.Main -p $Port -h $HostAddress
}
