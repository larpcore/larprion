// libaaudio.so replacement for the guest: same tap as libaudiotap (audiotap.cpp), plus forwarding of the whole
// AAudio API to the real system libaaudio. Installed as usr/lib/libaaudio.so ahead of /system/lib64 in the guest's
// LD_LIBRARY_PATH, so callers that dlopen("libaaudio.so") and dlsym() the builder functions (larprion's ALSA
// android_alsa plugin does; PLT interposition via LD_PRELOAD cannot see those calls) are tapped too, not only
// PLT-bound callers. While Orion is recording, a copy of the game's rendered AAudio output is converted to
// 48 kHz 16-bit stereo PCM and streamed over ORION_AUDIO_TAP_SOCKET; otherwise this is a pure forwarder.
#define _GNU_SOURCE
#include <aaudio/AAudio.h>
#include <android/log.h>
#include <dlfcn.h>
#include <errno.h>
#include <math.h>
#include <pthread.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <memory>
#include <mutex>
#include <string>
#include <unordered_map>
#include <vector>

#define TAG "AudioTap"
#define EXPORT __attribute__((visibility("default")))

namespace {

// 64K stereo 16-bit frames (~1.36s at 48 kHz), power-of-two for lock-free SPSC ring
constexpr size_t RING_FRAMES = 1u << 16;
constexpr size_t RING_MASK = RING_FRAMES - 1;
constexpr int OUT_RATE = 48000;

int64_t nowNs() {
    return std::chrono::duration_cast<std::chrono::nanoseconds>(std::chrono::steady_clock::now().time_since_epoch()).count();
}

// One per output stream, so that each ring has a single producer
struct Ring {
    std::atomic<int64_t> lastPushNs{0};
    int16_t data[RING_FRAMES * 2];
    std::atomic<size_t> head{0};
    std::atomic<size_t> tail{0};

    // Consumer side only: drops what is queued, without touching the producer's tail
    void clear() {
        head.store(tail.load(std::memory_order_acquire), std::memory_order_release);
    }

    size_t available() const {
        return tail.load(std::memory_order_acquire) - head.load(std::memory_order_relaxed);
    }

    // Called from AAudio real-time callback (single producer)
    void pushFrames(const int16_t *stereo, size_t count) {
        lastPushNs.store(nowNs(), std::memory_order_relaxed);
        size_t t = tail.load(std::memory_order_relaxed);
        size_t h = head.load(std::memory_order_acquire);
        size_t freeSpace = RING_FRAMES - 1 - (t - h);
        if (count > freeSpace) count = freeSpace;
        if (count == 0) return;
        size_t idx = t & RING_MASK;
        size_t first = std::min(count, RING_FRAMES - idx);
        memcpy(data + idx * 2, stereo, first * 4);
        if (count > first) {
            memcpy(data, stereo + first * 2, (count - first) * 4);
        }
        tail.store(t + count, std::memory_order_release);
    }

