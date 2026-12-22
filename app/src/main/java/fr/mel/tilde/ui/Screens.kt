package fr.mel.tilde.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import fr.mel.tilde.data.Api
import fr.mel.tilde.data.Explanation
import fr.mel.tilde.data.SavedFault
import fr.mel.tilde.data.Store
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import uniffi.tilde_core.Diagnostic
import uniffi.tilde_core.Fault
import uniffi.tilde_core.buildFaults
import uniffi.tilde_core.clozeSentence
import uniffi.tilde_core.distinctWords
import uniffi.tilde_core.diagnose

internal val LEVELS = listOf("A1", "A2", "B1", "B2", "C1", "C2")
internal val LANGS = listOf("es" to "Español", "en" to "English")
private const val MIN_WORDS = 40
private const val MAX_IMPORT = 200_000

private val PROMPTS = mapOf(
    "es" to "Cuenta cómo fue tu último fin de semana y qué planes tienes para la semana que viene.",
    "en" to "Tell me about your last weekend and what you plan to do next week.",
)

fun categoryLabel(c: String): String = when (c.lowercase()) {
    "spelling" -> "Orthographe"
    "accent" -> "Accents"
    "agreement" -> "Accord"
    "conjugation" -> "Conjugaison"
    "punctuation" -> "Ponctuation"
    "preposition" -> "Préposition"
    "style" -> "Style"
    else -> "Autre"
}

private enum class Tab(val label: String) { Home("Accueil"), Session("Séance"), Write("Écrire"), Speak("Oral"), Notebook("Carnet"), Settings("Réglages") }

@Composable
fun TildeApp(store: Store) {
    var tab by remember { mutableStateOf(Tab.Home) }
    var lang by remember { mutableStateOf("es") }
    // One draft per language, held here so that it survives tab changes.
    val drafts = remember { mutableStateMapOf<String, String>() }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                Tab.Home -> HomeScreen(store, lang, { tab = Tab.Settings }) { l -> lang = l; tab = Tab.Write }
                Tab.Speak -> SpeakScreen(store, lang) { lang = it }
                Tab.Session -> SessionScreen(store, lang) { lang = it }
                Tab.Write -> WriteScreen(store, lang, drafts) { lang = it }
                Tab.Notebook -> NotebookScreen(store)
                Tab.Settings -> SettingsScreen(store)
            }
        }
        BottomBar(tab) { tab = it }
    }
}

@Composable
private fun BottomBar(current: Tab, onSelect: (Tab) -> Unit) {
    Column {
        Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outline))
        Row(Modifier.fillMaxWidth()) {
            Tab.entries.filter { it != Tab.Settings }.forEach { t ->
                val active = t == current
                Column(
                    Modifier.weight(1f).clickable { onSelect(t) }.padding(top = 12.dp, bottom = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        t.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (active) MaterialTheme.colorScheme.onBackground
                        else MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f),
                    )
                    Box(
                        Modifier.width(18.dp).height(3.dp).clip(RoundedCornerShape(2.dp))
                            .background(if (active) MaterialTheme.colorScheme.primary else Color.Transparent),
                    )
                }
            }
        }
    }
}

@Composable
internal fun Page(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) { content() }
}

@Composable
private fun TildeMark() {
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(color = MaterialTheme.colorScheme.primary)) { append("~") }
            append("Tilde")
        },
        style = MaterialTheme.typography.displaySmall,
    )
}

// ───────────────────────────── Accueil ─────────────────────────────

@Composable
private fun HomeScreen(store: Store, current: String, onSettings: () -> Unit, onWrite: (String) -> Unit) {
    var levels by remember { mutableStateOf(LANGS.associate { (c, _) -> c to store.declaredLevel(c) }) }
    Page {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            TildeMark()
            TextButton(onClick = onSettings) { Text("Réglages") }
        }
        Text(
            "Dis où tu te situes, puis écris quelques lignes : Tilde compare ton avis à ce que montre ton texte.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.75f),
        )
        LANGS.forEach { (code, name) ->
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(name, style = MaterialTheme.typography.headlineSmall)
                    Text(
                        levels[code]?.let { "tu te donnes $it" } ?: "niveau à choisir",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
                        modifier = Modifier.padding(bottom = 3.dp),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LEVELS.forEach { lv ->
                        LevelPill(lv, levels[code] == lv, Modifier.weight(1f)) {
                            store.setDeclaredLevel(code, lv)
                            levels = levels + (code to lv)
                        }
                    }
                }
                Button(
                    onClick = { onWrite(code) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    colors = if (code == current) ButtonDefaults.buttonColors()
                    else ButtonDefaults.filledTonalButtonColors(),
                ) { Text("Écrire en $name") }
            }
        }
    }
}

