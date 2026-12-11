#pragma once
#include <Preferences.h>
#include "Models.h"

// Commit mode and acknowledgment in one NVS value. Missing/corrupt records
// (including upgrades from firmware without persistence) boot Manual Only.
namespace AutoIrrigationSettings {
inline bool load(RuntimeConfig& cfg) {
  cfg.autoIrrigationEnabled = false;
  cfg.autoIrrigationRequestId[0] = '\0';
  Preferences prefs;
  if (!prefs.begin("spc_auto", true)) return false;
  const String record = prefs.getString("mode", "");
  prefs.end();
  if (record.length() < 2 || record.length() > 38 || record[1] != ':' ||
      (record[0] != '0' && record[0] != '1')) return false;
  cfg.autoIrrigationEnabled = record[0] == '1';
  snprintf(cfg.autoIrrigationRequestId, sizeof(cfg.autoIrrigationRequestId), "%s", record.c_str() + 2);
  return true;
}
inline bool save(const RuntimeConfig& cfg) {
  char record[40];
  snprintf(record, sizeof(record), "%c:%s", cfg.autoIrrigationEnabled ? '1' : '0', cfg.autoIrrigationRequestId);
  Preferences prefs;
  if (!prefs.begin("spc_auto", false)) return false;
  const bool saved = prefs.getString("mode", "") == record ||
                     prefs.putString("mode", record) == strlen(record);
  prefs.end();
  return saved;
}
}
