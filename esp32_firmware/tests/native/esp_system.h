#pragma once
using esp_reset_reason_t = int;
constexpr int ESP_RST_POWERON = 1;
extern esp_reset_reason_t testResetReason;
inline esp_reset_reason_t esp_reset_reason() { return testResetReason; }