@Composable
internal fun LevelPill(level: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier.height(44.dp).clip(shape)
            .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            level,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        )
    }
}

// ───────────────────────────── Écrire + diagnostic ─────────────────────────────

private data class Result(
    val lang: String,
    val text: String,
    val faults: List<Fault>,
    val diag: Diagnostic,
    val byAi: Boolean,
    val saved: Boolean = false,
)

@Composable
private fun WriteScreen(
    store: Store,
    lang: String,
    drafts: MutableMap<String, String>,
    onLang: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val text = drafts[lang].orEmpty()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<Result?>(null) }
    val words = text.split(Regex("\\s+")).count { it.isNotBlank() }

    Page {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LANGS.forEach { (code, name) ->
                LevelPill(name, code == lang, Modifier.weight(1f)) { onLang(code); result = null }
            }
        }
        Text(
            PROMPTS.getValue(lang),
            style = MaterialTheme.typography.titleMedium.copy(fontStyle = FontStyle.Italic),
        )
        OutlinedTextField(
            value = text,
            onValueChange = { drafts[lang] = it; result = null },
            modifier = Modifier.fillMaxWidth(),
            minLines = 7,
            supportingText = {
                Text(if (words < MIN_WORDS) "$words mots · $MIN_WORDS pour estimer un niveau" else "$words mots")
            },
        )
        Button(
            enabled = !busy && text.isNotBlank(),
            onClick = {
                busy = true; error = null
                val snapshot = text
                val snapshotLang = lang
                scope.launch {
                    try {
                        val (matches, byAi) = withContext(Dispatchers.IO) { store.check(snapshotLang, snapshot) }
                        val fs = buildFaults(snapshot, matches)
                        // Words written with a spelling fault are not words the user knows.
                        val wrong = fs.flatMap { distinctWords(it.quoted) }.toSet()
                        store.addUsedWords(snapshotLang, distinctWords(snapshot) - wrong)
                        result = Result(snapshotLang, snapshot, fs, diagnose(snapshot, snapshotLang, fs), byAi)
                    } catch (e: Exception) {
                        result = null
                        error = "Correction impossible. Il faut un serveur joignable, ou ta clé Gemini et internet (Réglages). (${e.message})"
                    } finally {
                        busy = false
                    }
                }
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        ) { Text(if (busy) "Analyse en cours…" else "Analyser mon texte") }

        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }

        // An analysis can finish after the language or the text has changed: never show it then.
        result?.takeIf { it.lang == lang && it.text == text }?.let { r ->
            if (r.byAi) {
                Text(
                    "Corrigé par Gemini, faute de serveur : moins fiable que le correcteur du PC.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            DiagnosticView(r.diag, store.declaredLevel(lang))
            if (r.faults.isNotEmpty()) {
                FaultList(store, r.lang, r.text, r.faults)
                Button(
                    enabled = !r.saved,
                    onClick = {
                        r.faults.forEach {
                            // A fault with a correction becomes a fill-in-the-blank card.
                            val cloze = clozeSentence(r.text, it.start, it.length)
                            val suggestion = it.suggestion
                            if (suggestion != null && cloze.isNotEmpty()) {
                                store.addCard(lang, "fault", cloze, suggestion, "tu avais écrit « ${it.quoted} »")
                            }
                            store.addFault(
                                lang,
                                SavedFault(0, lang, it.category.name, it.quoted, it.suggestion, it.message, it.ruleId, 0),
                            )
                        }
                        result = r.copy(saved = true)
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                ) { Text(if (r.saved) "Ajouté au carnet" else "Ajouter les fautes au carnet") }
            }
        }
    }
}

@Composable
private fun DiagnosticView(d: Diagnostic, declared: String?) {
    val muted = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.65f)
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (d.tooShort) {
            Text("Texte trop court", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Il faut au moins $MIN_WORDS mots pour estimer un niveau (tu en as ${d.wordCount}). " +
                    "Les fautes trouvées sont listées ci-dessous.",
                style = MaterialTheme.typography.bodyMedium,
                color = muted,
            )
        } else {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(d.level, style = MaterialTheme.typography.displayLarge, color = MaterialTheme.colorScheme.primary)
                Column(Modifier.padding(bottom = 14.dp)) {
                    Text("niveau estimé", style = MaterialTheme.typography.titleSmall)
                    Text(
                        declared?.let { "tu te donnais $it" } ?: "indicatif, à confirmer",
                        style = MaterialTheme.typography.bodySmall, color = muted,
                    )
                    when (d.reliability) {
                        "low" -> Text("estimation fragile : texte court", style = MaterialTheme.typography.bodySmall, color = Gold)
                        "medium" -> Text("estimation moyenne : 150 mots la fiabilisent", style = MaterialTheme.typography.bodySmall, color = Gold)
                        else -> {}
                    }
                }
            }
            if (d.cappedByRichness) {
                Text(
                    "Peu de fautes, mais le texte reste simple (vocabulaire ou phrases) : le niveau est plafonné.",
                    style = MaterialTheme.typography.bodyMedium, color = muted,
                )
            }
            Meter("Variété du vocabulaire", d.lexicalDiversity, "${(d.lexicalDiversity * 100).toInt()} % de mots distincts")
            Meter("Longueur des phrases", (d.avgSentenceLen / 20f).coerceIn(0f, 1f), "${"%.1f".format(d.avgSentenceLen)} mots en moyenne")
            Meter("Connecteurs", (d.connectors.toFloat() / 5f).coerceIn(0f, 1f), "${d.connectors} différent(s)")
        }
        if (d.repeated.isNotEmpty()) {
            Text(
                "Répétitions : " + d.repeated.joinToString(", ") { "${it.word} ×${it.count}" },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        d.advice.forEach { Advice(it) }
    }
}

