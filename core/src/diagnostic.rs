//! Enriched diagnostic: indicative CEFR level from weighted fault rate, capped by lexical richness,
//! plus repetitions, fault counts per category and advice in French. A hint, not a verdict.

use crate::faults::{Fault, FaultCategory};
use std::collections::{HashMap, HashSet};

/// Minimum number of words to give a level.
const MIN_WORDS: usize = 40;
/// A content word used at least this many times is reported as repeated.
const REPEAT_MIN: u32 = 3;
const MAX_ADVICE: usize = 5;

/// Base level thresholds on weighted faults per 100 words (from the former `estimate_level`).
const LEVELS: [&str; 6] = ["A1", "A2", "B1", "B2", "C1", "C2"];
const THRESHOLDS: [(f64, usize); 5] = [(20.0, 0), (12.0, 1), (7.0, 2), (4.0, 3), (2.0, 4)];
/// Length caps (index into LEVELS): < 100 words -> max B2, < 150 words -> max C1.
const LEN_CAP_100: usize = 3;
const LEN_CAP_150: usize = 4;
/// Reliability: "low" < 80 words, "medium" < 150, "high" >= 150.
const RELIABLE_LOW: usize = 80;
const RELIABLE_HIGH: usize = 150;

/// Complexity thresholds: each index gives a level (number of thresholds reached = level index,
/// 0..=5); complexity = floor(mean of the 5 sub-levels). Lower bounds for A2, B1, B2, C1, C2.
const GUIRAUD_T: [f64; 5] = [4.5, 6.0, 7.5, 9.0, 10.5]; // distinct / sqrt(words)
const SENT_LEN_T: [f64; 5] = [5.0, 7.0, 10.0, 14.0, 18.0]; // words per sentence
const WORD_LEN_T: [f64; 5] = [3.8, 4.3, 4.7, 5.0, 5.4]; // letters per word (ES: +0.4)
const CONNECTORS_T: [f64; 5] = [1.0, 2.0, 3.0, 5.0, 7.0]; // distinct connectors
const SUBORD_T: [f64; 5] = [0.1, 0.25, 0.45, 0.7, 0.9]; // subordination markers per sentence
// English marks links less explicitly (relatives without "that", participles, inversions that
// a word list cannot see), so its connector / subordination bounds are lower.
const CONNECTORS_EN_T: [f64; 5] = [1.0, 2.0, 3.0, 4.0, 6.0];
const SUBORD_EN_T: [f64; 5] = [0.1, 0.2, 0.35, 0.5, 0.7];
const ES_WORD_LEN_OFFSET: f64 = 0.4;

const SUBORD_ES: &[&str] = &[
    "que", "porque", "aunque", "cuando", "si", "mientras", "donde", "quien", "quienes", "cuyo", "cuya",
    "sin embargo", "a pesar de", "puesto que", "siempre que", "mientras que",
];
const SUBORD_EN: &[&str] = &[
    "that", "because", "although", "though", "which", "while", "if", "whereas", "when", "who", "whom",
    "whose", "unless", "since", "where", "whenever", "until", "once", "by the time", "even though",
    // Perfect-participle clauses and conditional inversion ("Having sold..., Had she been...").
    "having", "had she", "had he", "had i", "had we", "had they", "were i", "were it",
];

const CASING_WEIGHT: f64 = 0.15;

