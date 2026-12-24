package com.xnotes.tube

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Reads captions out with the device's own voices. [onSpeaking] says when a voice starts and when it
 * falls silent, so the video can be turned down under it.
 */
internal class TubeVoice(
    context: Context,
    private val onSpeaking: (Boolean) -> Unit,
    private val onProblem: (String) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var ready = false

    /** The language the engine is set to, and whether it has a voice for it. */
    private var tongue = ""
    private var able = false

    /** The lines handed to the engine and not read to their end yet. */
    private val waiting = LinkedHashSet<String>()
    private var lines = 0

    private val engine = TextToSpeech(context.applicationContext) { status -> main.post { started(status) } }

    private fun started(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            onProblem("This device has no text-to-speech engine to dub with.")
            return
        }
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) = Unit
            override fun onDone(id: String?) = over(id)
            override fun onStop(id: String?, interrupted: Boolean) = over(id)
            override fun onError(id: String?, errorCode: Int) = over(id)

            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) = over(id)
        })
        ready = true
    }

    // The engine calls from its own thread.
    private fun over(id: String?) {
        main.post { if (waiting.remove(id) && waiting.isEmpty()) onSpeaking(false) }
    }

    /** Reads [text] out after the line before it: faster when it is late, and in its place when it is very late. */
    fun say(text: String, language: CaptionLanguage, speed: Float) {
        if (!ready) return
        if (tongue != language.code) {
            tongue = language.code
            able = engine.setLanguage(Locale.forLanguageTag(language.code)) >= TextToSpeech.LANG_AVAILABLE
            if (!able) onProblem("This device has no ${language.label} voice. Add one in Android's text-to-speech settings.")
        }
        if (!able) return
        val drop = waiting.size > 1
        if (drop) waiting.clear()
        engine.setSpeechRate(speed * if (waiting.isEmpty()) 1f else HURRY)
        val id = "line-${lines++}"
        waiting += id
        if (engine.speak(text, if (drop) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, id) == TextToSpeech.SUCCESS) onSpeaking(true) else waiting -= id
    }

    fun hush() {
        if (waiting.isEmpty()) return
        waiting.clear()
        engine.stop()
        onSpeaking(false)
    }

    fun close() {
        hush()
        engine.shutdown()
    }

    private companion object {
        const val HURRY = 1.3f
    }
}
