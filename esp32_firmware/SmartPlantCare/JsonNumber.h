#pragma once

#include <ArduinoJson.h>
#include <stdlib_noniso.h>

// All callers use 1, 2 or 4 decimal places. Match Arduino String(double, places)
// exactly, including its dtostrf rounding and minimum width, without a temporary
// heap allocation. 312 + 4 bytes also accommodates the largest finite double.
inline void setJsonDecimal(JsonVariant destination, double value, uint8_t places) {
  char number[316];
  dtostrf(value, places + 2, places, number);
  // ArduinoJson 7 copies serialized text into the document before this returns.
  destination.set(serialized(number));
}
