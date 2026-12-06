#include "CommandStream.h"
#include "RootCaBundle.h"

namespace {
constexpr size_t MAX_EVENT_BYTES = 16384;
constexpr uint32_t RECONNECT_MS = 3000;
constexpr uint32_t SILENCE_TIMEOUT_MS = 45000;
}

void CommandStream::stop() {
  http_.end();
  client_.stop();
  connected_ = false;
  line_ = "";
  event_ = "";
  data_ = "";
  chunkRemaining_ = 0;
  chunkTrailerRemaining_ = 0;
  readingChunkSize_ = true;
}

void CommandStream::service(const String& url, void* context, Receiver receiver) {
  if (url_ != url) {
    stop();
    url_ = url;
    lastAttemptAtMs_ = 0;
  }
  if (url.isEmpty()) { stop(); return; }
  if (!connected_) {
    if (lastAttemptAtMs_ && uint32_t(millis() - lastAttemptAtMs_) < RECONNECT_MS) return;
    lastAttemptAtMs_ = millis();
    client_.setCACert(kSmartPlantCareRootCaPem);
    client_.setHandshakeTimeout(3);
    http_.setConnectTimeout(1500);
    http_.setTimeout(1500);
    http_.setFollowRedirects(HTTPC_STRICT_FOLLOW_REDIRECTS);
    if (!http_.begin(client_, url)) return;
    const char* headers[] = {"Transfer-Encoding"};
    http_.collectHeaders(headers, 1);
    http_.addHeader("Accept", "text/event-stream");
    const int code = http_.GET();
    if (code != HTTP_CODE_OK) {
      Serial.printf("[CMD-STREAM] connect http=%d t=%lu\n", code, static_cast<unsigned long>(millis()));
      stop();
      return;
    }
    chunked_ = http_.header("Transfer-Encoding").equalsIgnoreCase("chunked");
    connected_ = true;
    lastByteAtMs_ = millis();
    Serial.printf("[CMD-STREAM] connected t=%lu\n", static_cast<unsigned long>(lastByteAtMs_));
  }
  auto* stream = http_.getStreamPtr();
  // Bound work per worker iteration; never wait for the next byte.
  size_t budget = MAX_EVENT_BYTES;
  while (budget-- && stream && stream->available()) {
    const int value = stream->read();
    if (value < 0) break;
    lastByteAtMs_ = millis();
    if (!consumeByte(static_cast<char>(value), context, receiver)) { stop(); return; }
  }
  if (!stream || (!stream->connected() && !stream->available()) ||
      uint32_t(millis() - lastByteAtMs_) > SILENCE_TIMEOUT_MS) stop();
}

bool CommandStream::consumeByte(char value, void* context, Receiver receiver) {
  if (!chunked_) return consumeEventByte(value, context, receiver);
  if (readingChunkSize_) {
    if (value == '\r') return true;
    if (value != '\n') {
      if (line_.length() >= 24) return false;
      line_ += value;
      return true;
    }
    char* end = nullptr;
    chunkRemaining_ = strtoul(line_.c_str(), &end, 16);
    const bool valid = end != line_.c_str() && (*end == '\0' || *end == ';');
    line_ = "";
    if (!valid || chunkRemaining_ == 0) return false;
    readingChunkSize_ = false;
    return true;
  }
  if (chunkTrailerRemaining_) {
    if (value != (chunkTrailerRemaining_ == 2 ? '\r' : '\n')) return false;
    if (--chunkTrailerRemaining_ == 0) readingChunkSize_ = true;
    return true;
  }
  if (--chunkRemaining_ == 0) chunkTrailerRemaining_ = 2;
  return consumeEventByte(value, context, receiver);
}

bool CommandStream::consumeEventByte(char value, void* context, Receiver receiver) {
  if (value == '\r') return true;
  if (value != '\n') {
    if (data_.length() >= MAX_EVENT_BYTES) return false;
    // SSE lines and HTTP chunk headers use separate buffers.
    data_ += value;
    return true;
  }
  if (data_.isEmpty()) {
    if (event_ == "cancel" || event_ == "auth_revoked") return false;
    event_ = "";
    return true;
  }
  if (data_.startsWith("event: ")) event_ = data_.substring(7);
  else if (data_.startsWith("data: ") && (event_ == "put" || event_ == "patch")) {
    receiver(context, data_.substring(6), event_ == "patch");
  }
  data_ = "";
  return true;
}
