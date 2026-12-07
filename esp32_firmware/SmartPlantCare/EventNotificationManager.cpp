#include "EventNotificationManager.h"
#include <stdio.h>
#include <string.h>

void EventNotificationManager::begin(const char* deviceId,
                                     const char* bootId,
                                     uint32_t ownershipEpoch) {
  setIdentity(deviceId, bootId, ownershipEpoch);
  head_         = 0;
  tail_         = 0;
  count_        = 0;
  sequence_     = 0;
  droppedCount_ = 0;
}

void EventNotificationManager::setIdentity(const char* deviceId,
                                           const char* bootId,
                                           uint32_t ownershipEpoch) {
  (void)deviceId;  // Retain the existing identity API; IDs are scoped by the RTDB device path.
  if (bootId && bootId[0] != '\0') {
    snprintf(bootId_, sizeof(bootId_), "%s", bootId);
  }
  ownershipEpoch_ = ownershipEpoch;
  for (size_t i = 0; i < Config::EVENT_QUEUE_CAPACITY; ++i) {
    if (queue_[i].occupied) {
      queue_[i].ownershipEpoch = ownershipEpoch_;
    }
  }
}

bool EventNotificationManager::enqueueEvent(const char* type,
                                            EventSeverity severity,
                                            const char* title,
                                            const char* message,
                                            const char* crop,
                                            float primaryValue,
                                            const char* customDedupeKey) {
  if (!type || type[0] == '\0') return false;
  const bool isExecutionEvent = strcmp(type, "IRRIGATION_STARTED") == 0 ||
                                strcmp(type, "IRRIGATION_COMPLETED") == 0;

  // Coalesce if an identical unsent event type + crop is already sitting in the queue
  // (prevents any offline reminder backlog while offline!)
  for (size_t i = 0; !isExecutionEvent && i < count_; ++i) {
    const size_t idx = (head_ + i) % Config::EVENT_QUEUE_CAPACITY;
    if (queue_[idx].occupied &&
        strcmp(queue_[idx].type, type) == 0 &&
        strcmp(queue_[idx].crop, crop ? crop : "") == 0) {
      queue_[idx].severity     = severity;
      snprintf(queue_[idx].title, sizeof(queue_[idx].title), "%s", title ? title : type);
      snprintf(queue_[idx].message, sizeof(queue_[idx].message), "%s", message ? message : "");
      if (customDedupeKey && customDedupeKey[0] != '\0') {
        snprintf(queue_[idx].dedupeKey, sizeof(queue_[idx].dedupeKey), "%s", customDedupeKey);
      }
      queue_[idx].primaryValue = primaryValue;
      queue_[idx].createdAtMs  = millis();
      return true;
    }
  }

  // If queue is full, drop oldest non-critical event to reserve space for critical alerts
  if (count_ >= Config::EVENT_QUEUE_CAPACITY) {
    if (severity == EventSeverity::CRITICAL || severity == EventSeverity::WARNING) {
      popOldestPending();
      ++droppedCount_;
    } else {
      ++droppedCount_;
      return false;
    }
  }

  ++sequence_;
  DeviceEventRecord& rec = queue_[tail_];
  rec.occupied       = true;
  rec.severity       = severity;
  rec.primaryValue   = primaryValue;
  rec.createdAtMs    = millis();
  rec.ownershipEpoch = ownershipEpoch_;

  // The RTDB device path already scopes this ID. Keeping only boot + sequence
  // prevents long device names from truncating the unique suffix in the 48-byte field.
  snprintf(rec.eventId, sizeof(rec.eventId), "%s_%lu",
           bootId_, static_cast<unsigned long>(sequence_));
  snprintf(rec.type, sizeof(rec.type), "%s", type);
  snprintf(rec.title, sizeof(rec.title), "%s", title ? title : type);
  snprintf(rec.message, sizeof(rec.message), "%s", message ? message : "");
  snprintf(rec.crop, sizeof(rec.crop), "%s", crop ? crop : "");
  if (customDedupeKey && customDedupeKey[0] != '\0') {
    snprintf(rec.dedupeKey, sizeof(rec.dedupeKey), "%s", customDedupeKey);
  } else {
    snprintf(rec.dedupeKey, sizeof(rec.dedupeKey), "%s:%s",
             type,
             (crop && crop[0] != '\0') ? crop : "global");
  }

  tail_ = (tail_ + 1) % Config::EVENT_QUEUE_CAPACITY;
  ++count_;
  return true;
}

void EventNotificationManager::removePendingByTypes(const char* const* types, size_t typeCount) {
  if (!types || typeCount == 0 || count_ == 0) return;

  // Compact ring buffer in-place using O(1) stack memory (zero 5.76 KB stack array on Core 1!)
  size_t writeOffset = 0;
  for (size_t i = 0; i < count_; ++i) {
    const size_t readIdx = (head_ + i) % Config::EVENT_QUEUE_CAPACITY;
    if (!queue_[readIdx].occupied) continue;

    bool shouldDrop = false;
    for (size_t t = 0; t < typeCount; ++t) {
      if (types[t] && strcmp(queue_[readIdx].type, types[t]) == 0) {
        shouldDrop = true;
        break;
      }
    }
    if (!shouldDrop) {
      const size_t writeIdx = (head_ + writeOffset) % Config::EVENT_QUEUE_CAPACITY;
      if (writeIdx != readIdx) {
        queue_[writeIdx] = queue_[readIdx];
      }
      ++writeOffset;
    }
  }

  for (size_t i = writeOffset; i < count_; ++i) {
    const size_t clearIdx = (head_ + i) % Config::EVENT_QUEUE_CAPACITY;
    queue_[clearIdx].occupied = false;
  }

  count_ = writeOffset;
  if (count_ == 0) {
    head_ = 0;
    tail_ = 0;
  } else {
    tail_ = (head_ + count_) % Config::EVENT_QUEUE_CAPACITY;
  }
}

bool EventNotificationManager::peekNextPending(DeviceEventRecord& outRecord) const {
  if (count_ == 0) return false;
  outRecord = queue_[head_];
  return outRecord.occupied;
}

void EventNotificationManager::popOldestPending() {
  if (count_ == 0) return;
  queue_[head_].occupied = false;
  head_ = (head_ + 1) % Config::EVENT_QUEUE_CAPACITY;
  --count_;
}

void EventNotificationManager::clearAllForReset() {
  for (size_t i = 0; i < Config::EVENT_QUEUE_CAPACITY; ++i) {
    queue_[i].occupied = false;
  }
  head_  = 0;
  tail_  = 0;
  count_ = 0;
}