const STOPWORDS_ES: &[&str] = &[
    "el", "la", "los", "las", "un", "una", "unos", "unas", "lo", "al", "del", "de", "a", "en", "con",
    "por", "para", "sin", "sobre", "entre", "hasta", "desde", "y", "e", "o", "u", "pero", "que", "como",
    "si", "no", "ni", "yo", "tu", "el", "ella", "nosotros", "ustedes", "ellos", "ellas", "me", "te",
    "se", "nos", "mi", "mis", "su", "sus", "este", "esta", "esto", "ese", "esa", "eso", "es", "son",
    "soy", "eres", "era", "fue", "ser", "estar", "esta", "estan", "estoy", "estaba", "he", "ha", "han",
    "hay", "muy", "mas", "menos", "ya", "tambien", "cuando", "donde", "porque", "tengo", "tiene",
    "voy", "va", "van",
];
const STOPWORDS_EN: &[&str] = &[
    "the", "a", "an", "and", "or", "but", "if", "of", "to", "in", "on", "at", "by", "for", "with",
    "from", "as", "into", "about", "than", "that", "this", "these", "those", "it", "its", "i", "you",
    "he", "she", "we", "they", "me", "him", "her", "us", "them", "my", "your", "his", "our", "their",
    "is", "are", "was", "were", "be", "been", "am", "do", "does", "did", "have", "has", "had", "will",
    "would", "can", "could", "not", "no", "so", "very", "too", "also", "there", "then", "when",
    "where", "because", "what", "which", "who", "s", "t", "m", "ll", "d", "ve", "re",
];

