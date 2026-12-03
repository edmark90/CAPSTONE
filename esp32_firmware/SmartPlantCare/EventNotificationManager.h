#pragma once
/**
 * @file EventNotificationManager.h
 * @brief Bounded ring buffer and deduplication manager for ESP32 state-transition events.
 *
 * Ensures that:
 * - Push/event records are created ONLY on verified state transitions, NEVER on routine samples.
 * - Each event carries a deterministic eventId (<deviceId>_<bootId>_<seq>) and dedupeKey.
 * - Outdated unsent events (e.g., offline empty-tank reminders once refilled) can be purged cleanly
 *   so reconnection delivers ONLY notifications relevant to the current verified device state.
 */

#include <Arduino.h>
#include "Config.h"
#include "Models.h"

class EventNotificationManager {
 public:
  void begin(const char* deviceId, const char* bootId, uint32_t ownershipEpoch);
  void setIdentity(const char* deviceId, const char* bootId, uint32_t ownershipEpoch);

  bool enqueueEvent(const char* type,
                    EventSeverity severity,
                    const char* title,
                    const char* message,
                    const char* crop = nullptr,
                    float primaryValue = NAN,
                    const char* customDedupeKey = nullptr);

  void removePendingByTypes(const char* const* types, size_t typeCount);

  bool peekNextPending(DeviceEventRecord& outRecord) const;
  void popOldestPending();
  void clearAllForReset();

  size_t   pendingCount() const { return count_; }
  uint32_t droppedCount() const { return droppedCount_; }

 private:
  DeviceEventRecord queue_[Config::EVENT_QUEUE_CAPACITY];
  size_t            head_           = 0;
  size_t            tail_           = 0;
  size_t            count_          = 0;
  uint32_t          sequence_       = 0;
  uint32_t          droppedCount_   = 0;
  uint32_t          ownershipEpoch_ = 0;
  char              deviceId_[28]   = "spc-unit-0001";
  char              bootId_[28]     = "boot-0";
};
