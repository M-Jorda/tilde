package fr.mel.tilde.data

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import uniffi.tilde_core.Drill
import uniffi.tilde_core.LtMatch

/** A verified AI explanation of one fault. */
data class Explanation(val explanation: String, val correctedSentence: String, val example: String)

/** A verified AI opinion on a recording: a summary and comments on some words. */
data class Pronunciation(val summary: String, val words: List<Pair<String, String>>)

/** Client of the PC service (server/). Must be called off the main thread. */
class Api(private val baseUrl: String, private val accessKey: String, private val geminiKey: String) {
    fun check(language: String, text: String): List<LtMatch> {
        val body = JSONObject().put("language", language).put("text", text)
        return parse(call("/check", body).getJSONArray("matches"))
    }

    /** Null when no verified answer could be produced. */
    fun explain(body: JSONObject): Explanation? = parseExplanation(call("/explain", body, AI_TIMEOUT))

    fun exercises(body: JSONObject): List<Drill> {
        val result = call("/exercises", body, AI_TIMEOUT).optJSONObject("result") ?: return emptyList()
        val list = result.getJSONArray("exercises")
        return (0 until list.length()).map { i ->
            val e = list.getJSONObject(i)
            Drill(e.getString("prompt"), e.getString("answer"), e.getString("hint"))
        }
    }

    /** Sends a WAV recording; returns the verified opinion as received, or null. */
    fun pronunciation(language: String, sentence: String, wav: ByteArray): JSONObject? {
        val body = JSONObject().put("language", language).put("sentence", sentence)
            .put("audio_base64", Base64.getEncoder().encodeToString(wav))
        return call("/pronunciation", body, AI_TIMEOUT).optJSONObject("result")
    }

    /** One line describing what the service can do. */
    fun status(): String {
        val lt = call("/health").getBoolean("languagetool")
        val ai = call("/ai/status").getJSONArray("providers")
        val names = (0 until ai.length()).joinToString(", ") { ai.getString(it) }
        return "Correcteur : ${if (lt) "prêt" else "arrêté"} · IA : ${names.ifEmpty { "aucune" }}"
    }

    private fun call(path: String, body: JSONObject? = null, timeout: Int = 20_000): JSONObject {
        if (baseUrl.isEmpty()) throw IOException("aucun serveur configuré")
        val conn = URL("$baseUrl$path").openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 5000
            conn.readTimeout = timeout
            if (accessKey.isNotEmpty()) conn.setRequestProperty("X-Tilde-Key", accessKey)
            if (geminiKey.isNotEmpty() && protectsKey(baseUrl)) conn.setRequestProperty("X-Gemini-Key", geminiKey)
            if (body != null) {
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            // A proxy in front of a stopped service answers 502 or 503: same as unreachable.
            val code = conn.responseCode
            if (code == 502 || code == 503) throw IOException("Service : HTTP $code")
            if (code != 200) error("Service : HTTP $code")
            return JSONObject(conn.inputStream.bufferedReader(Charsets.UTF_8).readText())
        } finally {
            conn.disconnect()
        }
    }

    private fun parse(arr: JSONArray): List<LtMatch> = (0 until arr.length()).map { i ->
        val m = arr.getJSONObject(i)
        val reps = m.getJSONArray("replacements")
        LtMatch(
            offset = m.getInt("offset").toUInt(),
            length = m.getInt("length").toUInt(),
            message = m.getString("message"),
            ruleId = m.getString("rule_id"),
            category = m.getString("category"),
            replacements = (0 until reps.length()).map { reps.getString(it) },
        )
    }

    companion object {
        private const val AI_TIMEOUT = 200_000

        /** A personal key never travels in clear: HTTPS, or the emulator's own host. */
        fun protectsKey(url: String) = url.startsWith("https://") || url.startsWith("http://10.0.2.2")

        fun parsePronunciation(r: JSONObject): Pronunciation {
            val words = r.getJSONArray("words")
            return Pronunciation(
                r.getString("summary"),
                (0 until words.length()).map { words.getJSONObject(it).run { getString("word") to getString("comment") } },
            )
        }

        fun parseExplanation(response: JSONObject): Explanation? {
            val r = response.optJSONObject("result") ?: return null
            return Explanation(r.getString("explanation"), r.getString("corrected_sentence"), r.getString("example"))
        }
    }
}
