#pragma once

#include <stdint.h>
#include <string.h>

namespace CommandProtocol {
constexpr uint8_t VERSION = 2;
constexpr uint32_t TTL_MS = 10000;
constexpr uint32_t MIN_RELAY_REST_MS = 2000;

inline bool isTerminal(const char* state) {
  return strcmp(state, "COMPLETED") == 0 || strcmp(state, "FAILED") == 0 ||
         strcmp(state, "CANCELLED") == 0 || strcmp(state, "EXPIRED") == 0 ||
         strcmp(state, "DONE") == 0 || strcmp(state, "ABORTED") == 0 ||
         strcmp(state, "REJECTED") == 0;
}

inline bool isFresh(uint64_t createdAt, uint64_t expiresAt, uint64_t now) {
  return now > 1700000000000ULL && createdAt > 1700000000000ULL &&
         createdAt <= now && expiresAt > createdAt && expiresAt > now &&
         expiresAt - createdAt <= TTL_MS;
}
}  // namespace CommandProtocol
