package fr.mel.tilde.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject
import uniffi.tilde_core.CardState
import uniffi.tilde_core.Drill
import uniffi.tilde_core.LtMatch
import uniffi.tilde_core.newCard
import uniffi.tilde_core.parseBank

data class SavedFault(
    val id: Long,
    val language: String,
    val category: String,
    val quoted: String,
    val suggestion: String?,
    val message: String,
    val ruleId: String,
    val createdAt: Long,
)

/** An exercise under spaced repetition. `id` is 0 while it has never been reviewed. */
data class StudyCard(
    val id: Long,
    val language: String,
    /** "fault", "bank", "conj", "vocab" or "ai". */
    val source: String,
    val prompt: String,
    val answer: String,
    val hint: String,
    val state: CardState,
)

/** Local persistence: declared levels, server URL, fault notebook and cards (SQLite, no extra dependency). */
class Store(context: Context) : SQLiteOpenHelper(context, "tilde.db", null, 5) {
    private val prefs = context.getSharedPreferences("tilde", Context.MODE_PRIVATE)
    private val filesDir = context.filesDir

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE error_instance (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                language TEXT NOT NULL, category TEXT NOT NULL, quoted TEXT NOT NULL,
                suggestion TEXT, message TEXT NOT NULL, rule_id TEXT NOT NULL,
                created_at INTEGER NOT NULL)""",
        )
        createStudyTables(db)
        createAiTables(db)
        createAudioTable(db)
        upgradeToV5(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        if (old < 2) createStudyTables(db)
        if (old < 3) createAiTables(db)
        if (old < 4) createAudioTable(db)
        if (old < 5) upgradeToV5(db)
    }

    /** The queue now holds every kind of AI request; recordings are kept. */
    private fun upgradeToV5(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE ai_job RENAME TO ai_job_v4")
        db.execSQL("CREATE TABLE ai_job (kind TEXT NOT NULL, payload TEXT NOT NULL, PRIMARY KEY (kind, payload))")
        db.execSQL("INSERT INTO ai_job SELECT 'explain', request FROM ai_job_v4")
        db.execSQL("DROP TABLE ai_job_v4")
        db.execSQL(
            "CREATE TABLE recording (language TEXT NOT NULL, sentence TEXT NOT NULL, judgement TEXT, " +
                "PRIMARY KEY (language, sentence))",
        )
    }

    private fun createAudioTable(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE audio_attempt (id INTEGER PRIMARY KEY AUTOINCREMENT, language TEXT NOT NULL, " +
                "sentence TEXT NOT NULL, missed TEXT NOT NULL, at INTEGER NOT NULL)",
        )
    }

    /** `missed` are the expected words the recogniser did not hear. */
    fun addAudioAttempt(language: String, sentence: String, missed: List<String>) {
        writableDatabase.insert("audio_attempt", null, ContentValues().apply {
            put("language", language); put("sentence", sentence)
            put("missed", missed.joinToString(" ")); put("at", System.currentTimeMillis())
        })
    }

    /** Words missed in the last attempts, one entry per miss. */
    fun recentMissedWords(language: String): List<String> =
        readableDatabase.rawQuery(
            "SELECT missed FROM audio_attempt WHERE language = ? ORDER BY id DESC LIMIT 40", arrayOf(language),
        ).use { c ->
            buildList { while (c.moveToNext()) addAll(c.getString(0).split(' ').filter { it.isNotEmpty() }) }
        }

    private fun createAiTables(db: SQLiteDatabase) {
        // Answers cached for offline use, and requests waiting for the service.
        db.execSQL("CREATE TABLE explanation (request TEXT PRIMARY KEY, response TEXT NOT NULL)")
        db.execSQL("CREATE TABLE ai_job (request TEXT PRIMARY KEY)")
    }

    var accessKey: String
        get() = prefs.getString("access_key", "")!!
        set(v) = prefs.edit().putString("access_key", v.trim()).apply()

    /** The user's own Gemini key, kept in the app's private preferences. */
    var geminiKey: String
        get() = prefs.getString("gemini_key", "")!!
        set(v) = prefs.edit().putString("gemini_key", v.trim()).apply()

    fun api() = Api(serverUrl, accessKey, geminiKey)

    /** The service first; Gemini with the user's key when no service answers. */
    private fun <T> serverOrGemini(server: (Api) -> T, direct: (Gemini) -> T): T = try {
        server(api())
    } catch (e: IOException) {
        if (geminiKey.isEmpty()) throw e
        direct(Gemini(geminiKey))
    }

    /** Faults of a text, and whether Gemini found them for lack of a service. Off the main thread. */
    fun check(language: String, text: String): Pair<List<LtMatch>, Boolean> = serverOrGemini(
        { it.check(language, text) to false },
        { it.check(language, text) to true },
    )

    fun cachedExplanation(request: String): Explanation? =
        readableDatabase.rawQuery("SELECT response FROM explanation WHERE request = ?", arrayOf(request)).use { c ->
            if (c.moveToFirst()) Api.parseExplanation(JSONObject(c.getString(0))) else null
        }

    fun pendingJobs(): List<Pair<String, String>> =
        readableDatabase.rawQuery("SELECT kind, payload FROM ai_job", null).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0) to c.getString(1)) }
        }

    // The three AI requests below run off the main thread. When the service is unreachable they
    // are queued, and the queue is emptied after the next request that reaches it.

    /** A verified explanation, from the cache when possible. */
    fun explain(request: String): Explanation? =
        cachedExplanation(request) ?: queued("explain", request) { runExplain(request) }

    /** Adds verified exercises as cards and returns how many. */
    fun prepareExercises(language: String, faults: List<String>): Int {
        val payload = JSONObject().put("language", language).put("faults", JSONArray(faults)).toString()
        return queued("exercises", payload) { runExercises(payload) }
    }

    /** Opinion on the saved recording of a sentence. */
    fun reviewRecording(language: String, sentence: String): Pronunciation? {
        val payload = JSONObject().put("language", language).put("sentence", sentence).toString()
        return queued("pronunciation", payload) { runPronunciation(payload) }
    }

    private fun <T> queued(kind: String, payload: String, run: () -> T): T {
        val result = try {
            run()
        } catch (e: IOException) {
            writableDatabase.insertWithOnConflict(
                "ai_job", null,
                ContentValues().apply { put("kind", kind); put("payload", payload) },
                SQLiteDatabase.CONFLICT_IGNORE,
            )
            throw e
        }
        deleteJob(kind, payload)
        flush()
        return result
    }

    private fun flush() {
        for ((kind, payload) in pendingJobs()) {
            try {
                when (kind) {
                    "explain" -> runExplain(payload)
                    "exercises" -> runExercises(payload)
                    "pronunciation" -> runPronunciation(payload)
                }
            } catch (e: IOException) {
                return // still unreachable: keep the rest
            } catch (e: Exception) {
                // A request the service refuses would fail forever: drop it.
            }
            deleteJob(kind, payload)
        }
    }

    private fun deleteJob(kind: String, payload: String) {
        writableDatabase.delete("ai_job", "kind = ? AND payload = ?", arrayOf(kind, payload))
    }

    private fun runExplain(request: String): Explanation? {
        val answer = serverOrGemini(
            { it.explain(JSONObject(request)) },
            { it.explain(JSONObject(request)) },
        ) ?: return null
        val response = JSONObject().put(
            "result",
            JSONObject().put("explanation", answer.explanation)
                .put("corrected_sentence", answer.correctedSentence).put("example", answer.example),
        )
        writableDatabase.insertWithOnConflict(
            "explanation", null,
            ContentValues().apply { put("request", request); put("response", response.toString()) },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
        return answer
    }

    private fun runExercises(payload: String): Int {
        val body = JSONObject(payload)
        val new = serverOrGemini({ it.exercises(body) }, { it.exercises(body) })
        new.forEach { addCard(body.getString("language"), "ai", it.prompt, it.answer, it.hint) }
        return new.size
    }

    private fun runPronunciation(payload: String): Pronunciation? {
        val body = JSONObject(payload)
        val language = body.getString("language")
        val sentence = body.getString("sentence")
        val file = recordingFile(language, sentence)
        if (!file.exists()) return null
        val wav = file.readBytes()
        val result = serverOrGemini(
            { it.pronunciation(language, sentence, wav) },
            { it.pronunciation(language, sentence, wav) },
        ) ?: return null
        writableDatabase.update(
            "recording", ContentValues().apply { put("judgement", result.toString()) },
            "language = ? AND sentence = ?", arrayOf(language, sentence),
        )
        return Api.parsePronunciation(result)
    }

    /** One recording per sentence: a new one replaces the previous one and its judgement. */
    fun recordingFile(language: String, sentence: String) =
        File(filesDir, "audio/$language-${sentence.hashCode()}.wav")

    fun saveRecording(language: String, sentence: String, wav: ByteArray) {
        recordingFile(language, sentence).apply { parentFile?.mkdirs() }.writeBytes(wav)
        writableDatabase.insertWithOnConflict(
            "recording", null,
            ContentValues().apply { put("language", language); put("sentence", sentence) },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    fun judgement(language: String, sentence: String): Pronunciation? =
        readableDatabase.rawQuery(
            "SELECT judgement FROM recording WHERE language = ? AND sentence = ?", arrayOf(language, sentence),
        ).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) Api.parsePronunciation(JSONObject(c.getString(0))) else null
        }

    private fun bankFile(language: String) = File(filesDir, "banks/$language.tsv")

    /** Exercises imported by the user, on top of the built-in bank. */
    fun importedDrills(language: String): List<Drill> =
        bankFile(language).takeIf { it.exists() }?.let { parseBank(it.readText()) }.orEmpty()

    /** Returns the number of valid exercises read; nothing is kept when there is none. */
    fun importBank(language: String, data: String): Int {
        val count = parseBank(data).size
        if (count > 0) bankFile(language).apply { parentFile?.mkdirs() }.appendText(data.trimEnd() + "\n")
        return count
    }

    private fun createStudyTables(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE card (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                language TEXT NOT NULL, source TEXT NOT NULL,
                prompt TEXT NOT NULL, answer TEXT NOT NULL, hint TEXT NOT NULL,
                due INTEGER NOT NULL, stability REAL NOT NULL, difficulty REAL NOT NULL,
                elapsed_days INTEGER NOT NULL, scheduled_days INTEGER NOT NULL,
                reps INTEGER NOT NULL, lapses INTEGER NOT NULL, state INTEGER NOT NULL,
                last_review INTEGER NOT NULL,
                UNIQUE (language, prompt, answer))""",
        )
        db.execSQL("CREATE TABLE review (id INTEGER PRIMARY KEY AUTOINCREMENT, card_id INTEGER NOT NULL, correct INTEGER NOT NULL, at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE used_word (language TEXT NOT NULL, word TEXT NOT NULL, PRIMARY KEY (language, word))")
    }

    /** Inserts a card due now; an identical exercise keeps its existing schedule. */
    fun addCard(language: String, source: String, prompt: String, answer: String, hint: String) {
        val card = StudyCard(0, language, source, prompt, answer, hint, newCard(System.currentTimeMillis()))
        writableDatabase.insertWithOnConflict("card", null, values(card), SQLiteDatabase.CONFLICT_IGNORE)
    }

    /** Records an answer and the new schedule, inserting the card on its first review. */
    fun saveReview(card: StudyCard, next: CardState, correct: Boolean) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val v = values(card.copy(state = next))
            val id = if (card.id == 0L) {
                db.insertWithOnConflict("card", null, v, SQLiteDatabase.CONFLICT_REPLACE)
            } else {
                db.update("card", v, "id = ?", arrayOf(card.id.toString()))
                card.id
            }
            db.insert("review", null, ContentValues().apply {
                put("card_id", id); put("correct", if (correct) 1 else 0); put("at", System.currentTimeMillis())
            })
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun values(c: StudyCard) = ContentValues().apply {
        put("language", c.language); put("source", c.source); put("prompt", c.prompt)
        put("answer", c.answer); put("hint", c.hint)
        put("due", c.state.dueMs); put("stability", c.state.stability); put("difficulty", c.state.difficulty)
        put("elapsed_days", c.state.elapsedDays); put("scheduled_days", c.state.scheduledDays)
        put("reps", c.state.reps); put("lapses", c.state.lapses); put("state", c.state.state.toInt())
        put("last_review", c.state.lastReviewMs)
    }

    fun cards(language: String): List<StudyCard> {
        val out = mutableListOf<StudyCard>()
        readableDatabase.rawQuery(
            "SELECT id, source, prompt, answer, hint, due, stability, difficulty, elapsed_days, " +
                "scheduled_days, reps, lapses, state, last_review FROM card WHERE language = ? ORDER BY due",
            arrayOf(language),
        ).use { c ->
            while (c.moveToNext()) {
                out += StudyCard(
                    c.getLong(0), language, c.getString(1), c.getString(2), c.getString(3), c.getString(4),
                    CardState(
                        c.getLong(5), c.getDouble(6), c.getDouble(7), c.getLong(8), c.getLong(9),
                        c.getInt(10), c.getInt(11), c.getInt(12).toUByte(), c.getLong(13),
                    ),
                )
            }
        }
        return out
    }

    fun addUsedWords(language: String, words: List<String>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            words.forEach {
                db.insertWithOnConflict(
                    "used_word", null,
                    ContentValues().apply { put("language", language); put("word", it) },
                    SQLiteDatabase.CONFLICT_IGNORE,
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun usedWords(language: String): List<String> =
        readableDatabase.rawQuery("SELECT word FROM used_word WHERE language = ?", arrayOf(language)).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0)) }
        }

    var serverUrl: String
        get() = prefs.getString("server_url", "")!!
        set(v) = prefs.edit().putString("server_url", v.trim().trimEnd('/')).apply()

    fun declaredLevel(language: String): String? = prefs.getString("level_$language", null)
    fun setDeclaredLevel(language: String, level: String) =
        prefs.edit().putString("level_$language", level).apply()

    fun addFault(language: String, f: SavedFault) {
        val v = ContentValues().apply {
            put("language", language); put("category", f.category); put("quoted", f.quoted)
            put("suggestion", f.suggestion); put("message", f.message); put("rule_id", f.ruleId)
            put("created_at", System.currentTimeMillis())
        }
        writableDatabase.insert("error_instance", null, v)
    }

    fun faults(): List<SavedFault> {
        val out = mutableListOf<SavedFault>()
        readableDatabase.rawQuery(
            "SELECT id, language, category, quoted, suggestion, message, rule_id, created_at " +
                "FROM error_instance ORDER BY created_at DESC, id DESC",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                out += SavedFault(
                    c.getLong(0), c.getString(1), c.getString(2), c.getString(3),
                    c.getString(4), c.getString(5), c.getString(6), c.getLong(7),
                )
            }
        }
        return out
    }

    fun clearFaults() {
        writableDatabase.delete("error_instance", null, null)
        writableDatabase.delete("card", "source = 'fault'", null)
    }
}