    // Called from sender thread (single consumer)
    size_t popFrames(int16_t *out, size_t maxFrames) {
        size_t h = head.load(std::memory_order_relaxed);
        size_t t = tail.load(std::memory_order_acquire);
        size_t avail = t - h;
        if (avail == 0) return 0;
        size_t take = std::min(avail, maxFrames);
        size_t idx = h & RING_MASK;
        size_t first = std::min(take, RING_FRAMES - idx);
        memcpy(out, data + idx * 2, first * 4);
        if (take > first) {
            memcpy(out + first * 2, data, (take - first) * 4);
        }
        head.store(h + take, std::memory_order_release);
        return take;
    }
};

constexpr size_t MIX_FRAMES = 2048;
constexpr int64_t LIVE_NS = 60000000;   // a stream silent for longer than this is not waited for

// Adds the streams together. Takes only what every playing stream has delivered, so that they stay side by side.
size_t mixRings(const std::vector<std::shared_ptr<Ring>> &rings, int16_t *out, int64_t now) {
    size_t liveMin = MIX_FRAMES, most = 0;
    bool live = false;
    for (auto &r : rings) {
        size_t a = r->available();
        most = std::max(most, a);
        if (now - r->lastPushNs.load(std::memory_order_relaxed) < LIVE_NS) {
            live = true;
            liveMin = std::min(liveMin, a);
        }
    }
    size_t take = live ? liveMin : std::min(most, MIX_FRAMES);
    if (take == 0) return 0;
    int32_t sum[MIX_FRAMES * 2] = {};
    int16_t part[MIX_FRAMES * 2];
    for (auto &r : rings) {
        size_t n = r->popFrames(part, take);
        for (size_t i = 0; i < n * 2; i++) sum[i] += part[i];
    }
    for (size_t i = 0; i < take * 2; i++) {
        out[i] = static_cast<int16_t>(std::min(32767, std::max(-32768, sum[i])));
    }
    return take;
}

struct BuilderConfig {
    aaudio_direction_t direction = AAUDIO_DIRECTION_OUTPUT;
    AAudioStream_dataCallback origCb = nullptr;
    void *origUserData = nullptr;
};

struct StreamHook {
    AAudioStream_dataCallback origCb = nullptr;
    void *origUserData = nullptr;
    int32_t sampleRate = 48000;
    int32_t channels = 2;
    aaudio_format_t format = AAUDIO_FORMAT_PCM_I16;
    std::vector<int16_t> scratch;
    double resamplePos = 0.0;
    std::shared_ptr<Ring> ring = std::make_shared<Ring>();
};

struct RealAAudio {
    void (*setDirection)(AAudioStreamBuilder *, aaudio_direction_t) = nullptr;
    void (*setDataCallback)(AAudioStreamBuilder *, AAudioStream_dataCallback, void *) = nullptr;
    aaudio_result_t (*openStream)(AAudioStreamBuilder *, AAudioStream **) = nullptr;
    aaudio_result_t (*closeStream)(AAudioStream *) = nullptr;
    aaudio_result_t (*writeStream)(AAudioStream *, const void *, int32_t, int64_t) = nullptr;
    int32_t (*getSampleRate)(AAudioStream *) = nullptr;
    int32_t (*getChannelCount)(AAudioStream *) = nullptr;
    aaudio_format_t (*getFormat)(AAudioStream *) = nullptr;
    aaudio_direction_t (*getDirection)(AAudioStream *) = nullptr;
};

std::mutex gStateLock;
RealAAudio gReal;
std::once_flag gInitOnce;
std::unordered_map<AAudioStreamBuilder *, BuilderConfig> gBuilders;
std::unordered_map<AAudioStream *, StreamHook *> gStreams;

std::vector<std::shared_ptr<Ring>> gRings;     // one per open output stream; guarded by gStateLock
std::atomic<bool> gConnected{false};
std::atomic<bool> gHasActiveStream{false};
std::atomic<bool> gSenderStarted{false};
pthread_t gSenderThread{};
std::string gSocketPath;

void *aaudioHandle() {
    // this library IS libaaudio.so to its callers: the real one must be loaded by absolute path, never by soname
    static void *handle = nullptr;
    if (!handle) handle = dlopen("/system/lib64/libaaudio.so", RTLD_NOW | RTLD_GLOBAL);
    if (!handle) handle = dlopen("/system/lib/libaaudio.so", RTLD_NOW | RTLD_GLOBAL);
    return handle;
}

template <typename T>
void resolveSym(T &out, const char *name) {
    out = nullptr;
    if (void *h = aaudioHandle()) out = reinterpret_cast<T>(dlsym(h, name));
}

template <typename T>
T realFn(T &slot, const char *name) {
    if (!slot) resolveSym(slot, name);
    return slot;
}

void initRealAAudio() {
    resolveSym(gReal.setDirection, "AAudioStreamBuilder_setDirection");
    resolveSym(gReal.setDataCallback, "AAudioStreamBuilder_setDataCallback");
    resolveSym(gReal.openStream, "AAudioStreamBuilder_openStream");
    resolveSym(gReal.closeStream, "AAudioStream_close");
    resolveSym(gReal.writeStream, "AAudioStream_write");
    resolveSym(gReal.getSampleRate, "AAudioStream_getSampleRate");
    resolveSym(gReal.getChannelCount, "AAudioStream_getChannelCount");
    resolveSym(gReal.getFormat, "AAudioStream_getFormat");
    resolveSym(gReal.getDirection, "AAudioStream_getDirection");
    if (const char *p = getenv("ORION_AUDIO_TAP_SOCKET")) {
        gSocketPath = p;
    }
}

void ensureInit() {
    std::call_once(gInitOnce, initRealAAudio);
}

void *senderLoop(void *) {
    int16_t buf[2048 * 2];
    int sock = -1;
    while (true) {
        if (gSocketPath.empty() || !gHasActiveStream.load(std::memory_order_relaxed)) {
            if (sock >= 0) {
                close(sock);
                sock = -1;
                gConnected.store(false, std::memory_order_release);
            }
            usleep(100000);
            continue;
        }

        if (sock < 0) {
            if (access(gSocketPath.c_str(), F_OK) == 0) {
                int s = socket(AF_UNIX, SOCK_STREAM, 0);
                if (s >= 0) {
                    struct sockaddr_un addr{};
                    addr.sun_family = AF_UNIX;
                    if (gSocketPath.size() < sizeof(addr.sun_path)) {
                        memcpy(addr.sun_path, gSocketPath.c_str(), gSocketPath.size() + 1);
                        if (connect(s, reinterpret_cast<struct sockaddr *>(&addr), sizeof(addr)) == 0) {
                            {
                                std::lock_guard<std::mutex> g(gStateLock);
                                for (auto &r : gRings) r->clear();
                            }
                            sock = s;
                            gConnected.store(true, std::memory_order_release);
                        } else {
                            close(s);
                        }
                    } else {
                        close(s);
                    }
                }
            }
            if (sock < 0) {
                usleep(100000);
                continue;
            }
        }

        std::vector<std::shared_ptr<Ring>> rings;
        {
            std::lock_guard<std::mutex> g(gStateLock);
            rings = gRings;
        }
        size_t frames = mixRings(rings, buf, nowNs());
        if (frames == 0) {
            // Probe socket health occasionally? No, send() fails on peer close; sleep 5ms
            usleep(5000);
            continue;
        }

        const uint8_t *p = reinterpret_cast<const uint8_t *>(buf);
        size_t bytes = frames * 4;
        while (bytes > 0) {
            ssize_t n = send(sock, p, bytes, MSG_NOSIGNAL);
            if (n <= 0) {
                if (n < 0 && errno == EINTR) continue;
                close(sock);
                sock = -1;
                gConnected.store(false, std::memory_order_release);
                break;
            }
            p += n;
            bytes -= static_cast<size_t>(n);
        }
    }
    return nullptr;
}

void ensureSenderThread() {
    if (!gSocketPath.empty() && !gSenderStarted.exchange(true)) {
        pthread_create(&gSenderThread, nullptr, senderLoop, nullptr);
        pthread_detach(gSenderThread);
    }
}

inline int16_t floatToS16(float v) {
    if (v > 1.0f) v = 1.0f;
    else if (v < -1.0f) v = -1.0f;
    return static_cast<int16_t>(lrintf(v * 32767.0f));
}

void pushConverted(StreamHook *hook, const void *audioData, int32_t numFrames) {
    if (!hook || !audioData || numFrames <= 0) return;
    if (!gConnected.load(std::memory_order_relaxed)) return;

    const int ch = hook->channels;
    const int rate = hook->sampleRate > 0 ? hook->sampleRate : OUT_RATE;

    if (rate == OUT_RATE && ch == 2 && hook->format == AAUDIO_FORMAT_PCM_I16) {
        hook->ring->pushFrames(static_cast<const int16_t *>(audioData), static_cast<size_t>(numFrames));
        return;
    }

    // First convert input frames to stereo S16LE at source sample rate
    size_t srcFrames = static_cast<size_t>(numFrames);
    if (hook->scratch.size() < srcFrames * 2) {
        // Note: only grows once if needed; usually already sized at openStream
        hook->scratch.resize(srcFrames * 2);
    }
    int16_t *srcStereo = hook->scratch.data();

    if (hook->format == AAUDIO_FORMAT_PCM_FLOAT) {
        const float *f = static_cast<const float *>(audioData);
        if (ch == 1) {
            for (size_t i = 0; i < srcFrames; i++) {
                int16_t s = floatToS16(f[i]);
                srcStereo[i * 2] = s;
                srcStereo[i * 2 + 1] = s;
            }
        } else {
            for (size_t i = 0; i < srcFrames; i++) {
                srcStereo[i * 2] = floatToS16(f[i * ch]);
                srcStereo[i * 2 + 1] = floatToS16(f[i * ch + 1]);
            }
        }
    } else if (hook->format == AAUDIO_FORMAT_PCM_I16) {
        const int16_t *s16 = static_cast<const int16_t *>(audioData);
        if (ch == 1) {
            for (size_t i = 0; i < srcFrames; i++) {
                srcStereo[i * 2] = s16[i];
                srcStereo[i * 2 + 1] = s16[i];
            }
        } else {
            for (size_t i = 0; i < srcFrames; i++) {
                srcStereo[i * 2] = s16[i * ch];
                srcStereo[i * 2 + 1] = s16[i * ch + 1];
            }
        }
    } else {
        return;
    }

    if (rate == OUT_RATE) {
        hook->ring->pushFrames(srcStereo, srcFrames);
        return;
    }

    // Simple linear resampling to 48 kHz
    const double step = static_cast<double>(rate) / OUT_RATE;
    double pos = hook->resamplePos;
    int16_t outChunk[256 * 2];
    size_t outCount = 0;
    while (pos < static_cast<double>(srcFrames)) {
        size_t i0 = static_cast<size_t>(pos);
        size_t i1 = std::min(i0 + 1, srcFrames - 1);
        double frac = pos - static_cast<double>(i0);
        outChunk[outCount * 2] = static_cast<int16_t>(srcStereo[i0 * 2] * (1.0 - frac) + srcStereo[i1 * 2] * frac);
        outChunk[outCount * 2 + 1] = static_cast<int16_t>(srcStereo[i0 * 2 + 1] * (1.0 - frac) + srcStereo[i1 * 2 + 1] * frac);
        outCount++;
        if (outCount == 256) {
            hook->ring->pushFrames(outChunk, outCount);
            outCount = 0;
        }
        pos += step;
    }
    if (outCount > 0) hook->ring->pushFrames(outChunk, outCount);
    hook->resamplePos = pos - static_cast<double>(srcFrames);
    if (hook->resamplePos < 0.0) hook->resamplePos = 0.0;
}

aaudio_data_callback_result_t tappedDataCallback(AAudioStream *stream, void *userData, void *audioData, int32_t numFrames) {
    auto *hook = static_cast<StreamHook *>(userData);
    aaudio_data_callback_result_t res = hook->origCb(stream, hook->origUserData, audioData, numFrames);
    if (res == AAUDIO_CALLBACK_RESULT_CONTINUE && numFrames > 0) {
        pushConverted(hook, audioData, numFrames);
    }
    return res;
}

}  // namespace

