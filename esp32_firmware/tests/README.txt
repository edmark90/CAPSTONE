Native irrigation regression tests (Windows)

Run from the repository root with a Windows Zig compiler installed:
  powershell -File esp32_firmware/tests/run-native.ps1 -Zig <path-to-zig.exe>

The test compiles the PRODUCTION IrrigationController.cpp, RelayController.cpp,
EventNotificationManager.cpp and CommandStream.cpp. Adapters replace clocks,
timer dispatch, NVS, GPIO hardware, sensors and HTTP transport only.
There are no additional production dependencies. Test binaries go to TEMP.

Scenarios cover 4/8/12-second activation-based durations, ordered reports,
duplicates, expired/legacy/old-boot commands, failed NVS persistence, loss of
connectivity before activation and during execution, reservoir/rain shutdown,
restarts before/during/after watering, cancellation, current-sensor reevaluation
in Auto Mode, consecutive cycles, Manual/Auto conflicts, an independently
triggered relay deadline during a fully stalled main loop, pressure-relief timing,
timer startup/rearm failure, reconnect session admission, distinct lifecycle events,
long-name event IDs and preserving completion reports during a request flood.
SSE tests split chunked HTTP at every boundary within an event.

These are deterministic simulations, not ESP32 electrical or real-network tests.
The adapters do not validate actual GPIO levels, sensor calibration, TLS heap
usage, Wi-Fi drivers, FreeRTOS scheduling or physical water flow.

Optimization verification
  powershell -File esp32_firmware/tests/run-json-native.ps1 -Zig <path-to-zig.exe>

The numeric JSON test uses the installed Arduino core's stdlib_noniso.c and the
project's ArduinoJson headers. It compares 20,058 outputs with the original
String formatting path, including sensor/coordinate ranges, averaging,
rounding boundaries, nonfinite values and double extremes.

Set SPC_NATIVE_TRACE=1 when running run-native.ps1 to emit deterministic GPIO
edges and production diagnostics. An optional -FirmwareSourceRoot allows the
same harness to run a saved pre-optimization source tree. The baseline and
optimized traces for this change have identical SHA-256 hashes; see
optimization_report.json and optimization_*.log beside this file.

Rain notification event verification
  powershell -File esp32_firmware/tests/run-rain-native.ps1 -Zig <path-to-zig.exe>

Compiles the production RainWeatherManager and EventNotificationManager against
native GPIO/NVS adapters. Checks the 3s splash debounce, no repeat while wet,
forecast-first and wet-first confirmed suspension, unavailable-weather fallback,
5-minute dry recovery, persisted reboot protection and Indoor mode behavior.
These tests do not exercise actual sensors, Wi-Fi, Firebase or FCM delivery.
