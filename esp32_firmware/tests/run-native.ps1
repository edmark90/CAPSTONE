param([string]$Zig = "zig", [string]$FirmwareSourceRoot = "")
$ErrorActionPreference = "Stop"
$firmwareRoot = Split-Path $PSScriptRoot -Parent
$sourceRoot = if ($FirmwareSourceRoot) { $FirmwareSourceRoot } else { Join-Path $firmwareRoot "SmartPlantCare" }
$adapters = Join-Path $PSScriptRoot "native"
$testOutput = Join-Path $env:TEMP "SmartPlantCareNativeTests"
New-Item -ItemType Directory -Path $testOutput -Force | Out-Null
$testExecutable = Join-Path $testOutput "irrigation-tests.exe"
& $Zig c++ -std=c++17 -target x86_64-windows-gnu -I $adapters -I $sourceRoot `
    (Join-Path $adapters "irrigation_test.cpp") `
    (Join-Path $sourceRoot "IrrigationController.cpp") `
    (Join-Path $sourceRoot "RelayController.cpp") `
    (Join-Path $sourceRoot "EventNotificationManager.cpp") `
    (Join-Path $sourceRoot "CommandStream.cpp") -o $testExecutable
if ($LASTEXITCODE -ne 0) { throw "Native test compilation failed" }
& $testExecutable
if ($LASTEXITCODE -ne 0) { throw "Native irrigation test failed" }
