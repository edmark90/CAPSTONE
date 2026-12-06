#pragma once

#include <Arduino.h>
#include <HTTPClient.h>
#include <WiFiClientSecure.h>

// One bounded SSE connection, serviced only by the Core 0 network worker.
class CommandStream {
 public:
  using Receiver = void (*)(void*, const String&, bool);
  void service(const String& url, void* context, Receiver receiver);
  void stop();
  bool connected() const { return connected_; }

 private:
  bool consumeByte(char value, void* context, Receiver receiver);
  bool consumeEventByte(char value, void* context, Receiver receiver);
  WiFiClientSecure client_;
  HTTPClient http_;
  String url_;
  String line_;
  String event_;
  String data_;
  uint32_t lastAttemptAtMs_ = 0;
  uint32_t lastByteAtMs_ = 0;
  size_t chunkRemaining_ = 0;
  uint8_t chunkTrailerRemaining_ = 0;
  bool readingChunkSize_ = true;
  bool chunked_ = false;
  bool connected_ = false;
};
