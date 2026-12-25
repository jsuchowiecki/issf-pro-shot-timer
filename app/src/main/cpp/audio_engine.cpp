// Low-latency audio for the shot timer, built on Oboe (AAudio backend on API 27+,
// OpenSL ES fallback). Two independent streams:
//
//  - OUTPUT: a persistently open low-latency stream. Cue tones are synthesized
//    into a small buffer and mixed in from the next callback, so triggering a
//    tone costs one atomic store - no stream open, no decoder, no SoundPool
//    scheduling jitter. This is why MediaPlayer/SoundPool are not used.
//
//  - INPUT: capture into a single-producer single-consumer ring buffer that the
//    Kotlin side drains. The DSP (onset detection) deliberately lives in Kotlin
//    (domain layer) so it is unit-testable on the JVM; at 48 kHz mono float the
//    JNI copy cost is negligible.
//
// Neither stream drives the schedule. The input stream does report when its frames
// were captured, so that a sound can be placed on the schedule. The schedule runs on
// SystemClock.elapsedRealtimeNanos() in Kotlin, and the visual cue is authoritative.

#include <jni.h>
#include <oboe/Oboe.h>
#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstring>
#include <ctime>
#include <memory>
#include <mutex>
#include <vector>

namespace {

constexpr int32_t kSampleRate = 48000;
constexpr float kPi = 3.14159265358979f;

// ---------------------------------------------------------------- output ----

class TonePlayer : public oboe::AudioStreamDataCallback, public oboe::AudioStreamErrorCallback {
public:
    oboe::DataCallbackResult onAudioReady(oboe::AudioStream *, void *audioData, int32_t numFrames) override {
        auto *out = static_cast<float *>(audioData);
        std::memset(out, 0, sizeof(float) * numFrames);
        int32_t pos = tonePos_.load(std::memory_order_acquire);
        if (pos >= 0) {
            std::lock_guard<std::mutex> lock(toneMutex_);
            const int32_t len = static_cast<int32_t>(tone_.size());
            for (int32_t i = 0; i < numFrames && pos < len; ++i, ++pos) {
                out[i] = tone_[pos];
            }
            tonePos_.store(pos < len ? pos : -1, std::memory_order_release);
        }
        return oboe::DataCallbackResult::Continue;
    }

    // Headphones were connected or dropped out: the stream is dead and the sound goes elsewhere now.
    void onErrorAfterClose(oboe::AudioStream *dead, oboe::Result) override {
        std::lock_guard<std::mutex> lock(streamMutex_);
        if (stream_.get() == dead) openStream();
    }

    bool open() {
        std::lock_guard<std::mutex> lock(streamMutex_);
        return openStream();
    }

    void close() {
        // Taken out first: closing waits for the callbacks, and one of them may be waiting for the lock.
        std::shared_ptr<oboe::AudioStream> stream;
        {
            std::lock_guard<std::mutex> lock(streamMutex_);
            stream = std::move(stream_);
        }
        if (stream) {
            stream->stop();
            stream->close();
        }
    }

    // Synthesizes a sine burst with a 2 ms fade in/out (click-free) and arms it.
    void playTone(float freqHz, int32_t durationMs, float amplitude) {
        std::vector<float> buf(static_cast<size_t>(kSampleRate) * durationMs / 1000);
        const size_t fade = kSampleRate * 2 / 1000;
        for (size_t i = 0; i < buf.size(); ++i) {
            float env = 1.0f;
            if (i < fade) env = static_cast<float>(i) / fade;
            else if (i > buf.size() - fade) env = static_cast<float>(buf.size() - i) / fade;
            buf[i] = amplitude * env * std::sin(2.0f * kPi * freqHz * i / kSampleRate);
        }
        {
            std::lock_guard<std::mutex> lock(toneMutex_);
            tone_ = std::move(buf);
        }
        tonePos_.store(0, std::memory_order_release);
    }