extern "C" {

EXPORT void AAudioStreamBuilder_setDirection(AAudioStreamBuilder *builder, aaudio_direction_t direction) {
    ensureInit();
    {
        std::lock_guard<std::mutex> g(gStateLock);
        gBuilders[builder].direction = direction;
    }
    if (gReal.setDirection) gReal.setDirection(builder, direction);
}

EXPORT void AAudioStreamBuilder_setDataCallback(AAudioStreamBuilder *builder, AAudioStream_dataCallback callback, void *userData) {
    ensureInit();
    {
        std::lock_guard<std::mutex> g(gStateLock);
        gBuilders[builder].origCb = callback;
        gBuilders[builder].origUserData = userData;
    }
    if (gReal.setDataCallback) gReal.setDataCallback(builder, callback, userData);
}

EXPORT aaudio_result_t AAudioStreamBuilder_openStream(AAudioStreamBuilder *builder, AAudioStream **stream) {
    ensureInit();
    if (!gReal.openStream) return AAUDIO_ERROR_UNAVAILABLE;

    BuilderConfig cfg;
    bool haveCfg = false;
    {
        std::lock_guard<std::mutex> g(gStateLock);
        auto it = gBuilders.find(builder);
        if (it != gBuilders.end()) {
            cfg = it->second;
            haveCfg = true;         // kept until AAudioStreamBuilder_delete: the builder may open again
        }
    }

    StreamHook *hook = nullptr;
    if (haveCfg && cfg.direction == AAUDIO_DIRECTION_OUTPUT && cfg.origCb != nullptr && !gSocketPath.empty() && gReal.setDataCallback) {
        hook = new StreamHook();
        hook->origCb = cfg.origCb;
        hook->origUserData = cfg.origUserData;
        gReal.setDataCallback(builder, tappedDataCallback, hook);
    }

    aaudio_result_t rc = gReal.openStream(builder, stream);
    // the stream has its own copy of the callback: give the builder the game's back, so that a retry or a second open
    // never carries a pointer to this hook, which is freed on failure or on close
    if (hook) gReal.setDataCallback(builder, cfg.origCb, cfg.origUserData);
    if (rc != AAUDIO_OK || !stream || !*stream) {
        delete hook;
        return rc;
    }

    aaudio_direction_t dir = gReal.getDirection ? gReal.getDirection(*stream) : cfg.direction;
    if (dir != AAUDIO_DIRECTION_OUTPUT || gSocketPath.empty()) {
        delete hook;
        return rc;
    }

    if (!hook) {
        hook = new StreamHook();
    }
    hook->sampleRate = gReal.getSampleRate ? gReal.getSampleRate(*stream) : OUT_RATE;
    hook->channels = gReal.getChannelCount ? gReal.getChannelCount(*stream) : 2;
    hook->format = gReal.getFormat ? gReal.getFormat(*stream) : AAUDIO_FORMAT_PCM_I16;
    hook->scratch.resize(4096 * 2);

    {
        std::lock_guard<std::mutex> g(gStateLock);
        gStreams[*stream] = hook;
        gRings.push_back(hook->ring);
        gHasActiveStream.store(true, std::memory_order_release);
    }
    ensureSenderThread();
    __android_log_print(ANDROID_LOG_INFO, TAG, "hooked AAudio output stream: rate=%d ch=%d fmt=%d", hook->sampleRate, hook->channels, hook->format);
    return rc;
}

EXPORT aaudio_result_t AAudioStream_write(AAudioStream *stream, const void *buffer, int32_t numFrames, int64_t timeoutNanoseconds) {
    ensureInit();
    aaudio_result_t written = gReal.writeStream ? gReal.writeStream(stream, buffer, numFrames, timeoutNanoseconds) : AAUDIO_ERROR_UNAVAILABLE;
    if (written > 0 && gConnected.load(std::memory_order_relaxed)) {
        StreamHook *hook = nullptr;
        {
            std::lock_guard<std::mutex> g(gStateLock);
            auto it = gStreams.find(stream);
            if (it != gStreams.end()) hook = it->second;
        }
        if (hook && hook->origCb == nullptr) {
            pushConverted(hook, buffer, written);
        }
    }
    return written;
}

EXPORT aaudio_result_t AAudioStream_close(AAudioStream *stream) {
    ensureInit();
    StreamHook *hook = nullptr;
    {
        std::lock_guard<std::mutex> g(gStateLock);
        auto it = gStreams.find(stream);
        if (it != gStreams.end()) {
            hook = it->second;
            gStreams.erase(it);
            gRings.erase(std::remove(gRings.begin(), gRings.end(), hook->ring), gRings.end());
        }
        gHasActiveStream.store(!gStreams.empty(), std::memory_order_release);
    }
    aaudio_result_t rc = gReal.closeStream ? gReal.closeStream(stream) : AAUDIO_OK;
    delete hook;
    return rc;
}

// ---- the rest of the AAudio API, forwarded to the real libaaudio (the tap hooks above are the only interceptions)

#define FWD_VOID(ret, name, args, call) \
    EXPORT ret name args { \
        using Fn = ret (*) args; \
        static Fn fn = nullptr; \
        if (realFn(fn, #name)) fn call; \
    }
#define FWD_RESULT(name, args, call) \
    EXPORT aaudio_result_t name args { \
        using Fn = aaudio_result_t (*) args; \
        static Fn fn = nullptr; \
        return realFn(fn, #name) ? fn call : AAUDIO_ERROR_UNAVAILABLE; \
    }
#define FWD_GET(ret, name, args, call) \
    EXPORT ret name args { \
        using Fn = ret (*) args; \
        static Fn fn = nullptr; \
        return realFn(fn, #name) ? fn call : (ret) 0; \
    }

FWD_RESULT(AAudio_createStreamBuilder, (AAudioStreamBuilder **builder), (builder))
EXPORT aaudio_result_t AAudioStreamBuilder_delete(AAudioStreamBuilder *builder) {
    {
        std::lock_guard<std::mutex> g(gStateLock);
        gBuilders.erase(builder);
    }
    using Fn = aaudio_result_t (*)(AAudioStreamBuilder *);
    static Fn fn = nullptr;
    return realFn(fn, "AAudioStreamBuilder_delete") ? fn(builder) : AAUDIO_ERROR_UNAVAILABLE;
}
FWD_VOID(void, AAudioStreamBuilder_setDeviceId, (AAudioStreamBuilder *b, int32_t v), (b, v))
FWD_VOID(void, AAudioStreamBuilder_setPackageName, (AAudioStreamBuilder *b, const char *v), (b, v))
FWD_VOID(void, AAudioStreamBuilder_setAttributionTag, (AAudioStreamBuilder *b, const char *v), (b, v))
FWD_VOID(void, AAudioStreamBuilder_setSampleRate, (AAudioStreamBuilder *b, int32_t v), (b, v))
FWD_VOID(void, AAudioStreamBuilder_setChannelCount, (AAudioStreamBuilder *b, int32_t v), (b, v))
FWD_VOID(void, AAudioStreamBuilder_setSamplesPerFrame, (AAudioStreamBuilder *b, int32_t v), (b, v))
FWD_VOID(void, AAudioStreamBuilder_setFormat, (AAudioStreamBuilder *b, aaudio_format_t v), (b, v))
FWD_VOID(void, AAudioStreamBuilder_setSharingMode, (AAudioStreamBuilder *b, aaudio_sharing_mode_t v), (b, v))
FWD_VOID(void, AAudioStreamBuilder_setBufferCapacityInFrames, (AAudioStreamBuilder *b, int32_t v), (b, v))
FWD_VOID(void, AAudioStreamBuilder_setPerformanceMode, (AAudioStreamBuilder *b, aaudio_performance_mode_t v), (b, v))
FWD_VOID(void, AAudioStreamBuilder_setUsage, (AAudioStreamBuilder *b, aaudio_usage_t v), (b, v))
FWD_VOID(void, AAudioStreamBuilder_setContentType, (AAudioStreamBuilder *b, aaudio_content_type_t v), (b, v))
FWD_VOID(void, AAudioStreamBuilder_setSpatializationBehavior, (AAudioStreamBuilder *b, aaudio_spatialization_behavior_t v), (b, v))
FWD_VOID(void, AAudioStreamBuilder_setIsContentSpatialized, (AAudioStreamBuilder *b, bool v), (b, v))
FWD_VOID(void, AAudioStreamBuilder_setInputPreset, (AAudioStreamBuilder *b, aaudio_input_preset_t v), (b, v))
FWD_VOID(void, AAudioStreamBuilder_setAllowedCapturePolicy, (AAudioStreamBuilder *b, aaudio_allowed_capture_policy_t v), (b, v))
FWD_VOID(void, AAudioStreamBuilder_setSessionId, (AAudioStreamBuilder *b, aaudio_session_id_t v), (b, v))
FWD_VOID(void, AAudioStreamBuilder_setPrivacySensitive, (AAudioStreamBuilder *b, bool v), (b, v))
FWD_VOID(void, AAudioStreamBuilder_setFramesPerDataCallback, (AAudioStreamBuilder *b, int32_t v), (b, v))
FWD_VOID(void, AAudioStreamBuilder_setErrorCallback, (AAudioStreamBuilder *b, AAudioStream_errorCallback cb, void *ud), (b, cb, ud))
FWD_VOID(void, AAudioStreamBuilder_setChannelMask, (AAudioStreamBuilder *b, aaudio_channel_mask_t v), (b, v))

FWD_RESULT(AAudioStream_release, (AAudioStream *s), (s))
FWD_RESULT(AAudioStream_requestStart, (AAudioStream *s), (s))
FWD_RESULT(AAudioStream_requestPause, (AAudioStream *s), (s))
FWD_RESULT(AAudioStream_requestFlush, (AAudioStream *s), (s))
FWD_RESULT(AAudioStream_requestStop, (AAudioStream *s), (s))
FWD_RESULT(AAudioStream_read, (AAudioStream *s, void *buf, int32_t n, int64_t t), (s, buf, n, t))
FWD_RESULT(AAudioStream_setBufferSizeInFrames, (AAudioStream *s, int32_t n), (s, n))
FWD_RESULT(AAudioStream_waitForStateChange, (AAudioStream *s, aaudio_stream_state_t in, aaudio_stream_state_t *out, int64_t t), (s, in, out, t))
FWD_RESULT(AAudioStream_getTimestamp, (AAudioStream *s, clockid_t c, int64_t *fp, int64_t *tn), (s, c, fp, tn))

FWD_GET(aaudio_stream_state_t, AAudioStream_getState, (AAudioStream *s), (s))
FWD_GET(int32_t, AAudioStream_getBufferSizeInFrames, (AAudioStream *s), (s))
FWD_GET(int32_t, AAudioStream_getFramesPerBurst, (AAudioStream *s), (s))
FWD_GET(int32_t, AAudioStream_getBufferCapacityInFrames, (AAudioStream *s), (s))
FWD_GET(int32_t, AAudioStream_getFramesPerDataCallback, (AAudioStream *s), (s))
FWD_GET(int32_t, AAudioStream_getXRunCount, (AAudioStream *s), (s))
FWD_GET(int32_t, AAudioStream_getSampleRate, (AAudioStream *s), (s))
FWD_GET(int32_t, AAudioStream_getHardwareSampleRate, (AAudioStream *s), (s))
FWD_GET(int32_t, AAudioStream_getChannelCount, (AAudioStream *s), (s))
FWD_GET(int32_t, AAudioStream_getHardwareChannelCount, (AAudioStream *s), (s))
FWD_GET(int32_t, AAudioStream_getSamplesPerFrame, (AAudioStream *s), (s))
FWD_GET(int32_t, AAudioStream_getDeviceId, (AAudioStream *s), (s))
FWD_GET(aaudio_format_t, AAudioStream_getFormat, (AAudioStream *s), (s))
FWD_GET(aaudio_format_t, AAudioStream_getHardwareFormat, (AAudioStream *s), (s))
FWD_GET(aaudio_sharing_mode_t, AAudioStream_getSharingMode, (AAudioStream *s), (s))
FWD_GET(aaudio_performance_mode_t, AAudioStream_getPerformanceMode, (AAudioStream *s), (s))
FWD_GET(aaudio_direction_t, AAudioStream_getDirection, (AAudioStream *s), (s))
FWD_GET(int64_t, AAudioStream_getFramesWritten, (AAudioStream *s), (s))
FWD_GET(int64_t, AAudioStream_getFramesRead, (AAudioStream *s), (s))
FWD_GET(aaudio_session_id_t, AAudioStream_getSessionId, (AAudioStream *s), (s))
FWD_GET(aaudio_usage_t, AAudioStream_getUsage, (AAudioStream *s), (s))
FWD_GET(aaudio_content_type_t, AAudioStream_getContentType, (AAudioStream *s), (s))
FWD_GET(aaudio_spatialization_behavior_t, AAudioStream_getSpatializationBehavior, (AAudioStream *s), (s))
FWD_GET(bool, AAudioStream_isContentSpatialized, (AAudioStream *s), (s))
FWD_GET(aaudio_input_preset_t, AAudioStream_getInputPreset, (AAudioStream *s), (s))
FWD_GET(aaudio_allowed_capture_policy_t, AAudioStream_getAllowedCapturePolicy, (AAudioStream *s), (s))
FWD_GET(bool, AAudioStream_isPrivacySensitive, (AAudioStream *s), (s))
FWD_GET(aaudio_channel_mask_t, AAudioStream_getChannelMask, (AAudioStream *s), (s))

EXPORT const char *AAudio_convertResultToText(aaudio_result_t code) {
    using Fn = const char *(*)(aaudio_result_t);
    static Fn fn = nullptr;
    return realFn(fn, "AAudio_convertResultToText") ? fn(code) : "unavailable";
}
EXPORT const char *AAudio_convertStreamStateToText(aaudio_stream_state_t state) {
    using Fn = const char *(*)(aaudio_stream_state_t);
    static Fn fn = nullptr;
    return realFn(fn, "AAudio_convertStreamStateToText") ? fn(state) : "unavailable";
}

#undef FWD_VOID
#undef FWD_RESULT
#undef FWD_GET

}  // extern "C"
