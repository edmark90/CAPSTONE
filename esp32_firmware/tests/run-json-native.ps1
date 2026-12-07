param([string]$Zig = "zig")
$ErrorActionPreference = "Stop"
$firmwareRoot = Split-Path $PSScriptRoot -Parent
$coreRoot = Join-Path $env:USERPROFILE '.platformio/packages/framework-arduinoespressif32/cores/esp32'
$jsonRoot = Join-Path $firmwareRoot '.pio/libdeps/esp32dev/ArduinoJson/src'
$testOutput = Join-Path $env:TEMP 'SmartPlantCareNativeTests'
New-Item -ItemType Directory -Path $testOutput -Force | Out-Null
$testExecutable = Join-Path $testOutput 'json-number-tests.exe'
& $Zig c++ -x c++ -std=c++17 -target x86_64-windows-gnu `
    -I (Join-Path $PSScriptRoot 'native') -I (Join-Path $firmwareRoot 'SmartPlantCare') `
    -I $jsonRoot -I $coreRoot `
    (Join-Path $PSScriptRoot 'native/json_number_test.cpp') `
    (Join-Path $coreRoot 'stdlib_noniso.c') -o $testExecutable
if ($LASTEXITCODE -ne 0) { throw 'Numeric JSON test compilation failed' }
& $testExecutable
if ($LASTEXITCODE -ne 0) { throw 'Numeric JSON equivalence test failed' }
