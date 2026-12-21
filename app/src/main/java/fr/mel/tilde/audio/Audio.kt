package fr.mel.tilde.audio

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.concurrent.thread

private fun locale(language: String) = if (language == "es") Locale("es", "ES") else Locale.UK

/** Android speech synthesis. Call [close] when leaving the screen. */
class Voice(context: Context) {
    private var ready = false
    private val tts = TextToSpeech(context.applicationContext) { ready = it == TextToSpeech.SUCCESS }

    /** False when no voice can read this language. */
    fun say(language: String, text: String): Boolean {
        if (!ready || tts.setLanguage(locale(language)) < TextToSpeech.LANG_AVAILABLE) return false
        return tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "tilde") == TextToSpeech.SUCCESS
    }

    fun close() = tts.shutdown()
}

/** Android speech recognition, one sentence at a time. Main thread only. */
class Listener(private val context: Context) {
    private var recognizer: SpeechRecognizer? = null

    fun listen(language: String, onResult: (String) -> Unit, onError: (String) -> Unit) {
        close()
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onError("Pas de reconnaissance vocale sur ce téléphone.")
            return
        }
        recognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onResults(results: Bundle) {
                    val best = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (best == null) onError("Rien entendu.") else onResult(best)
                }
                override fun onError(error: Int) = onError("Rien reconnu (code $error).")
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale(language).toLanguageTag()),
            )
        }
    }

    fun close() {
        recognizer?.destroy()
        recognizer = null
    }
}

private const val RATE = 16_000
private const val MAX_SECONDS = 30

/** Records 16 kHz mono PCM in memory; [stop] returns it as a WAV file. */
class Recorder {
    @Volatile private var running = false
    private var worker: Thread? = null
    private val pcm = ByteArrayOutputStream()

    /** The caller must hold RECORD_AUDIO. */
    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return false
        val record = AudioRecord(
            MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, min * 2,
        )
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return false
        }
        pcm.reset()
        running = true
        record.startRecording()
        worker = thread {
            val buffer = ByteArray(min)
            while (running && pcm.size() < RATE * 2 * MAX_SECONDS) {
                val n = record.read(buffer, 0, buffer.size)
                if (n <= 0) break
                pcm.write(buffer, 0, n)
            }
            record.stop()
            record.release()
        }
        return true
    }

    fun stop(): ByteArray {
        running = false
        worker?.join()
        worker = null
        return wav(pcm.toByteArray())
    }

    private fun wav(data: ByteArray): ByteArray {
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()).putInt(36 + data.size).put("WAVE".toByteArray())
        h.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
        h.putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16)
        h.put("data".toByteArray()).putInt(data.size)
        return h.array() + data
    }
}
