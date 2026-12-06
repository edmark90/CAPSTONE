#pragma once
#include "WiFiClientSecure.h"
constexpr int HTTPC_STRICT_FOLLOW_REDIRECTS = 1;
constexpr int HTTP_CODE_OK = 200;
inline bool testChunked = true;
class HTTPClient {
 public:
  void end() {}
  void setConnectTimeout(int) {}
  void setTimeout(int) {}
  void setFollowRedirects(int) {}
  bool begin(WiFiClientSecure& client, const String&) { client_ = &client; return true; }
  void collectHeaders(const char**, int) {}
  void addHeader(const char*, const char*) {}
  int GET() { testStreamConnected = true; return 200; }
  String header(const char*) { return testChunked ? "chunked" : ""; }
  WiFiClient* getStreamPtr() { return client_; }
 private:
  WiFiClientSecure* client_ = nullptr;
};
