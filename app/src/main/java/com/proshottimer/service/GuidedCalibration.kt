package com.proshottimer.service

import com.proshottimer.audio.AudioEngine
import com.proshottimer.domain.detection.Calibration
import com.proshottimer.domain.detection.DetectorConfig
import com.proshottimer.domain.detection.Onset
import com.proshottimer.domain.detection.OnsetDetector
import com.proshottimer.domain.detection.ShotCalibration
import com.proshottimer.domain.detection.ShotSelector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Listens for calibration, outside a session. Audio is measured as it arrives
 * and never stored. Run it in the actual range room, with the phone where it
 * will lie: the result is only as good as the place it came from.
 */
class GuidedCalibration(private val engine: AudioEngine) {

    sealed class Outcome {
        data class Ready(val noiseFloor: Float, val sensitivity: Float, val usualLevel: Float) : Outcome()
        data object NoMicrophone : Outcome()
        data object TooFew : Outcome()
        data object TooQuiet : Outcome()
        data object Uneven : Outcome()
    }

    /** Ambient noise floor over [AMBIENT_MS], or null when the microphone is not available. */
    suspend fun ambientFloor(): Float? = capturing { measureAmbient() }

    /** Ambient first, then [ShotCalibration.SHOTS] shots; [onHeard] gets the running count. */
    suspend fun fromShots(dryFire: Boolean, onHeard: suspend (Int) -> Unit): Outcome = capturing {
        val floor = measureAmbient() ?: return@capturing null
        withContext(Dispatchers.Main) { onHeard(0) }
        val shots = listenForShots(floor, dryFire) { withContext(Dispatchers.Main) { onHeard(it) } }
        if (shots.size < ShotCalibration.SHOTS) return@capturing Outcome.TooFew
        when (val result = ShotCalibration.evaluate(shots, floor, dryFire)) {
            is ShotCalibration.Result.Ready -> Outcome.Ready(floor, result.sensitivity, result.usualLevel)
            ShotCalibration.Result.TooQuiet -> Outcome.TooQuiet
            ShotCalibration.Result.Uneven -> Outcome.Uneven
        }
    } ?: Outcome.NoMicrophone

    private suspend fun measureAmbient(): Float? {
        val wanted = engine.sampleRate * AMBIENT_MS / 1000
        val heard = ArrayList<FloatArray>()
        forEachChunk(AMBIENT_MS + GRACE_MS) { chunk ->
            heard += chunk
            heard.sumOf { it.size } < wanted
        }
        if (heard.isEmpty()) return null
        val all = FloatArray(heard.sumOf { it.size })
        var at = 0
        for (chunk in heard) {
            chunk.copyInto(all, at)
            at += chunk.size
        }
        return if (all.size < engine.sampleRate / 10) null else Calibration.noiseFloor(all, engine.sampleRate)
    }

    private suspend fun listenForShots(floor: Float, dryFire: Boolean, onHeard: suspend (Int) -> Unit): List<Onset> {
        val sensitivity = ShotCalibration.LISTENING_SENSITIVITY
        val config = if (dryFire) {
            DetectorConfig.dryFire(engine.sampleRate, sensitivity, floor)
        } else {
            DetectorConfig.liveFire(engine.sampleRate, sensitivity, floor)
        }
        val detector = OnsetDetector(config)
        val sounds = mutableListOf<Onset>()
        var shots = emptyList<Onset>()
        var framesHeard = 0L
        forEachChunk(SHOTS_TIMEOUT_MS) { chunk ->
            framesHeard += chunk.size
            sounds += detector.process(chunk)
            val now = ShotSelector.separate(sounds, SEPARATE_MS)
            if (now.size != shots.size) onHeard(minOf(now.size, ShotCalibration.SHOTS))
            shots = now
            // The last shot is final once nothing louder can replace it.
            val heardMs = framesHeard * 1000 / engine.sampleRate
            shots.size < ShotCalibration.SHOTS || heardMs - shots[ShotCalibration.SHOTS - 1].timeMs < SEPARATE_MS
        }
        return shots.take(ShotCalibration.SHOTS)
    }

    /** Feeds captured audio to [use] until it returns false or [timeoutMs] is over. */
    private suspend fun forEachChunk(timeoutMs: Int, use: suspend (FloatArray) -> Boolean) {
        val buf = FloatArray(engine.sampleRate / 10)
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (System.nanoTime() < deadline) {
            val n = engine.readCaptured(buf)
            if (n > 0 && !use(buf.copyOf(n))) return
            if (n < buf.size) delay(20)
        }
    }

    private suspend fun <T> capturing(block: suspend () -> T?): T? = withContext(Dispatchers.Default) {
        if (!engine.startCapture()) return@withContext null
        try {
            block()
        } finally {
            engine.stopCapture()
        }
    }

    private companion object {
        const val AMBIENT_MS = 2_000
        const val GRACE_MS = 1_000
        const val SHOTS_TIMEOUT_MS = 60_000

        /** Longer than any echo or target impact; the shooter is asked for a second between shots. */
        const val SEPARATE_MS = 500
    }
}
