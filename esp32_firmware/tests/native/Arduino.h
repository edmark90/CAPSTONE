#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <string>
#include <ctime>
class String : public std::string {
 public:
  using std::string::string;
  String(const std::string& value) : std::string(value) {}
  bool isEmpty() const { return empty(); }
  bool startsWith(const char* value) const { return rfind(value, 0) == 0; }
  String substring(size_t start) const { return substr(start); }
  bool equalsIgnoreCase(const char* value) const { return _stricmp(c_str(), value) == 0; }
};
extern uint32_t testMillis;
inline uint32_t millis() { return testMillis; }
template<class T> T constrain(T value, T low, T high) { return std::max(low, std::min(value, high)); }
struct TestSerial {
  template<class... Args> void printf(const char*, Args...) {}
  template<class T> void println(T) {}
};
inline TestSerial Serial;
#define F(value) value
inline tm* gmtime_r(const time_t* value, tm* result) { return gmtime_s(result, value) == 0 ? result : nullptr; }
