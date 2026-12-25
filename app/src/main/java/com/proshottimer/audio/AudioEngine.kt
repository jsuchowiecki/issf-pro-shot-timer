package com.proshottimer.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.media.MediaRecorder
import android.util.Log
import kotlin.math.PI
import kotlin.math.sin

/**
 * Low-latency audio abstraction. [OboeAudioEngine] (native, AAudio/OpenSL via
 * Oboe) is the primary implementation; [JavaAudioEngine] is an automatic
 * fallback (AudioTrack/AudioRecord in low-latency mode) so the app still works
 * on emulators or if the native lib fails to load. Neither is a timing
 * reference - cues are scheduled on the monotonic clock and the screen is the
 * authoritative signal.
 */
interface AudioEngine {
    /**
     * @property frame a position in the captured audio, counted from [startCapture], or -1 when unknown.
     * @property atNanos when that frame was captured, on the clock of SystemClock.elapsedRealtimeNanos().
     * @property lostFrames frames dropped because they were not read in time; silence takes their place.
     * @property failed the stream is gone (another device was plugged in, the microphone was taken away).
     */
    class CaptureStatus(val frame: Long, val atNanos: Long, val lostFrames: Long, val failed: Boolean)

    val sampleRate: Int
    fun openOutput(): Boolean
    fun closeOutput()
    /** Fire-and-forget short cue tone; must return immediately. */
    fun playTone(freqHz: Float, durationMs: Int, amplitude: Float)
    /** Reported output latency in ms, or null if unknown. */
    fun outputLatencyMs(): Double?
    fun startCapture(): Boolean
    fun stopCapture()
    /** Drains captured mono float frames; returns count written into [out]. */
    fun readCaptured(out: FloatArray): Int
    fun captureStatus(): CaptureStatus

    companion object {
        /** Loads the Oboe engine, falling back to the Java engine. */
        fun create(): AudioEngine = try {
            System.loadLibrary("shottimer_audio")
            OboeAudioEngine()
        } catch (e: UnsatisfiedLinkError) {
            Log.w("AudioEngine", "Native audio unavailable, using Java fallback", e)
            JavaAudioEngine()
        }
    }
}

class OboeAudioEngine : AudioEngine {
    override val sampleRate: Int get() = nativeSampleRate()
    override fun openOutput() = nativeOpenOutput()
    override fun closeOutput() = nativeCloseOutput()
    override fun playTone(freqHz: Float, durationMs: Int, amplitude: Float) =
        nativePlayTone(freqHz, durationMs, amplitude)
    override fun outputLatencyMs(): Double? = nativeOutputLatencyMs().takeIf { it >= 0 }
    override fun startCapture() = nativeStartCapture()
    override fun stopCapture() = nativeStopCapture()
    override fun readCaptured(out: FloatArray) = nativeReadCaptured(out, out.size)
    override fun captureStatus(): AudioEngine.CaptureStatus {
        val s = LongArray(4)
        nativeCaptureStatus(s)
        return AudioEngine.CaptureStatus(frame = s[0], atNanos = s[1], lostFrames = s[2], failed = s[3] != 0L)
    }

    private external fun nativeOpenOutput(): Boolean
    private external fun nativeCloseOutput()
    private external fun nativePlayTone(freqHz: Float, durationMs: Int, amplitude: Float)
    private external fun nativeOutputLatencyMs(): Double
    private external fun nativeStartCapture(): Boolean
    private external fun nativeStopCapture()
    private external fun nativeReadCaptured(out: FloatArray, maxFrames: Int): Int
    private external fun nativeCaptureStatus(out: LongArray)
    private external fun nativeSampleRate(): Int
}

/** Fallback engine: static AudioTrack in low-latency mode, AudioRecord capture. */
class JavaAudioEngine : AudioEngine {
    override val sampleRate = 48_000
    private var record: AudioRecord? = null
    private val timestamp = AudioTimestamp()
    @Volatile
    private var failed = false

    override fun openOutput() = true
    override fun closeOutput() {}

    override fun playTone(freqHz: Float, durationMs: Int, amplitude: Float) {
        val samples = ShortArray(sampleRate * durationMs / 1000)
        val fade = sampleRate * 2 / 1000
        for (i in samples.indices) {
            val env = when {
                i < fade -> i.toFloat() / fade
                i > samples.size - fade -> (samples.size - i).toFloat() / fade
                else -> 1f
            }
            samples[i] = (amplitude * env * sin(2.0 * PI * freqHz * i / sampleRate) * Short.MAX_VALUE).toInt().toShort()
        }
        // FLAG_LOW_LATENCY has no non-deprecated replacement; it's still the
        // documented way to request the low-latency output path pre-Oboe.
        @Suppress("DEPRECATION")
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_GAME)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .setFlags(AudioAttributes.FLAG_LOW_LATENCY)
            .build()
        val track = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(samples.size * 2)
            .build()
        track.write(samples, 0, samples.size)
        track.play()
        // Static one-shot: release shortly after it finishes.
        track.setNotificationMarkerPosition(samples.size)
        track.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
            override fun onMarkerReached(t: AudioTrack?) { t?.release() }
            override fun onPeriodicNotification(t: AudioTrack?) {}
        })
    }

    override fun outputLatencyMs(): Double? = null

    override fun startCapture(): Boolean {
        val minBuf = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        if (minBuf <= 0) return false
        return try {
            val r = AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.UNPROCESSED)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .build(),
                )
                .setBufferSizeInBytes(minBuf * 4)
                .build()
            r.startRecording()
            record = r
            failed = false
            r.recordingState == AudioRecord.RECORDSTATE_RECORDING
        } catch (e: Exception) {
            Log.w("AudioEngine", "Capture unavailable", e)
            false
        }
    }

    override fun stopCapture() {
        record?.run { stop(); release() }
        record = null
    }

    override fun readCaptured(out: FloatArray): Int {
        val r = record ?: return 0
        val n = r.read(out, 0, out.size, AudioRecord.READ_NON_BLOCKING)
        if (n < 0) failed = true
        return if (n > 0) n else 0
    }

    override fun captureStatus(): AudioEngine.CaptureStatus {
        val known = record?.getTimestamp(timestamp, AudioTimestamp.TIMEBASE_BOOTTIME) == AudioRecord.SUCCESS
        return AudioEngine.CaptureStatus(
            frame = if (known) timestamp.framePosition else -1,
            atNanos = timestamp.nanoTime,
            lostFrames = 0,
            failed = failed,
        )
    }
}

/**
 * The two cue tones: clearly different from each other, both short, sharp and
 * high-frequency to punch through hearing protection leakage.
 */
object CueTones {
    const val OPEN_FREQ_HZ = 2_400f
    const val OPEN_MS = 80
    const val CLOSE_FREQ_HZ = 1_000f

    /**
     * Deliberately short: the close tone overlaps the start of the OT window,
     * and every millisecond of tone is a millisecond of shot detection blanked
     * out (see CueToneBlanking.CLOSE_BLANK_MS).
     */
    const val CLOSE_MS = 120
    const val PREP_FREQ_HZ = 1_600f
    const val PREP_MS = 60
    const val AMPLITUDE = 0.95f
}

/** True when audio is currently routed to a Bluetooth device (latency warning). */
fun AudioManager.isBluetoothAudioActive(): Boolean =
    getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
        it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            it.type == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET ||
            it.type == android.media.AudioDeviceInfo.TYPE_BLE_SPEAKER
    }