    double latencyMs() {
        std::lock_guard<std::mutex> lock(streamMutex_);
        if (!stream_) return -1;
        auto result = stream_->calculateLatencyMillis();
        return result.error() == oboe::Result::OK ? result.value() : -1;
    }

private:
    // Call with streamMutex_ held.
    bool openStream() {
        oboe::AudioStreamBuilder builder;
        builder.setDirection(oboe::Direction::Output)
                ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
                ->setSharingMode(oboe::SharingMode::Exclusive)
                ->setUsage(oboe::Usage::Game) // lowest-latency mixer path
                ->setFormat(oboe::AudioFormat::Float)
                ->setChannelCount(1)
                ->setSampleRate(kSampleRate)
                ->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::Medium)
                ->setDataCallback(this)
                ->setErrorCallback(this);
        if (builder.openStream(stream_) != oboe::Result::OK) return false;
        return stream_->requestStart() == oboe::Result::OK;
    }

    std::mutex streamMutex_;
    std::shared_ptr<oboe::AudioStream> stream_;
    std::vector<float> tone_;
    std::mutex toneMutex_;
    std::atomic<int32_t> tonePos_{-1};
};

// ----------------------------------------------------------------- input ----

int64_t nowNanos(clockid_t clock) {
    timespec t{};
    clock_gettime(clock, &t);
    return static_cast<int64_t>(t.tv_sec) * 1000000000LL + t.tv_nsec;
}

class Recorder : public oboe::AudioStreamDataCallback, public oboe::AudioStreamErrorCallback {
public:
    oboe::DataCallbackResult onAudioReady(oboe::AudioStream *stream, void *audioData, int32_t numFrames) override {
        const auto *in = static_cast<const float *>(audioData);
        size_t head = head_.load(std::memory_order_relaxed);
        const size_t tail = tail_.load(std::memory_order_acquire);
        size_t room = (tail + kRingSize - head - 1) % kRingSize;
        const auto put = [&](float v) {
            ring_[head] = v;
            head = (head + 1) % kRingSize;
            --room;
        };
        // Frames that did not fit are replaced by silence once there is room again,
        // so a frame's position in the ring always says when it was captured.
        while (gap_ > 0 && room > 0) {
            put(0.0f);
            --gap_;
        }
        int32_t kept = 0;
        while (gap_ == 0 && kept < numFrames && room > 0) put(in[kept++]);
        if (kept < numFrames) {
            gap_ += numFrames - kept;
            lost_.fetch_add(numFrames - kept, std::memory_order_relaxed);
        }
        head_.store(head, std::memory_order_release);

        delivered_ += numFrames;
        if (delivered_ - stampedAt_ >= kSampleRate / 10) stamp(stream);
        return oboe::DataCallbackResult::Continue;
    }

    // The stream is gone for good: a headset was plugged in, or the system took the microphone.
    void onErrorAfterClose(oboe::AudioStream *, oboe::Result) override {
        failed_.store(true, std::memory_order_release);
    }

    bool start() {
        oboe::AudioStreamBuilder builder;
        builder.setDirection(oboe::Direction::Input)
                ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
                ->setFormat(oboe::AudioFormat::Float)
                ->setChannelCount(1)
                ->setSampleRate(kSampleRate)
                ->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::Medium)
                ->setInputPreset(oboe::InputPreset::Unprocessed) // no AGC/NS mangling the blast
                ->setDataCallback(this)
                ->setErrorCallback(this);
        if (builder.openStream(stream_) != oboe::Result::OK) return false;
        head_.store(0);
        tail_.store(0);
        gap_ = 0;
        delivered_ = 0;
        stampedAt_ = 0;
        lost_.store(0);
        failed_.store(false);
        {
            std::lock_guard<std::mutex> lock(stampMutex_);
            stampFrame_ = -1;
        }
        return stream_->requestStart() == oboe::Result::OK;
    }

    void stop() {
        if (stream_) {
            stream_->stop();
            stream_->close();
            stream_.reset();
        }
    }

    // Drains up to maxFrames into out; returns the number copied.
    int32_t read(float *out, int32_t maxFrames) {
        size_t tail = tail_.load(std::memory_order_relaxed);
        const size_t head = head_.load(std::memory_order_acquire);
        int32_t n = 0;
        while (tail != head && n < maxFrames) {
            out[n++] = ring_[tail];
            tail = (tail + 1) % kRingSize;
        }
        tail_.store(tail, std::memory_order_release);
        return n;
    }

    // {frame, when it was captured (elapsedRealtimeNanos), frames lost, failed}; frame -1 = not known yet.
    void status(int64_t out[4]) {
        std::lock_guard<std::mutex> lock(stampMutex_);
        out[0] = stampFrame_;
        out[1] = stampNanos_;
        out[2] = lost_.load(std::memory_order_relaxed);
        out[3] = failed_.load(std::memory_order_acquire) ? 1 : 0;
    }

