package fr.mel.tilde.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import fr.mel.tilde.data.Store
import uniffi.tilde_core.suggestWords

/** A card counts as learned once FSRS expects it to be remembered for three weeks. */
private const val LEARNED_DAYS = 21.0
private const val SUGGESTIONS = 12

@Composable
fun NotebookScreen(store: Store) {
    var vocabulary by remember { mutableStateOf(false) }
    Page {
        Text("Carnet", style = MaterialTheme.typography.displaySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LevelPill("Fautes", !vocabulary, Modifier.weight(1f)) { vocabulary = false }
            LevelPill("Vocabulaire", vocabulary, Modifier.weight(1f)) { vocabulary = true }
        }
        if (vocabulary) Vocabulary(store) else Faults(store)
    }
}

@Composable
private fun Faults(store: Store) {
    var items by remember { mutableStateOf(store.faults()) }
    if (items.isEmpty()) {
        Text(
            "Rien ici pour l'instant. Écris un texte, analyse-le, puis ajoute tes fautes : elles reviendront en exercices.",
            style = MaterialTheme.typography.bodyLarge,
        )
        return
    }
    val counts = items.groupingBy { it.category }.eachCount().entries.sortedByDescending { it.value }
    val max = counts.first().value.toFloat()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        counts.forEach { (cat, n) -> Meter(categoryLabel(cat), n / max, "$n") }
    }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        items.forEach { f ->
            FaultRow("${categoryLabel(f.category)} · ${f.language.uppercase()}", f.quoted, f.suggestion, f.message)
        }
    }
    TextButton(onClick = { store.clearFaults(); items = store.faults() }) { Text("Vider le carnet") }
}

@Composable
private fun Vocabulary(store: Store) {
    val context = LocalContext.current
    var lang by remember { mutableStateOf("es") }
    var added by remember { mutableStateOf(0) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LANGS.forEach { (code, name) -> LevelPill(name, code == lang, Modifier.weight(1f)) { lang = code } }
    }
    val frequency = remember(lang) {
        context.assets.open("vocab/$lang.txt").bufferedReader().use { it.readLines() }
    }
    val cards = remember(lang, added) { store.cards(lang).filter { it.source == "vocab" } }
    val suggestions = remember(lang, added) {
        val day = (System.currentTimeMillis() / 86_400_000L).toInt()
        suggestWords(
            frequency,
            store.usedWords(lang) + cards.map { it.answer },
            store.declaredLevel(lang) ?: "B1",
            SUGGESTIONS.toUInt(),
            day.toUInt(),
        )
    }
    val (learned, learning) = cards.partition { it.state.stability >= LEARNED_DAYS }

    Text("À découvrir", style = MaterialTheme.typography.headlineSmall)
    Text(
        "Mots fréquents à ton niveau que tu n'as encore jamais écrits dans Tilde.",
        style = MaterialTheme.typography.bodySmall,
    )
    suggestions.forEach { word ->
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text(word, style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = {
                store.addCard(lang, "vocab", "Écris une phrase avec « $word »", word, "une phrase d'au moins trois mots")
                added += 1
            }) { Text("Apprendre") }
        }
    }
    if (learning.isNotEmpty()) {
        Text("En cours (${learning.size})", style = MaterialTheme.typography.headlineSmall)
        Text(learning.joinToString(", ") { it.answer }, style = MaterialTheme.typography.bodyLarge)
    }
    if (learned.isNotEmpty()) {
        Text("Appris (${learned.size})", style = MaterialTheme.typography.headlineSmall)
        Text(learned.joinToString(", ") { it.answer }, style = MaterialTheme.typography.bodyLarge)
    }
}