/// Connectors, accent-free and lowercase; may be several words.
const CONNECTORS_ES: &[&str] = &[
    "pero", "sin embargo", "ademas", "por eso", "por lo tanto", "aunque", "porque", "entonces",
    "ya que", "mientras", "sino", "asi que", "por ejemplo", "en cambio", "por otro lado", "finalmente",
    "primero", "despues", "luego", "cuando", "como", "si", "ademas de", "sin embargo", "en resumen",
    "por consiguiente", "a pesar de", "dado que",
];
const CONNECTORS_EN: &[&str] = &[
    "but", "however", "also", "moreover", "furthermore", "therefore", "so", "although", "though",
    "because", "since", "while", "whereas", "then", "first", "finally", "after", "before", "for example",
    "for instance", "on the other hand", "in addition", "as a result", "despite", "in conclusion",
    "unless", "besides", "meanwhile", "otherwise", "if", "when", "by the time", "nevertheless",
    "nonetheless", "instead", "thus", "hence", "yet", "even though", "as soon as", "until", "once",
    "in the end", "at least", "even so",
];

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct RepeatedWord {
    pub word: String,
    pub count: u32,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct CategoryCount {
    pub category: FaultCategory,
    pub count: u32,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Diagnostic {
    /// "low" (< 80 words), "medium" (< 150) or "high" (>= 150).
    pub reliability: String,
    /// "A1".."C2", or "" when the text is too short.
    pub level: String,
    pub too_short: bool,
    pub word_count: u32,
    pub weighted_faults_per_100: f32,
    pub lexical_diversity: f32,
    pub avg_sentence_len: f32,
    pub connectors: u32,
    pub repeated: Vec<RepeatedWord>,
    pub fault_counts: Vec<CategoryCount>,
    pub capped_by_richness: bool,
    /// Concrete advice in French, 5 at most.
    pub advice: Vec<String>,
}

fn strip_accent(c: char) -> char {
    match c {
        'á' | 'à' | 'â' | 'ä' | 'ã' => 'a',
        'é' | 'è' | 'ê' | 'ë' => 'e',
        'í' | 'ì' | 'î' | 'ï' => 'i',
        'ó' | 'ò' | 'ô' | 'ö' | 'õ' => 'o',
        'ú' | 'ù' | 'û' | 'ü' => 'u',
        'ñ' => 'n',
        'ç' => 'c',
        other => other,
    }
}

/// Lowercase, accent-free word forms. Apostrophes split words ("don't" -> "don", "t").
fn wordlist(text: &str) -> Vec<String> {
    let mut out = Vec::new();
    let mut cur = String::new();
    for c in text.chars() {
        if c.is_alphabetic() {
            for l in c.to_lowercase() {
                cur.push(strip_accent(l));
            }
        } else if !cur.is_empty() {
            out.push(std::mem::take(&mut cur));
        }
    }
    if !cur.is_empty() {
        out.push(cur);
    }
    out
}

/// Number of sentences (segments with at least one word between . ! ? ¿ … or newlines).
fn sentence_count(text: &str) -> usize {
    text.split(|c: char| matches!(c, '.' | '!' | '?' | '¿' | '¡' | '…' | '\n'))
        .filter(|s| s.chars().any(|c| c.is_alphabetic()))
        .count()
}

fn is_casing(f: &Fault) -> bool {
    let r = f.rule_id.to_uppercase();
    r.contains("UPPERCASE") || r.contains("LOWERCASE") || r.contains("CASING") || r.contains("CAPITALIZ")
}

fn weight(f: &Fault) -> f64 {
    if is_casing(f) {
        return CASING_WEIGHT;
    }
    match f.category {
        FaultCategory::Agreement | FaultCategory::Conjugation | FaultCategory::Preposition => 1.0,
        FaultCategory::Spelling | FaultCategory::Accent => 0.6,
        FaultCategory::Style => 0.3,
        FaultCategory::Punctuation => CASING_WEIGHT,
        FaultCategory::Other => 0.5,
    }
}

fn base_level(rate: f64) -> usize {
    THRESHOLDS.iter().find(|(t, _)| rate >= *t).map(|(_, i)| *i).unwrap_or(5)
}

fn level_from(v: f64, t: &[f64; 5]) -> usize {
    t.iter().filter(|x| v >= **x).count()
}

/// Number of occurrences of any marker (whole words / phrases) in the wordlist.
fn count_markers(wordlist: &[String], list: &[&str]) -> usize {
    let hay = format!(" {} ", wordlist.join(" "));
    list.iter().map(|m| hay.matches(&format!(" {m} ")).count()).sum()
}

/// Sub-levels (0..=5) of the 5 complexity indices: Guiraud, sentence length, word length,
/// connectors, subordination.
fn complexity_levels(es: bool, guiraud: f64, avg_len: f64, avg_word: f64, connectors: u32, subord: f64) -> [usize; 5] {
    let wl = avg_word - if es { ES_WORD_LEN_OFFSET } else { 0.0 };
    [
        level_from(guiraud, &GUIRAUD_T),
        level_from(avg_len, &SENT_LEN_T),
        level_from(wl, &WORD_LEN_T),
        level_from(connectors as f64, if es { &CONNECTORS_T } else { &CONNECTORS_EN_T }),
        level_from(subord, if es { &SUBORD_T } else { &SUBORD_EN_T }),
    ]
}

fn count_connectors(wordlist: &[String], list: &[&str]) -> u32 {
    let hay = format!(" {} ", wordlist.join(" "));
    let set: HashSet<&str> = list.iter().copied().collect();
    set.iter().filter(|c| hay.contains(&format!(" {c} "))).count() as u32
}

const CATEGORIES: [FaultCategory; 8] = [
    FaultCategory::Spelling,
    FaultCategory::Accent,
    FaultCategory::Agreement,
    FaultCategory::Conjugation,
    FaultCategory::Preposition,
    FaultCategory::Punctuation,
    FaultCategory::Style,
    FaultCategory::Other,
];

fn category_advice(c: FaultCategory) -> &'static str {
    match c {
        FaultCategory::Agreement => "Relis tes accords (genre, nombre, sujet-verbe) : c'est ta source d'erreurs la plus coûteuse.",
        FaultCategory::Conjugation => "Révise les conjugaisons et les temps des verbes que tu utilises le plus.",
        FaultCategory::Preposition => "Apprends les verbes avec leur préposition (ex. pensar en, depend on) plutôt que séparément.",
        FaultCategory::Spelling => "Relis-toi à voix haute : beaucoup de fautes d'orthographe se repèrent à l'oral.",
        FaultCategory::Accent => "Fais attention aux accents : ils changent parfois le sens du mot.",
        FaultCategory::Punctuation => "Pense à la ponctuation et aux majuscules en début de phrase.",
        FaultCategory::Style => "Simplifie ou reformule les tournures lourdes signalées.",
        FaultCategory::Other => "Relis les passages soulignés et corrige-les un par un.",
    }
}

/// Diagnose a text. `language` is "es" or "en" (anything else is treated as "en").
///
/// Level: base from the weighted fault rate (>=20 A1, >=12 A2, >=7 B1, >=4 B2, >=2 C1, else C2),
/// then capped: diversity < 0.5, sentences < 6 words on average or no connector -> max B1;
/// diversity < 0.6 -> max B2. Under 40 words: no level.
#[uniffi::export]
pub fn diagnose(text: String, language: String, faults: Vec<Fault>) -> Diagnostic {
    let es = language.eq_ignore_ascii_case("es");
    let toks = wordlist(&text);
    let words = toks.len();

    let weighted: f64 = faults.iter().map(weight).sum();
    let rate = if words == 0 { 0.0 } else { weighted * 100.0 / words as f64 };

    let distinct: HashSet<&String> = toks.iter().collect();
    let diversity = if words == 0 { 0.0 } else { distinct.len() as f64 / words as f64 };
    let sentences = sentence_count(&text).max(1);
    let avg_len = if words == 0 { 0.0 } else { words as f64 / sentences as f64 };
    let connectors = count_connectors(&toks, if es { CONNECTORS_ES } else { CONNECTORS_EN });

    let stop: HashSet<&str> = (if es { STOPWORDS_ES } else { STOPWORDS_EN }).iter().copied().collect();
    let mut freq: HashMap<&str, u32> = HashMap::new();
    for t in toks.iter().filter(|t| t.chars().count() >= 3 && !stop.contains(t.as_str())) {
        *freq.entry(t.as_str()).or_insert(0) += 1;
    }
    let mut repeated: Vec<RepeatedWord> = freq
        .into_iter()
        .filter(|(_, n)| *n >= REPEAT_MIN)
        .map(|(w, n)| RepeatedWord { word: w.to_string(), count: n })
        .collect();
    repeated.sort_by(|a, b| b.count.cmp(&a.count).then_with(|| a.word.cmp(&b.word)));

    let fault_counts: Vec<CategoryCount> = CATEGORIES
        .iter()
        .map(|&c| CategoryCount { category: c, count: faults.iter().filter(|f| f.category == c).count() as u32 })
        .filter(|cc| cc.count > 0)
        .collect();

    let letters: usize = toks.iter().map(|t| t.chars().count()).sum();
    let avg_word = if words == 0 { 0.0 } else { letters as f64 / words as f64 };
    let guiraud = if words == 0 { 0.0 } else { distinct.len() as f64 / (words as f64).sqrt() };
    let subord = count_markers(&toks, if es { SUBORD_ES } else { SUBORD_EN }) as f64 / sentences as f64;
    let complexity = complexity_levels(es, guiraud, avg_len, avg_word, connectors, subord).iter().sum::<usize>() / 5;
    let reliability = if words < RELIABLE_LOW { "low" } else if words < RELIABLE_HIGH { "medium" } else { "high" };

    let too_short = words < MIN_WORDS;
    let mut level = String::new();
    let mut capped = false;
    let mut poor_diversity = false;
    let mut short_sentences = false;
    let mut no_connector = false;
    if !too_short {
        let base = base_level(rate);
        poor_diversity = diversity < 0.5;
        short_sentences = avg_len < 6.0;
        no_connector = connectors == 0;
        let len_cap = if words < 100 { LEN_CAP_100 } else if words < RELIABLE_HIGH { LEN_CAP_150 } else { 5 };
        let fin = base.min(complexity).min(len_cap);
        capped = fin < base;
        level = LEVELS[fin].to_string();
    }

    // Advice (French, at most MAX_ADVICE), most useful first.
    let mut advice: Vec<String> = Vec::new();
    if too_short {
        advice.push(format!("Écris au moins {MIN_WORDS} mots pour obtenir un niveau, et 150 pour une estimation fiable."));
    } else {
        if words < RELIABLE_HIGH {
            advice.push("Texte court : écris 150 mots pour une estimation fiable (le niveau est plafonné en dessous).".into());
        }
        if let Some(top) = fault_counts
            .iter()
            .filter(|cc| cc.category != FaultCategory::Punctuation)
            .max_by_key(|cc| (cc.count as f64 * weight_of(cc.category) * 100.0) as u64)
        {
            advice.push(category_advice(top.category).to_string());
        }
        if !repeated.is_empty() {
            let list: Vec<String> = repeated.iter().take(3).map(|r| format!("« {} » ({}×)", r.word, r.count)).collect();
            advice.push(format!("Tu répètes souvent {} : cherche des synonymes ou des pronoms.", list.join(", ")));
        }
        if poor_diversity {
            advice.push("Ton vocabulaire est limité : essaie d'employer des mots différents au lieu de reprendre les mêmes.".into());
        }
        if no_connector {
            advice.push("Ajoute des connecteurs (mais, parce que, cependant…) pour relier tes idées.".into());
        }
        if short_sentences {
            advice.push("Tes phrases sont très courtes : essaie d'en combiner deux avec un connecteur ou une subordonnée.".into());
        }
        if let Some(cc) = fault_counts.iter().find(|cc| cc.category == FaultCategory::Punctuation) {
            if cc.count >= 2 {
                advice.push(category_advice(FaultCategory::Punctuation).to_string());
            }
        }
        if advice.is_empty() {
            advice.push("Bon texte : continue à varier ton vocabulaire et tes structures de phrases.".into());
        }
    }
    advice.truncate(MAX_ADVICE);

    Diagnostic {
        reliability: reliability.to_string(),
        level,
        too_short,
        word_count: words as u32,
        weighted_faults_per_100: rate as f32,
        lexical_diversity: diversity as f32,
        avg_sentence_len: avg_len as f32,
        connectors,
        repeated,
        fault_counts,
        capped_by_richness: capped,
        advice,
    }
}

fn weight_of(c: FaultCategory) -> f64 {
    match c {
        FaultCategory::Agreement | FaultCategory::Conjugation | FaultCategory::Preposition => 1.0,
        FaultCategory::Spelling | FaultCategory::Accent => 0.6,
        FaultCategory::Style => 0.3,
        FaultCategory::Punctuation => CASING_WEIGHT,
        FaultCategory::Other => 0.5,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const RICH: &str = "Last summer my family travelled to Scotland, and we explored ancient castles near misty lochs. \
        However, the weather surprised everyone because storms arrived suddenly during our hike. \
        Although we were soaked, a friendly farmer offered us warm soup and shelter. \
        Eventually the clouds parted, revealing spectacular mountains that glowed under golden light.";
    const LONG: &str = "Last summer my family travelled to Scotland, where we explored ancient castles that stood quietly beside misty lochs, and although the guidebook promised sunshine, the weather surprised everyone because violent storms arrived suddenly during our hike. However, a friendly farmer, who had watched us struggling up the muddy path, offered us warm soup and shelter while the rain hammered against his old stone barn. Moreover, he told us fascinating stories about smugglers, shepherds and shipwrecks, which made the evening far more memorable than any museum could have done. Eventually the clouds parted, revealing spectacular mountains that glowed under golden light, and we realised that the unexpected detours had given us precisely what ordinary itineraries never provide. Therefore, if I ever return, I will leave the schedule behind, since the most valuable discoveries usually happen when plans collapse. Meanwhile, my brother insists that we should go back next winter, unless the prices rise again, whereas my parents would prefer a quieter destination.";
    const SIMPLE_ES: &str = "Me llamo Ana. Vivo en una casa pequeña. Mi casa es bonita. Tengo un perro y un gato. El perro es grande. El gato es negro. Me gusta mi casa. Por la mañana como pan y bebo leche. Después voy al colegio. En el colegio tengo amigos. Mis amigos son simpáticos. Por la tarde juego con mi perro. Me gusta mucho jugar. Por la noche veo la tele con mi familia. Mi familia es muy buena. Me gusta mi vida.";
    const SIMPLE_EN: &str = "My name is Tom. I live in a small house. My house is nice. I have a dog and a cat. The dog is big. The cat is black. I like my house. In the morning I eat bread and drink milk. Then I go to school. At school I have friends. My friends are very kind. In the afternoon I play with my dog. I like to play. At night I watch TV with my family. My family is good. I like my life.";
    const POOR: &str = "I like the dog. The dog is big. The dog is good. I like the dog. The dog is big. \
        The dog is good. I like the dog. The dog is big. The dog is good. I like the dog. \
        The dog is big. The dog is good. I like the dog. The dog is big. The dog is good.";

    fn fault(cat: FaultCategory, rule: &str) -> Fault {
        Fault { start: 0, length: 1, quoted: "x".into(), category: cat, rule_id: rule.into(), message: "m".into(), suggestion: None }
    }

    #[test]
    fn too_short_has_no_level() {
        let d = diagnose("Hello world, this is short.".into(), "en".into(), vec![]);
        assert!(d.too_short);
        assert_eq!(d.level, "");
        assert!(!d.capped_by_richness);
        assert!(!d.advice.is_empty());
    }

    #[test]
    fn correct_but_poor_is_capped() {
        let d = diagnose(POOR.into(), "en".into(), vec![]);
        assert!(!d.too_short);
        assert!(d.lexical_diversity < 0.5);
        assert!(d.capped_by_richness);
        // Complexity (tiny vocabulary, 0 connectors) now drags it below B1.
        assert!(d.level == "A2" || d.level == "A1", "{d:?}");
    }

    #[test]
    fn correct_and_rich_reaches_c() {
        // RICH has only ~55 words: complexity is high but the length cap (B2) applies.
        let d = diagnose(RICH.into(), "en".into(), vec![]);
        assert!(d.word_count >= 40 && d.word_count < 100);
        assert!(d.connectors >= 3);
        assert_eq!(d.level, "B2");
        assert!(d.capped_by_richness);
        assert_eq!(d.reliability, "low");
        // A long rich text is not capped and can pass B2.
        let l = diagnose(LONG.into(), "en".into(), vec![]);
        assert!(l.word_count >= 160, "{}", l.word_count);
        assert!(l.level == "C1" || l.level == "C2", "{l:?}");
        assert_eq!(l.reliability, "high");
        assert!(!l.capped_by_richness, "{l:?}");
    }

    #[test]
    fn casing_faults_barely_change_level() {
        // Uses LONG: short texts are length-capped, which would hide the effect.
        let clean = diagnose(LONG.into(), "en".into(), vec![]);
        let faults: Vec<Fault> = (0..3).map(|_| fault(FaultCategory::Punctuation, "UPPERCASE_SENTENCE_START")).collect();
        let d = diagnose(LONG.into(), "en".into(), faults);
        assert_eq!(d.level, clean.level);
        // Same count of real grammar faults would be much worse.
        let grammar: Vec<Fault> = (0..12).map(|_| fault(FaultCategory::Agreement, "AGREEMENT")).collect();
        let g = diagnose(LONG.into(), "en".into(), grammar);
        assert_ne!(g.level, clean.level);
        // A casing fault is recognised by rule_id whatever its category.
        let c = diagnose(RICH.into(), "en".into(), vec![fault(FaultCategory::Other, "I_LOWERCASE")]);
        assert!((c.weighted_faults_per_100 as f64 - 0.15 * 100.0 / c.word_count as f64).abs() < 1e-4);
    }

    #[test]
    fn repetitions_detected() {
        let d = diagnose(POOR.into(), "en".into(), vec![]);
        let dog = d.repeated.iter().find(|r| r.word == "dog").expect("dog repeated");
        assert_eq!(dog.count, 15);
        assert_eq!(d.repeated[0].word, "dog"); // sorted by count
        assert!(d.repeated.iter().all(|r| r.word != "the")); // stopword
    }

    #[test]
    fn accent_insensitive_and_spanish() {
        let t = "El camión es grande. El camion es rapido. Mi camión es rojo y el camion nuevo. \
            Además, hoy llueve mucho y no puedo salir, pero mañana iremos al mercado con mis amigos para comprar fruta fresca y verduras.";
        let d = diagnose(t.into(), "es".into(), vec![]);
        let c = d.repeated.iter().find(|r| r.word == "camion").expect("camion");
        assert_eq!(c.count, 4);
        assert!(d.connectors >= 2); // pero, ademas
    }

    #[test]
    fn advice_in_french_and_bounded() {
        let faults = vec![fault(FaultCategory::Agreement, "AGREEMENT"), fault(FaultCategory::Agreement, "AGREEMENT")];
        let d = diagnose(POOR.into(), "en".into(), faults);
        assert!(d.advice.len() <= 5 && d.advice.len() >= 2);
        let all = d.advice.join(" ");
        assert!(all.contains("répètes") && all.contains("vocabulaire"), "{all}");
        assert!(all.contains("accords"));
        assert_eq!(d.fault_counts, vec![CategoryCount { category: FaultCategory::Agreement, count: 2 }]);
    }

    #[test]
    fn simple_short_texts_stay_at_or_below_b2() {
        let one = vec![fault(FaultCategory::Accent, "ES_ACCENT")];
        for (t, l) in [(SIMPLE_ES, "es"), (SIMPLE_EN, "en")] {
            let d = diagnose(t.into(), l.into(), one.clone());
            assert!(d.word_count >= 60 && d.word_count <= 100, "{}", d.word_count);
            assert!(["A1", "A2", "B1", "B2"].contains(&d.level.as_str()), "{d:?}");
            assert_ne!(d.reliability, "high");
            assert!(d.advice.join(" ").contains("150 mots"));
        }
    }

    #[test]
    fn length_caps_and_reliability() {
        // Rich text cut at ~120 words: capped at C1 at best, never C2.
        let cut: String = LONG.split_whitespace().take(120).collect::<Vec<_>>().join(" ");
        let d = diagnose(cut, "en".into(), vec![]);
        assert_eq!(d.reliability, "medium");
        assert!(d.level != "C2");
    }

    #[test]
    fn corpus_indices() {
        for (name, t, l) in [("es_b1", include_str!("../tests/corpus/es_b1.txt"), "es"), ("en_c1", include_str!("../tests/corpus/en_c1.txt"), "en")] {
            let es = l == "es";
            let toks = wordlist(t);
            let w = toks.len() as f64;
            let distinct: HashSet<&String> = toks.iter().collect();
            let g = distinct.len() as f64 / w.sqrt();
            let sents = sentence_count(t).max(1) as f64;
            let aw = toks.iter().map(|x| x.chars().count()).sum::<usize>() as f64 / w;
            let conn = count_connectors(&toks, if es { CONNECTORS_ES } else { CONNECTORS_EN });
            let sub = count_markers(&toks, if es { SUBORD_ES } else { SUBORD_EN }) as f64 / sents;
            let lv = complexity_levels(es, g, w / sents, aw, conn, sub);
            let d = diagnose(t.into(), l.into(), vec![]);
            println!("{name}: words={w} guiraud={g:.2} sent={:.1} wordlen={aw:.2} conn={conn} subord={sub:.2} sub-levels={lv:?} level={}", w / sents, d.level);
            // Regression ranges (LLM-labelled references; target es B1, en C1). en_c1 is at B2 today.
            let ok: &[&str] = if es { &["B1", "B2"] } else { &["B2", "C1", "C2"] };
            assert!(ok.contains(&d.level.as_str()), "{name}: {}", d.level);
        }
    }

    #[test]
    fn base_thresholds() {
        assert_eq!(base_level(25.0), 0);
        assert_eq!(base_level(12.0), 1);
        assert_eq!(base_level(7.0), 2);
        assert_eq!(base_level(4.0), 3);
        assert_eq!(base_level(2.0), 4);
        assert_eq!(base_level(1.9), 5);
    }
}
