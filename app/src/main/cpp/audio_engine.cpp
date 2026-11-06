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
// Neither stream is ever used as a timing reference: the schedule runs on
// SystemClock.elapsedRealtimeNanos() in Kotlin, and the visual cue is authoritative.

#include <jni.h>
#include <oboe/Oboe.h>
#include <atomic>
#include <cmath>
#include <cstring>
#include <memory>
#include <mutex>
#include <vector>

namespace {

constexpr int32_t kSampleRate = 48000;
constexpr float kPi = 3.14159265358979f;

// ---------------------------------------------------------------- output ----

class TonePlayer : public oboe::AudioStreamDataCallback {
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

    bool open() {
        oboe::AudioStreamBuilder builder;
        builder.setDirection(oboe::Direction::Output)
                ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
                ->setSharingMode(oboe::SharingMode::Exclusive)
                ->setUsage(oboe::Usage::Game) // lowest-latency mixer path
                ->setFormat(oboe::AudioFormat::Float)
                ->setChannelCount(1)
                ->setSampleRate(kSampleRate)
                ->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::Medium)
                ->setDataCallback(this);
        if (builder.openStream(stream_) != oboe::Result::OK) return false;
        return stream_->requestStart() == oboe::Result::OK;
    }

    void close() {
        if (stream_) {
            stream_->stop();
            stream_->close();
            stream_.reset();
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
        if (!stream_) return -1;
        auto result = stream_->calculateLatencyMillis();
        return result.error() == oboe::Result::OK ? result.value() : -1;
    }

private:
    std::shared_ptr<oboe::AudioStream> stream_;
    std::vector<float> tone_;
    std::mutex toneMutex_;
    std::atomic<int32_t> tonePos_{-1};
};

// ----------------------------------------------------------------- input ----

class Recorder : public oboe::AudioStreamDataCallback {
public:
    oboe::DataCallbackResult onAudioReady(oboe::AudioStream *, void *audioData, int32_t numFrames) override {
        const auto *in = static_cast<const float *>(audioData);
        size_t head = head_.load(std::memory_order_relaxed);
        const size_t tail = tail_.load(std::memory_order_acquire);
        for (int32_t i = 0; i < numFrames; ++i) {
            const size_t next = (head + 1) % kRingSize;
            if (next == tail) break; // full: drop newest; the detector tolerates gaps
            ring_[head] = in[i];
            head = next;
        }
        head_.store(head, std::memory_order_release);
        return oboe::DataCallbackResult::Continue;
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
                ->setDataCallback(this);
        if (builder.openStream(stream_) != oboe::Result::OK) return false;
        head_.store(0);
        tail_.store(0);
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

private:
    static constexpr size_t kRingSize = kSampleRate * 4; // 4 s of headroom
    float ring_[kRingSize]{};
    std::atomic<size_t> head_{0};
    std::atomic<size_t> tail_{0};
    std::shared_ptr<oboe::AudioStream> stream_;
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

JNIEXPORT jint JNICALL
Java_com_proshottimer_audio_OboeAudioEngine_nativeSampleRate(JNIEnv *, jobject) {
    return kSampleRate;
}

} // extern "C"
