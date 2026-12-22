package fr.mel.tilde.ui

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaPlayer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import fr.mel.tilde.audio.Listener
import fr.mel.tilde.audio.Recorder
import fr.mel.tilde.audio.Voice
import fr.mel.tilde.data.Store
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.tilde_core.Verdict
import uniffi.tilde_core.WordDiff
import uniffi.tilde_core.alignWords
import uniffi.tilde_core.minimalPairs
import uniffi.tilde_core.problemSounds
import uniffi.tilde_core.spokenDiff
import uniffi.tilde_core.spokenSentences
import uniffi.tilde_core.wellSaid

private enum class Mode(val label: String) { Read("Lire"), Dictation("Dictée"), Pairs("Paires") }

@Composable
fun SpeakScreen(store: Store, lang: String, onLang: (String) -> Unit) {
    val context = LocalContext.current
    val voice = remember { Voice(context) }
    DisposableEffect(Unit) { onDispose { voice.close() } }
    var mode by remember { mutableStateOf(Mode.Read) }

    Page {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LANGS.forEach { (code, name) -> LevelPill(name, code == lang, Modifier.weight(1f)) { onLang(code) } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Mode.entries.forEach { m -> LevelPill(m.label, m == mode, Modifier.weight(1f)) { mode = m } }
        }
        var silent by remember(lang) { mutableStateOf(false) }
        val say: (String) -> Unit = { silent = !voice.say(lang, it) }
        if (silent) Text("Aucune voix disponible pour cette langue (réglages Android).")
        when (mode) {
            Mode.Read -> ReadAloud(store, lang, say)
            Mode.Dictation -> Dictation(lang, say)
            Mode.Pairs -> Pairs(lang, say)
        }
    }
}

