#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <string>
#include <ctime>
#include <vector>
#include <cstdlib>
#include <iostream>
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
constexpr int HIGH = 1, LOW = 0, OUTPUT = 1;
constexpr int INPUT_PULLUP = 2;
inline int testGpio[40] = {};
inline int digitalRead(int pin) { return testGpio[pin]; }
inline uint32_t testPumpOnAt = 0;
extern std::vector<uint32_t> pumpDurations;
inline void digitalWrite(int pin, int level) {
  if (testGpio[pin] != level && std::getenv("SPC_NATIVE_TRACE"))
    std::printf("GPIO t=%u pin=%d level=%d\n", millis(), pin, level);
  if (pin == 23 && testGpio[pin] != level) {
    if (level == LOW) testPumpOnAt = millis();
    else pumpDurations.push_back(uint32_t(millis() - testPumpOnAt));
  }
  testGpio[pin] = level;
}
inline void pinMode(int, int) {}
inline void delay(uint32_t) {}
template<class T> T constrain(T value, T low, T high) { return std::max(low, std::min(value, high)); }
struct TestSerial {
  template<class... Args> void printf(const char* format, Args... args) {
    if (std::getenv("SPC_NATIVE_TRACE")) std::printf(format, args...);
  }
  template<class T> void println(T value) {
    if (std::getenv("SPC_NATIVE_TRACE")) std::cout << value << '\n';
  }
};
inline TestSerial Serial;
#define F(value) value
inline tm* gmtime_r(const time_t* value, tm* result) { return gmtime_s(result, value) == 0 ? result : nullptr; }
