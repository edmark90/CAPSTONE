#pragma once
#include "Arduino.h"
inline std::string testStreamBytes;
inline size_t testStreamOffset = 0;
inline bool testStreamConnected = true;
class WiFiClient {
 public:
  int available() const { return static_cast<int>(testStreamBytes.size() - testStreamOffset); }
  int read() { return available() ? static_cast<unsigned char>(testStreamBytes[testStreamOffset++]) : -1; }
  bool connected() const { return testStreamConnected; }
};
class WiFiClientSecure : public WiFiClient {
 public:
  void setCACert(const char*) {}
  void setHandshakeTimeout(int) {}
  void stop() { testStreamConnected = false; }
};
