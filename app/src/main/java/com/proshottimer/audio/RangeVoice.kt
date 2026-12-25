package com.proshottimer.audio

import android.content.Context
import android.content.res.Configuration
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import com.proshottimer.R
import com.proshottimer.service.RangeCommand
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Speaks the range commands with the phone's own voice, in the app's language.
 *
 * Only voices stored on the phone are used, so the app stays offline and a
 * command never waits for a network. Without such a voice [say] does nothing.
 *
 * @param language the app's language setting: "system", "en" or "pl".
 */
class RangeVoice(context: Context, language: String) {

    enum class Status { STARTING, READY, MISSING }

    private val locale = Locale.forLanguageTag(if (language == "system") systemLanguage() else language)
    private val words = context.createConfigurationContext(
        Configuration(context.resources.configuration).apply { setLocale(locale) },
    ).resources

    private val _status = MutableStateFlow(Status.STARTING)
    val status: StateFlow<Status> = _status.asStateFlow()

    // The answer can arrive before the constructor returns, so it is looked at afterwards.
    private val engine: TextToSpeech = TextToSpeech(context) { result ->
        Handler(Looper.getMainLooper()).post { prepare(result) }
    }

    private fun prepare(result: Int) {
        val voice = if (result == TextToSpeech.SUCCESS) {
            // Some speech engines throw here instead of answering with an empty list.
            runCatching { engine.voices }.getOrNull().orEmpty().filter {
                it.locale.language == locale.language && !it.isNetworkConnectionRequired &&
                    TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features
            }.maxByOrNull { it.quality }
        } else {
            null
        }
        if (voice == null || engine.setVoice(voice) != TextToSpeech.SUCCESS) {
            _status.value = Status.MISSING
            return
        }
        // The same volume control and audio focus as the tones.
        engine.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        _status.value = Status.READY
    }

    /** @return false when nothing will be heard, so that a tone can take its place. */
    fun say(command: RangeCommand): Boolean {
        if (_status.value != Status.READY) return false
        val text = words.getString(
            when (command) {
                RangeCommand.LOAD -> R.string.command_load
                RangeCommand.ATTENTION -> R.string.command_attention
                RangeCommand.UNLOAD -> R.string.command_unload
            },
        )
        return engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, command.name) == TextToSpeech.SUCCESS
    }

    fun hush() {
        if (_status.value == Status.READY) engine.stop()
    }

    fun close() = engine.shutdown()

    private companion object {
        fun systemLanguage(): String = if (Locale.getDefault().language == "pl") "pl" else "en"
    }
}
