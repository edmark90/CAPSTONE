#include "JsonNumber.h"
#include <cassert>
#include <cfloat>
#include <cmath>
#include <cstdlib>
#include <iostream>
#include <limits>
#include <string>

// Reference the installed core's original String(double, places) conversion:
// WString.cpp allocates places + 312 bytes and passes the same width to dtostrf.
static std::string originalNumber(double number, uint8_t places) {
  auto* buffer = static_cast<char*>(malloc(places + 312));
  assert(buffer);
  dtostrf(number, places + 2, places, buffer);
  std::string result(buffer);
  free(buffer);
  return result;
}

int main() {
  size_t cases = 0;
  const double values[] = {0.0, -0.0, -9.5, 1.999, 9.99995, 99.95, 100.0,
    -180.0, 180.0, 14.5995123, 120.9842222, 1.0 / 3.0, -0.00001,
    DBL_MAX, -DBL_MAX, DBL_MIN, std::numeric_limits<double>::infinity(),
    -std::numeric_limits<double>::infinity(), std::numeric_limits<double>::quiet_NaN()};
  for (uint8_t places : {1, 2, 4}) {
    for (double value : values) {
      JsonDocument original, optimized;
      original["value"] = serialized(originalNumber(value, places));
      setJsonDecimal(optimized["value"].to<JsonVariant>(), value, places);
      // Overwrite unrelated stack memory before serializing: the document must own its text.
      volatile char overwrite[1024];
      for (size_t i = 0; i < sizeof(overwrite); ++i) overwrite[i] = 'X';
      std::string a, b;
      serializeJson(original, a); serializeJson(optimized, b);
      if (a != b || optimized.overflowed()) {
        std::cerr << "Mismatch value=" << value << " places=" << int(places)
                  << " original=" << a << " optimized=" << b << '\n';
        return 1;
      }
      ++cases;
    }
  }
  // Exercise sequential writes, document moves and average-like values across the sensor ranges.
  JsonDocument expected, actual;
  for (int i = -10000; i <= 10000; ++i) {
    const double value = i / 73.0;
    const uint8_t places = i % 2 ? 1 : 2;
    expected["reading"] = serialized(originalNumber(value, places));
    setJsonDecimal(actual["reading"].to<JsonVariant>(), value, places);
    std::string a, b;
    serializeJson(expected, a); serializeJson(actual, b);
    assert(a == b);
    ++cases;
  }
  JsonDocument moved = std::move(actual);
  assert(moved["reading"].as<double>() == expected["reading"].as<double>());
  std::cout << cases << " numeric JSON byte-equivalence cases passed\n";
}