@Composable
internal fun Meter(label: String, value: Float, caption: String) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(caption, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.65f))
        }
        LinearProgressIndicator(
            progress = { value.coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.outline,
            gapSize = 0.dp,
            drawStopIndicator = {},
        )
    }
}

@Composable
private fun Advice(text: String) {
    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(Gold))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun FaultList(store: Store, lang: String, text: String, faults: List<Fault>) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("${faults.size} faute(s) relevée(s)", style = MaterialTheme.typography.headlineSmall)
        faults.forEach { f ->
            FaultRow(categoryLabel(f.category.name), f.quoted, f.suggestion, f.message)
            Explain(store, lang, text, f)
        }
    }
}

/** The sentence of the fault and its position in it, as the service expects them. */
private fun explainRequest(lang: String, text: String, f: Fault): String? {
    val cloze = clozeSentence(text, f.start, f.length)
    val at = cloze.indexOf("___")
    if (at < 0) return null
    return JSONObject()
        .put("language", lang)
        .put("sentence", cloze.replaceRange(at, at + 3, f.quoted))
        .put("start", cloze.codePointCount(0, at))
        .put("length", f.length.toInt())
        .put("quoted", f.quoted)
        .put("message", f.message.take(500))
        .toString()
}

@Composable
private fun Explain(store: Store, lang: String, text: String, fault: Fault) {
    val request = remember(lang, text, fault) { explainRequest(lang, text, fault) } ?: return
    val scope = rememberCoroutineScope()
    var answer by remember(request) { mutableStateOf<Explanation?>(store.cachedExplanation(request)) }
    var status by remember(request) { mutableStateOf<String?>(null) }
    var busy by remember(request) { mutableStateOf(false) }

    val a = answer
    if (a != null) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(a.explanation, style = MaterialTheme.typography.bodyMedium)
            Text(a.correctedSentence, style = MaterialTheme.typography.bodyLarge)
            Text("Exemple : ${a.example}", style = MaterialTheme.typography.bodySmall)
        }
        return
    }
    TextButton(
        enabled = !busy,
        onClick = {
            busy = true
            scope.launch {
                try {
                    answer = withContext(Dispatchers.IO) { store.explain(request) }
                    status = if (answer == null) "Pas d'explication vérifiée : le message du correcteur fait foi." else null
                } catch (e: Exception) {
                    status = if (e is IOException) "Pas de connexion : demande mise en attente." else e.message
                } finally {
                    busy = false
                }
            }
        },
    ) { Text(if (busy) "Explication en cours…" else "Expliquer") }
    status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}