@Composable
private fun Diff(diff: List<WordDiff>) {
    diff.filter { it.verdict != Verdict.CORRECT }.forEach {
        val line = when {
            it.expected.isEmpty() -> "en trop : ${it.given}"
            it.given.isEmpty() -> "manque : ${it.expected}"
            else -> "${it.given} → ${it.expected}"
        }
        Text(line, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun ReadAloud(store: Store, lang: String, say: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sentences = remember(lang) { spokenSentences(lang) }
    var index by remember(lang) { mutableStateOf(0) }
    val sentence = sentences[index % sentences.size]
    var diff by remember(sentence) { mutableStateOf<List<WordDiff>?>(null) }
    var opinion by remember(sentence) { mutableStateOf(store.judgement(lang, sentence)) }
    var recorded by remember(sentence) { mutableStateOf(store.recordingFile(lang, sentence).exists()) }
    var status by remember(sentence) { mutableStateOf<String?>(null) }
    var recording by remember(sentence) { mutableStateOf(false) }
    var busy by remember(sentence) { mutableStateOf(false) }

    val listener = remember(sentence) { Listener(context) }
    val recorder = remember(sentence) { Recorder() }
    val player = remember(sentence) { MediaPlayer() }
    DisposableEffect(sentence) { onDispose { listener.close(); recorder.stop(); player.release() } }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        status = if (granted) "Micro autorisé : appuie de nouveau." else "Sans le micro, seule l'écoute marche."
    }
    fun withMic(action: () -> Unit) {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) action()
        else permission.launch(Manifest.permission.RECORD_AUDIO)
    }

    Text(sentence, style = MaterialTheme.typography.headlineSmall)
    OutlinedButton(onClick = { say(sentence) }, Modifier.fillMaxWidth()) { Text("Écouter le modèle") }
    Button(
        enabled = !recording && !busy,
        onClick = {
            withMic {
                status = "Parle maintenant…"
                listener.listen(lang, onResult = { heard ->
                    val d = spokenDiff(lang, sentence, heard)
                    diff = d
                    status = if (wellSaid(d)) "Tout a été compris." else "Compris : « $heard »"
                    store.addAudioAttempt(
                        lang, sentence,
                        d.filter { it.verdict == Verdict.WRONG && it.expected.isNotEmpty() }.map { it.expected },
                    )
                }, onError = { status = it })
            }
        },
        modifier = Modifier.fillMaxWidth(),
    ) { Text("Lire la phrase") }
    OutlinedButton(
        enabled = !busy,
        onClick = {
            withMic {
                if (!recording) {
                    listener.close()
                    recording = recorder.start()
                    status = if (recording) "Enregistrement… appuie pour envoyer au PC." else "Micro indisponible."
                } else {
                    recording = false
                    busy = true
                    val wav = recorder.stop()
                    status = "Écoute par l'IA…"
                    scope.launch {
                        status = try {
                            opinion = withContext(Dispatchers.IO) {
                                store.saveRecording(lang, sentence, wav)
                                recorded = true
                                store.reviewRecording(lang, sentence)
                            }
                            if (opinion == null) "Pas d'avis vérifié disponible." else null
                        } catch (e: Exception) {
                            if (e is IOException) "Pas de connexion : enregistrement gardé, avis en attente." else e.message
                        } finally {
                            busy = false
                        }
                    }
                }
            }
        },
        modifier = Modifier.fillMaxWidth(),
    ) { Text(if (recording) "Arrêter et envoyer" else "Avis détaillé (IA) : enregistrer") }

    if (recorded && !recording) {
        TextButton(onClick = {
            runCatching {
                player.reset()
                player.setDataSource(store.recordingFile(lang, sentence).path)
                player.prepare()
                player.start()
            }.onFailure { status = "Lecture impossible." }
        }) { Text("Réécouter mon enregistrement") }
    }

    status?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    diff?.let { Diff(it) }
    opinion?.let { o ->
        Text(o.summary, style = MaterialTheme.typography.bodyMedium)
        o.words.forEach { (word, comment) -> Text("$word : $comment", style = MaterialTheme.typography.bodyMedium) }
    }
    TextButton(onClick = { index += 1 }) { Text("Phrase suivante") }

    val sounds = remember(lang, diff) { problemSounds(lang, store.recentMissedWords(lang)) }
    if (sounds.isNotEmpty()) {
        Text("Sons à travailler", style = MaterialTheme.typography.titleMedium)
        Text(sounds.take(3).joinToString(", "), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Dictation(lang: String, say: (String) -> Unit) {
    val sentences = remember(lang) { spokenSentences(lang).shuffled() }
    var index by remember(lang) { mutableStateOf(0) }
    val sentence = sentences[index % sentences.size]
    var given by remember(sentence) { mutableStateOf("") }
    var diff by remember(sentence) { mutableStateOf<List<WordDiff>?>(null) }

    Button(onClick = { say(sentence) }, Modifier.fillMaxWidth()) { Text("Écouter") }
    OutlinedTextField(given, { given = it; diff = null }, Modifier.fillMaxWidth(), minLines = 3)
    Button(enabled = given.isNotBlank(), onClick = { diff = alignWords(sentence, given) }) { Text("Vérifier") }
    diff?.let { d ->
        Text(sentence, style = MaterialTheme.typography.titleMedium)
        if (d.all { it.verdict == Verdict.CORRECT }) Text("Juste", color = Gold) else Diff(d)
    }
    TextButton(onClick = { index += 1 }) { Text("Phrase suivante") }
}

@Composable
private fun Pairs(lang: String, say: (String) -> Unit) {
    val pairs = remember(lang) { minimalPairs(lang).shuffled() }
    var index by remember(lang) { mutableStateOf(0) }
    val pair = pairs[index % pairs.size]
    val choices = remember(index, lang) { listOf(pair.answer, pair.prompt) }
    val played = remember(index, lang) { choices.random() }
    var picked by remember(index, lang) { mutableStateOf<String?>(null) }

    Text("Quel mot entends-tu ? (${pair.hint})", style = MaterialTheme.typography.titleMedium)
    Button(onClick = { say(played) }, Modifier.fillMaxWidth()) { Text("Écouter") }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        choices.forEach { w -> OutlinedButton(onClick = { picked = w }, Modifier.weight(1f)) { Text(w) } }
    }
    picked?.let {
        Text(
            if (it == played) "Juste" else "C'était « $played »",
            color = if (it == played) Gold else MaterialTheme.colorScheme.error,
        )
    }
    TextButton(onClick = { index += 1 }) { Text("Paire suivante") }
}
