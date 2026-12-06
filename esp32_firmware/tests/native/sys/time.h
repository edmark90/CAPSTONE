#pragma once
#include <cstdint>
extern uint32_t testMillis;
#include <_timeval.h>
inline int gettimeofday(timeval* value, void*) {
  const uint64_t epoch = 1800000000000ULL + testMillis;
  value->tv_sec = epoch / 1000;
  value->tv_usec = (epoch % 1000) * 1000;
  return 0;
}
