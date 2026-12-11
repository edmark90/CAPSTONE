#pragma once
/**
 * @file Config.h
 * @brief Default timing cadences, safety thresholds, and hardware polarity configuration.
 *
 * IMPORTANT HARDWARE SAFETY NOTICE:
 * - Set ENABLE_PHYSICAL_LOAD_OUTPUTS = false during initial bench upload and sensor verification
 *   so the firmware NEVER energizes the physical relay coils until COM/NO wiring and active
 *   polarity have been verified with a multimeter and disconnected loads.
 * - Once relay COM/NO wiring and active polarity are physically verified, set
 *   ENABLE_PHYSICAL_LOAD_OUTPUTS = true (or enable via authenticated config after self-test).
 */

#include <stddef.h>
#include <stdint.h>

namespace Config {

// ─── Firmware Metadata ───────────────────────────────────────────────────────
constexpr const char* FIRMWARE_VERSION  = "3.2.0-rtos";
constexpr const char* HARDWARE_REVISION = "ESP32-WROOM32-V3.1-I2C";
constexpr const char* MODEL_NAME        = "SmartPlantCare-3Zone";

// ─── PHYSICAL RELAY OUTPUT GATE ─────────────────────────────────────────────
// Enabled by default so manual & automatic irrigation energize the 4-channel relay board.
// Can still be toggled OFF anytime in App Device Settings or via Serial CLI `disableloads`.
constexpr bool ENABLE_PHYSICAL_LOAD_OUTPUTS = true;

// ─── Hardware Electrical Polarity (VERIFY ON BENCH BEFORE ENABLING LOADS) ────
// Most 4-channel optocoupled 5V relay boards are active-LOW (IN = LOW energizes coil).
constexpr bool RELAY_ACTIVE_LOW        = true;
// Default LM393 rain comparator polarity (configurable at runtime via RuntimeConfig::rainWetIsLow).
constexpr bool RAIN_WET_IS_LOW         = true;
// ─── Buzzer Configuration (GPIO18 ONLY — DO NOT wire buzzer directly to V5!) ─
constexpr bool BUZZER_IS_PASSIVE       = false;
constexpr int  BUZZER_ACTIVE_HIGH      = 1;
constexpr uint32_t BUZZER_PASSIVE_FREQ = 2400;  // Hz when BUZZER_IS_PASSIVE == true

// ─── I2C LCD Configuration (Supports BOTH 16x2 and 20x4 via C++ `if constexpr`)
// Confirmed physical hardware: 16x2 I2C LCD on SDA=GPIO21, SCL=GPIO22.
// Change to LCD_COLS = 20 and LCD_ROWS = 4 if using a 20x4 I2C LCD module.
constexpr uint8_t  LCD_I2C_ADDR_AUTO   = 0x00;
constexpr uint8_t  LCD_COLS            = 16;
constexpr uint8_t  LCD_ROWS            = 2;
constexpr uint32_t I2C_CLOCK_HZ        = 100000;  // Standard 100 kHz for stable long-run I2C

// ─── Cooperative Real-Time Scheduler Cadences (Core 1 — Zero Network Blocking)
constexpr uint32_t INTERVAL_SAFETY_MS       = 25;     // 25 ms emergency/actuator check
constexpr uint32_t INTERVAL_IRRIGATION_MS   = 50;     // 50 ms irrigation state machine
constexpr uint32_t INTERVAL_BUZZER_MS       = 15;     // 15 ms nonblocking buzzer slices
constexpr uint32_t INTERVAL_RAIN_MS         = 200;    // 200 ms rain DO sampling & debounce
constexpr uint32_t INTERVAL_DHT_MS          = 2500;   // 2.5 s DHT22 sampling (>=2s spec)
constexpr uint32_t INTERVAL_SOIL_MS         = 3000;   // 3.0 s 3-zone ADC1 soil sampling
constexpr uint32_t INTERVAL_RESERVOIR_MS    = 2500;   // 2.5 s ultrasonic air-gap sampling
constexpr uint32_t INTERVAL_LDR_MS          = 5000;   // 5.0 s LDR ADC1 brightness sampling
constexpr uint32_t INTERVAL_LCD_REFRESH_MS  = 500;    // 500 ms flicker-free LCD row diff refresh
constexpr uint32_t INTERVAL_LCD_PAGE_MS     = 3500;   // 3.5 s calm LCD normal monitoring rotation

// ─── Background Cloud Worker Cadences (Core 0 — Isolated from Irrigation) ────
constexpr uint32_t INTERVAL_TELEMETRY_MS            = 3000;   // 3.0 s Firebase telemetry snapshot
constexpr uint32_t INTERVAL_COMMAND_POLL_MS         = 2000;   // 2.0 s responsive manual/emergency poll
constexpr uint32_t INTERVAL_CONFIG_POLL_MS          = 5000;   // Settings are checked even while watering
constexpr uint32_t INTERVAL_META_POLL_MS            = 12000;  // 12.0 s Firebase /meta sync
constexpr uint32_t INTERVAL_WEATHER_POLL_MS         = 60000;  // 60.0 s Firebase /weather sync
constexpr uint32_t INTERVAL_DIAGNOSTICS_MS          = 60000;  // 60.0 s heap/uptime diagnostics log
constexpr uint32_t WIFI_PROVISION_VERIFY_TIMEOUT_MS = 35000;

// ─── Rain Sensor & Weather State Machine Defaults ────────────────────────────
// User-configurable via /config/rainThresholdPct (default 60%, never hardcoded in logic).
constexpr int      DEFAULT_RAIN_PROB_THRESHOLD_PCT = 60;
constexpr uint32_t DEFAULT_RAIN_WET_CONFIRM_MS     = 30000;   // 30 s sustained wet to confirm rain
constexpr uint32_t DEFAULT_RAIN_SPLASH_CONFIRM_MS  = 3000;    // 3 s debounce before splash warning
constexpr uint32_t DEFAULT_RAIN_DRY_RECOVER_MS     = 300000;  // 5 minutes (300 s) continuous dry recovery
constexpr uint32_t DEFAULT_WEATHER_MAX_AGE_MS      = 3600000; // 60 min weather freshness TTL
// Scenario E: When weather is unavailable/stale, allow safe local auto-irrigation while rain sensor
// is dry, and conservatively suspend when sustained physical wetness is confirmed.
constexpr bool     BLOCK_OUTDOOR_AUTO_ON_STALE_WEATHER = false;
constexpr bool     BLOCK_OUTDOOR_AUTO_ON_RAIN_FAULT    = true;

// ─── 7-Inch Water Reservoir Calibration, Hysteresis & Reminder Defaults ──────
// Hardware geometry: top-mounted HC-SR04 facing downward into ~7.0-inch tank.
// - Full (1.0 in air gap) = ~6.0 in water depth (100%)
// - Empty (7.0 in air gap) = 0.0 in usable water (0%)
// - HC-SR04 physical acoustic dead zone is ~2.0 cm (~0.78 in); < 0.75 in is invalid echo/splash.
constexpr float    DEFAULT_RESERVOIR_FULL_GAP_IN       = 1.0f;
constexpr float    DEFAULT_RESERVOIR_EMPTY_GAP_IN      = 7.0f;
constexpr float    DEFAULT_RESERVOIR_MIN_VALID_IN      = 0.75f;  // Acoustic dead-zone floor
constexpr float    DEFAULT_RESERVOIR_MAX_VALID_IN      = 12.0f;  // Plausible tank mount ceiling
constexpr float    DEFAULT_RESERVOIR_LOW_PCT           = 20.0f;  // <= 20% (~1.2 in water): low warning
constexpr float    DEFAULT_RESERVOIR_CRITICAL_PCT      = 10.0f;  // <= 10% (~0.6 in water): unsafe pump cutoff
constexpr float    DEFAULT_RESERVOIR_EMPTY_PCT         = 5.0f;   // <= 5% (~0.3 in floor): confirmed empty
constexpr float    DEFAULT_RESERVOIR_RECOVER_PCT       = 30.0f;  // >= 30% (~1.8 in water): safe refill hysteresis
constexpr uint32_t RESERVOIR_LOW_CONFIRM_MS            = 10000;  // 10 s sustained low before warning
constexpr uint32_t RESERVOIR_MAX_VALID_AGE_MS          = 12000;  // Max age (12 s) of last valid reading to start/continue
constexpr uint8_t  RESERVOIR_FAULT_CONFIRM_SAMPLES     = 3;      // 3 consecutive invalid cycles (~7.5 s) -> SENSOR_FAULT
constexpr uint8_t  RESERVOIR_EMPTY_CONFIRM_SAMPLES     = 2;      // 2 consecutive valid readings <= cutoff -> EMPTY
constexpr uint8_t  RESERVOIR_REFILL_CONFIRM_SAMPLES    = 3;      // 3 consecutive valid readings >= 30% -> REFILL_CONFIRMED
constexpr uint32_t RESERVOIR_REFILL_BANNER_MS          = 12000;  // Hold REFILL_CONFIRMED display state for 12 s
constexpr uint32_t RESERVOIR_FIRST_REMINDER_MS         = 3600000UL;   // 60 minutes first empty reminder
constexpr uint32_t RESERVOIR_REPEAT_REMINDER_MS        = 10800000UL;  // 180 minutes subsequent empty reminders
constexpr uint32_t ULTRASONIC_ECHO_TIMEOUT_US          = 4000;   // 4 ms (~27 in max, >2x 12 in cap) bounded pulseIn
constexpr uint32_t INTERVAL_RESERVOIR_PING_MS          = 100;    // >=100 ms acoustic settle between HC-SR04 pings

// ─── Soil Moisture Default Calibration & Per-Crop Thresholds ─────────────────
constexpr int      DEFAULT_SOIL_DRY_RAW              = 3250;
constexpr int      DEFAULT_SOIL_WET_RAW              = 1350;
constexpr int      SOIL_ADC_MIN_PLAUSIBLE            = 150;   // Short-to-GND fault threshold
constexpr int      SOIL_ADC_MAX_PLAUSIBLE            = 4020;  // Open-wire / rail fault threshold
constexpr float    SOIL_MAX_STEP_DELTA_PCT           = 35.0f; // Single-sample ground-bounce/spike guard
constexpr uint8_t  SOIL_STOP_CONFIRM_SAMPLES         = 2;     // Consecutive samples >= stopPct before early auto stop

constexpr float    DEFAULT_TOMATO_START_PCT          = 35.0f;
constexpr float    DEFAULT_TOMATO_STOP_PCT           = 55.0f;
constexpr float    DEFAULT_CHILI_START_PCT           = 32.0f;
constexpr float    DEFAULT_CHILI_STOP_PCT            = 52.0f;
constexpr float    DEFAULT_EGGPLANT_START_PCT        = 38.0f;
constexpr float    DEFAULT_EGGPLANT_STOP_PCT         = 58.0f;

// ─── Irrigation Valve, Pump, Pulse & Cooldown Timings (Strictly Milliseconds)
// Evaluated for ~1.2-2.0 L/min 5V pump + 6mm drip tubing + potted vegetable root zones,
// and 100% aligned with Firebase RTDB .validate rule (1000 ms <= durationMs <= 15000 ms).
constexpr uint32_t VALVE_OPEN_SETTLE_MS              = 1000;   // Valve ON -> 1000 ms (1s) lead -> Pump ON
constexpr uint32_t PUMP_STOP_SETTLE_MS               = 250;    // Pump OFF -> 250 ms pressure relief -> Valve OFF
constexpr uint32_t PUMP_RUNTIME_GRACE_MS             = 250;    // Independent safety-loop deadline margin
constexpr uint32_t MIN_VALID_PULSE_MS                = 1000;   // Minimum valid watering pulse (1.0 s)
constexpr uint32_t DEFAULT_WATER_PULSE_MS            = 4000;   // Default supervised pulse (4.0 s = 4000 ms)
constexpr uint32_t DEFAULT_MAX_ZONE_PUMP_ON_MS       = 15000;  // Max configurable pulse/session runtime (15.0 s)
constexpr uint32_t GLOBAL_HARD_MAX_PUMP_ON_MS        = 30000;  // Absolute hardware safety ceiling (30.0 s)
constexpr uint32_t DEFAULT_SOAK_SETTLE_MS            = 25000;  // 25 s soak settle before re-evaluating soil
constexpr uint32_t DEFAULT_ZONE_COOLDOWN_MS          = 180000; // 3 min minimum between auto cycles on same zone

// ─── Environmental (DHT22 & LDR) Defaults ────────────────────────────────────
constexpr float    DEFAULT_TEMP_HIGH_C               = 35.0f;
constexpr float    DEFAULT_TEMP_HIGH_REARM_C         = 33.0f;
constexpr float    DEFAULT_TEMP_LOW_C                = 12.0f;
constexpr float    DEFAULT_TEMP_LOW_REARM_C          = 14.0f;
constexpr bool     DEFAULT_ENABLE_TEMP_LOW_ALERT     = false;

constexpr float    DEFAULT_HUM_LOW_RH                = 40.0f;
constexpr float    DEFAULT_HUM_LOW_REARM_RH          = 45.0f;
constexpr float    DEFAULT_HUM_HIGH_RH               = 88.0f;
constexpr float    DEFAULT_HUM_HIGH_REARM_RH         = 82.0f;
constexpr bool     DEFAULT_ENABLE_HUM_HIGH_ALERT     = false;

constexpr int      DEFAULT_LDR_DARK_RAW              = 250;
constexpr int      DEFAULT_LDR_BRIGHT_RAW            = 3600;
constexpr int      LDR_ADC_MIN_PLAUSIBLE             = 10;
constexpr int      LDR_ADC_MAX_PLAUSIBLE             = 4085;
constexpr float    DEFAULT_LIGHT_HIGH_PCT            = 85.0f;
constexpr float    DEFAULT_LIGHT_HIGH_REARM_PCT      = 78.0f;
constexpr float    DEFAULT_LIGHT_LOW_PCT             = 20.0f;
constexpr float    DEFAULT_LIGHT_LOW_REARM_PCT       = 28.0f;

constexpr uint32_t ENV_ALERT_CONFIRM_MS              = 30000;  // 30 s sustained before alert

// ─── Buzzer Pattern Timings ──────────────────────────────────────────────────
constexpr uint16_t BEEP_SHORT_ON_MS                  = 150;
constexpr uint16_t BEEP_SHORT_GAP_MS                 = 200;
constexpr uint16_t BEEP_BOOT_ON_MS                   = 150;

// ─── Bounded Queues & Network Backoff ────────────────────────────────────────
constexpr size_t   EVENT_QUEUE_CAPACITY              = 16;
constexpr size_t   IRRIGATION_HISTORY_QUEUE_CAPACITY = 16;
constexpr size_t   PROCESSED_CMD_RING_SIZE           = 12;
constexpr size_t   CMD_REPORT_QUEUE_CAPACITY         = 24;
constexpr size_t   INBOUND_CMD_QUEUE_CAPACITY        = 6;
constexpr uint32_t WIFI_RECONNECT_MIN_MS             = 5000;
constexpr uint32_t WIFI_RECONNECT_MAX_MS             = 60000;
constexpr uint32_t HTTP_TIMEOUT_MS                   = 3500;
constexpr uint32_t HTTP_AUTH_TIMEOUT_MS              = 7500;   // Generous cold TLS timeout for Firebase Auth
constexpr uint32_t HTTP_ACTIVE_WATERING_TIMEOUT_MS   = 2500;
constexpr uint32_t TLS_HANDSHAKE_TIMEOUT_SEC         = 5;
constexpr uint32_t TLS_AUTH_HANDSHAKE_TIMEOUT_SEC    = 8;

// ─── 7-Day Minute & Hourly Historical Monitoring & Retention (Asia/Manila PHT, UTC+8) ─
constexpr uint8_t  HISTORY_RETENTION_DAYS            = 7;
constexpr uint8_t  HISTORY_MAX_SEGMENTS_PER_HOUR     = 4;
constexpr uint32_t INTERVAL_HISTORY_SERVICE_MS       = 4000;
constexpr uint32_t INTERVAL_HISTORY_FLUSH_MS         = 60000;
constexpr uint32_t HISTORY_INTRA_HOUR_GAP_MS         = 300000;
constexpr int32_t  PHILIPPINES_UTC_OFFSET_SEC        = 8 * 3600;

}  // namespace Config
