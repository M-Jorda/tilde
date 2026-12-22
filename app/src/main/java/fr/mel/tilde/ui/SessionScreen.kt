package fr.mel.tilde.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import fr.mel.tilde.data.Store
import fr.mel.tilde.data.StudyCard
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.tilde_core.Drill
import uniffi.tilde_core.ReviewRating
import uniffi.tilde_core.Verdict
import uniffi.tilde_core.bankDrills
import uniffi.tilde_core.checkAnswer
import uniffi.tilde_core.conjugationDrills
import uniffi.tilde_core.distinctWords
import uniffi.tilde_core.newCard
import uniffi.tilde_core.reviewCard

private const val MAX_DUE = 30
private const val MAX_NEW = 10

/** Due cards first, then a few exercises never seen: two from the bank for one conjugation. */
private fun buildSession(store: Store, lang: String): List<StudyCard> {
    val now = System.currentTimeMillis()
    val cards = store.cards(lang)
    val seen = cards.map { it.prompt to it.answer }.toSet()
    fun fresh(source: String, drills: List<Drill>) = drills
        .filter { (it.prompt to it.answer) !in seen }
        .shuffled()
        .map { StudyCard(0, lang, source, it.prompt, it.answer, it.hint, newCard(now)) }
    val bank = fresh("bank", bankDrills(lang) + store.importedDrills(lang)).take(MAX_NEW * 2 / 3)
    val conj = fresh("conj", conjugationDrills(lang)).take(MAX_NEW - bank.size)
    return cards.filter { it.state.dueMs <= now }.take(MAX_DUE) + (bank + conj).shuffled()
}

@Composable
fun SessionScreen(store: Store, lang: String, onLang: (String) -> Unit) {
    var queue by remember(lang) { mutableStateOf(buildSession(store, lang)) }
    var done by remember(lang) { mutableStateOf(0) }
    var given by remember(lang) { mutableStateOf("") }
    var verdict by remember(lang) { mutableStateOf<Verdict?>(null) }

    Page {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LANGS.forEach { (code, name) -> LevelPill(name, code == lang, Modifier.weight(1f)) { onLang(code) } }
        }
        val card = queue.firstOrNull()
        if (card == null) {
            Text("Séance terminée", style = MaterialTheme.typography.headlineSmall)
            Text("$done exercice(s). Les cartes reviendront à leur date.", style = MaterialTheme.typography.bodyLarge)
            Button(onClick = { queue = buildSession(store, lang); done = 0 }) { Text("Continuer") }
            AiExercises(store, lang) { queue = buildSession(store, lang); done = 0 }
            return@Page
        }
        Text("${queue.size} restant(s)", style = MaterialTheme.typography.labelMedium)
        Text(card.prompt, style = MaterialTheme.typography.headlineSmall)
        Text(card.hint, style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(
            value = given,
            onValueChange = { given = it },
            enabled = verdict == null,
            modifier = Modifier.fillMaxWidth(),
        )

        fun rate(rating: ReviewRating) {
            val now = System.currentTimeMillis()
            val next = reviewCard(card.state, rating, now)
            val correct = rating != ReviewRating.AGAIN
            store.saveReview(card, next, correct)
            // A missed card comes back at the end of the same session.
            val rest = queue.drop(1)
            queue = if (correct) rest else rest + (store.cards(lang).firstOrNull {
                it.prompt == card.prompt && it.answer == card.answer
            } ?: card)
            done += 1
            given = ""
            verdict = null
        }

        val v = verdict
        if (v == null) {
            Button(
                enabled = given.isNotBlank(),
                onClick = {
                    verdict = if (card.source == "vocab") {
                        // A free sentence: the code only checks that the word is used in one.
                        val words = distinctWords(given)
                        if (words.size >= 3 && distinctWords(card.answer).all { it in words }) Verdict.CORRECT else Verdict.WRONG
                    } else {
                        checkAnswer(card.answer, given)
                    }
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            ) { Text("Vérifier") }
        } else {
            Text(
                when (v) {
                    Verdict.CORRECT -> "Juste"
                    Verdict.ACCENT_ONLY -> "Presque : attention aux accents. ${card.answer}"
                    Verdict.WRONG -> "Réponse : ${card.answer}"
                },
                style = MaterialTheme.typography.titleMedium,
                color = if (v == Verdict.WRONG) MaterialTheme.colorScheme.error else Gold,
            )
            if (v == Verdict.WRONG) {
                Button(onClick = { rate(ReviewRating.AGAIN) }, modifier = Modifier.fillMaxWidth()) { Text("Suivant") }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { rate(ReviewRating.HARD) }, Modifier.weight(1f)) { Text("Difficile") }
                    Button(onClick = { rate(ReviewRating.GOOD) }, Modifier.weight(1f)) { Text("Bien") }
                    OutlinedButton(onClick = { rate(ReviewRating.EASY) }, Modifier.weight(1f)) { Text("Facile") }
                }
            }
        }
    }
}

/** Asks the service for new exercises on the most frequent fault types; optional. */
@Composable
private fun AiExercises(store: Store, lang: String, onAdded: () -> Unit) {
    val scope = rememberCoroutineScope()
    var status by remember(lang) { mutableStateOf<String?>(null) }
    var busy by remember(lang) { mutableStateOf(false) }
    val types = remember(lang) {
        store.faults().filter { it.language == lang }.groupingBy { it.category }.eachCount()
            .entries.sortedByDescending { it.value }.take(3).map { it.key }
    }
    if (types.isEmpty()) return
    OutlinedButton(
        enabled = !busy,
        onClick = {
            busy = true
            scope.launch {
                try {
                    val added = withContext(Dispatchers.IO) { store.prepareExercises(lang, types) }
                    if (added == 0) status = "Aucun exercice vérifié cette fois." else onAdded()
                } catch (e: Exception) {
                    status = if (e is IOException) "Pas de connexion : demande mise en attente." else e.message
                } finally {
                    busy = false
                }
            }
        },
    ) { Text(if (busy) "Préparation…" else "Préparer des exercices avec l'IA") }
    status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}
