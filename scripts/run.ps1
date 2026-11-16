# jredis run script
param(
    [int]$Port = 6379,
    [string]$HostAddress = "0.0.0.0"
)

$ErrorActionPreference = "Stop"
$rootDir = Split-Path -Parent $PSScriptRoot
Set-Location $rootDir

Write-Host "==> Starting jredis server on $HostAddress`:$Port..." -ForegroundColor Cyan

if (Test-Path "$rootDir\build\libs\jredis-1.0.0.jar") {
    & java -jar "$rootDir\build\libs\jredis-1.0.0.jar" -p $Port -h $HostAddress
} elseif (Test-Path "$rootDir\build\classes\java\main") {
    & java -cp "$rootDir\build\classes\java\main" com.jredis.Main -p $Port -h $HostAddress
} else {
    Write-Host "Project not built yet. Building now..." -ForegroundColor Yellow
    & "$PSScriptRoot\build.ps1"
    & java -cp "$rootDir\build\classes\java\main" com.jredis.Main -p $Port -h $HostAddress
}