private:
    // Notes when the newest delivered frame was captured. Runs in the audio callback, so it never waits.
    void stamp(oboe::AudioStream *stream) {
        auto ts = stream->getTimestamp(CLOCK_MONOTONIC);
        if (!ts) return;
        const int64_t framesAfter = stream->getFramesRead() - ts.value().position;
        const int64_t captured = ts.value().timestamp + framesAfter * 1000000000LL / kSampleRate;
        const int64_t now = nowNanos(CLOCK_MONOTONIC);
        // Kotlin's clock (BOOTTIME) also counts deep sleep; the two differ by a constant while the app is awake.
        const int64_t toBoot = nowNanos(CLOCK_BOOTTIME) - now;
        std::unique_lock<std::mutex> lock(stampMutex_, std::try_to_lock);
        if (!lock.owns_lock()) return;
        stampFrame_ = delivered_;
        stampNanos_ = std::min(captured, now) + toBoot;
        stampedAt_ = delivered_;
    }

    static constexpr size_t kRingSize = kSampleRate * 4; // 4 s of headroom
    float ring_[kRingSize]{};
    std::atomic<size_t> head_{0};
    std::atomic<size_t> tail_{0};
    std::shared_ptr<oboe::AudioStream> stream_;

    // Touched only by the audio callback while the stream runs.
    int64_t gap_ = 0;
    int64_t delivered_ = 0;
    int64_t stampedAt_ = 0;

    std::atomic<int64_t> lost_{0};
    std::atomic<bool> failed_{false};
    std::mutex stampMutex_;
    int64_t stampFrame_ = -1;
    int64_t stampNanos_ = 0;
};

TonePlayer gPlayer;
Recorder gRecorder;

} // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_proshottimer_audio_OboeAudioEngine_nativeOpenOutput(JNIEnv *, jobject) {
    return gPlayer.open() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_proshottimer_audio_OboeAudioEngine_nativeCloseOutput(JNIEnv *, jobject) {
    gPlayer.close();
}

JNIEXPORT void JNICALL
Java_com_proshottimer_audio_OboeAudioEngine_nativePlayTone(JNIEnv *, jobject, jfloat freqHz, jint durationMs, jfloat amplitude) {
    gPlayer.playTone(freqHz, durationMs, amplitude);
}

JNIEXPORT jdouble JNICALL
Java_com_proshottimer_audio_OboeAudioEngine_nativeOutputLatencyMs(JNIEnv *, jobject) {
    return gPlayer.latencyMs();
}

JNIEXPORT jboolean JNICALL
Java_com_proshottimer_audio_OboeAudioEngine_nativeStartCapture(JNIEnv *, jobject) {
    return gRecorder.start() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_proshottimer_audio_OboeAudioEngine_nativeStopCapture(JNIEnv *, jobject) {
    gRecorder.stop();
}

JNIEXPORT jint JNICALL
Java_com_proshottimer_audio_OboeAudioEngine_nativeReadCaptured(JNIEnv *env, jobject, jfloatArray out, jint maxFrames) {
    jfloat *buf = env->GetFloatArrayElements(out, nullptr);
    const int32_t n = gRecorder.read(buf, maxFrames);
    env->ReleaseFloatArrayElements(out, buf, 0);
    return n;
}

JNIEXPORT void JNICALL
Java_com_proshottimer_audio_OboeAudioEngine_nativeCaptureStatus(JNIEnv *env, jobject, jlongArray out) {
    int64_t status[4];
    gRecorder.status(status);
    jlong values[4];
    for (int i = 0; i < 4; ++i) values[i] = static_cast<jlong>(status[i]);
    env->SetLongArrayRegion(out, 0, 4, values);
}

JNIEXPORT jint JNICALL
Java_com_proshottimer_audio_OboeAudioEngine_nativeSampleRate(JNIEnv *, jobject) {
    return kSampleRate;
}

} // extern "C"
