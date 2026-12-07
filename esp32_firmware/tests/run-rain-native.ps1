param([string]$Zig = "zig")
$ErrorActionPreference = "Stop"
$firmwareRoot = Split-Path $PSScriptRoot -Parent
$sourceRoot = Join-Path $firmwareRoot "SmartPlantCare"
$testOutput = Join-Path $env:TEMP "SmartPlantCareNativeTests"
New-Item -ItemType Directory -Path $testOutput -Force | Out-Null
$testExecutable = Join-Path $testOutput "rain-event-tests.exe"
& $Zig c++ -std=c++17 -target x86_64-windows-gnu -I (Join-Path $PSScriptRoot "native") -I $sourceRoot `
    (Join-Path $PSScriptRoot "native/rain_event_test.cpp") `
    (Join-Path $sourceRoot "RainWeatherManager.cpp") `
    (Join-Path $sourceRoot "EventNotificationManager.cpp") -o $testExecutable
if ($LASTEXITCODE -ne 0) { throw "Rain event test compilation failed" }
& $testExecutable
if ($LASTEXITCODE -ne 0) { throw "Rain event test failed" }
