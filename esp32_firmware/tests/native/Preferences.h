#pragma once
#include "Arduino.h"
#include <map>
inline std::map<std::string, String> testNvs;
inline bool testNvsWritable = true;
class Preferences {
 public:
  bool begin(const char*, bool readOnly) { return readOnly || testNvsWritable; }
  void end() {}
  uint8_t getUChar(const char* key, uint8_t fallback) { return testNvs.count(key) ? std::stoi(testNvs[key]) : fallback; }
  bool getBool(const char* key, bool fallback) { return testNvs.count(key) ? testNvs[key] == "1" : fallback; }
  String getString(const char* key, const char* fallback) { return testNvs.count(key) ? testNvs[key] : String(fallback); }
  size_t putString(const char* key, const char* value) { testNvs[key] = value; return strlen(value); }
  size_t putUChar(const char* key, uint8_t value) { testNvs[key] = std::to_string(value); return 1; }
  size_t putBool(const char* key, bool value) { testNvs[key] = value ? "1" : "0"; return 1; }
  void clear() { testNvs.clear(); }
};