@Composable
internal fun FaultRow(category: String, quoted: String, suggestion: String?, message: String) {
    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f))) { append(quoted) }
                    if (suggestion != null) {
                        append("  →  ")
                        withStyle(SpanStyle(color = MaterialTheme.colorScheme.onBackground)) { append(suggestion) }
                    }
                },
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(category, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f))
        }
    }
}

// ───────────────────────────── Réglages ─────────────────────────────

@Composable
private fun SettingsScreen(store: Store) {
    var url by remember { mutableStateOf(store.serverUrl) }
    var key by remember { mutableStateOf(store.accessKey) }
    var gemini by remember { mutableStateOf(store.geminiKey) }
    var imported by remember { mutableStateOf<String?>(null) }
    var importLang by remember { mutableStateOf("es") }
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val data = runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                val buffer = CharArray(MAX_IMPORT)
                var size = 0
                while (size < buffer.size) {
                    val n = reader.read(buffer, size, buffer.size - size)
                    if (n < 0) break
                    size += n
                }
                String(buffer, 0, size)
            }
        }.getOrNull()
        val count = data?.let { store.importBank(importLang, it) } ?: 0
        imported = if (count > 0) "$count exercice(s) importé(s)." else "Aucun exercice valide dans ce fichier."
    }
    var status by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Page {
        Text("Réglages", style = MaterialTheme.typography.displaySmall)
        Text("Serveur (facultatif)", style = MaterialTheme.typography.titleMedium)
        Text(
            "Sans serveur, Tilde utilise Gemini avec ta clé : tes textes et enregistrements vont alors chez Google. " +
                "Avec un serveur, indique son adresse, par exemple https://mon-pc.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
        )
        OutlinedTextField(
            value = url,
            onValueChange = { url = it; store.serverUrl = it },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = key,
            onValueChange = { key = it; store.accessKey = it },
            label = { Text("Clé d'accès (si le service en demande une)") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = gemini,
            onValueChange = { gemini = it; store.geminiKey = it },
            label = { Text("Ta clé API Gemini (facultative)") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        if (gemini.isNotBlank() && !Api.protectsKey(url.trim())) {
            Text(
                "La clé n'est pas envoyée à ce serveur : son adresse doit commencer par https://.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        OutlinedButton(onClick = {
            status = "Test en cours…"
            scope.launch {
                status = try {
                    withContext(Dispatchers.IO) { store.api().status() }
                } catch (e: Exception) {
                    "Serveur injoignable (${e.message})" +
                        if (store.geminiKey.isNotEmpty()) " : Gemini sera utilisé directement." else ""
                }
            }
        }) { Text("Tester la connexion") }
        status?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        val pending = store.pendingJobs().size
        if (pending > 0) Text("$pending demande(s) à l'IA en attente", style = MaterialTheme.typography.bodySmall)

        Text("Exercices", style = MaterialTheme.typography.titleMedium)
        Text(
            "Importe un fichier texte : une ligne par exercice, avec l'énoncé (un seul ___), la réponse " +
                "et l'indice, séparés par des tabulations.",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LANGS.forEach { (code, name) ->
                LevelPill(name, code == importLang, Modifier.weight(1f)) { importLang = code }
            }
        }
        OutlinedButton(onClick = { picker.launch(arrayOf("text/*", "application/octet-stream")) }) {
            Text("Importer des exercices")
        }
        imported?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    }
}
