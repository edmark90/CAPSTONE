#pragma once
#include <stdint.h>

inline bool weatherTimestampsFresh(uint64_t fetchedAt, uint64_t expiresAt,
                                   uint64_t now, uint32_t maxAgeMs) {
  return now > 1700000000000ULL && fetchedAt > 1700000000000ULL && fetchedAt <= now &&
      now - fetchedAt < maxAgeMs && expiresAt > now && expiresAt <= fetchedAt + maxAgeMs;
}
