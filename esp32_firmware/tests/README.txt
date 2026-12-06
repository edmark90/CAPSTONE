Native irrigation regression tests (Windows)

Run from the repository root with a Windows Zig compiler installed:
  powershell -File esp32_firmware/tests/run-native.ps1 -Zig <path-to-zig.exe>

The test compiles the PRODUCTION IrrigationController.cpp and CommandStream.cpp.
Adapters replace clocks, NVS, relay hardware, sensors and HTTP transport only.
There are no additional production dependencies. Test binaries go to TEMP.

Scenarios cover 4/8/12-second activation-based durations, ordered reports,
duplicates, expired/legacy/old-boot commands, failed NVS persistence, loss of
connectivity before activation and during execution, reservoir/rain shutdown,
restarts before/during/after watering, cancellation, current-sensor reevaluation
in Auto Mode, consecutive cycles, Manual/Auto conflicts, an independently
triggered runtime safety deadline, and preserving completion reports during a
request flood. SSE tests split chunked HTTP at every boundary within an event.

These are deterministic simulations, not ESP32 electrical or real-network tests.
The adapters do not validate actual GPIO levels, sensor calibration, TLS heap
usage, Wi-Fi drivers, FreeRTOS scheduling or physical water flow.
