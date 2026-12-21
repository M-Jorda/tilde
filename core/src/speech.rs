//! Pronunciation without AI: what the recogniser missed, and which sounds it points to.

use crate::answers::{align_words, normalize, Verdict, WordDiff};
use crate::drills::Drill;

const FILLERS_ES: [&str; 4] = ["eh", "em", "mmm", "ehm"];
const FILLERS_EN: [&str; 5] = ["uh", "um", "er", "erm", "mmm"];

/// Alignment of a read sentence with what was recognised. Hesitations are not faults:
/// fillers and immediately repeated words are dropped first.
#[uniffi::export]
pub fn spoken_diff(language: String, expected: String, recognized: String) -> Vec<WordDiff> {
    let fillers: &[&str] = if language == "es" { &FILLERS_ES } else { &FILLERS_EN };
    let target = normalize(&expected);
    let mut words: Vec<String> = Vec::new();
    for w in normalize(&recognized).split_whitespace() {
        let repeated = words.last().is_some_and(|l| l == w) && !target.contains(&format!("{w} {w}"));
        if !fillers.contains(&w) && !repeated {
            words.push(w.to_string());
        }
    }
    align_words(expected, words.join(" "))
}

/// Sounds hard for a French speaker found in the missed words, most frequent first.
#[uniffi::export]
pub fn problem_sounds(language: String, missed: Vec<String>) -> Vec<String> {
    let words: Vec<String> = missed.iter().map(|w| w.to_lowercase()).collect();
    let rules: &[(&str, fn(&str) -> bool)] = if language == "es" {
        &[
            ("r roulé (rr, r initial)", |w| w.contains("rr") || w.starts_with('r')),
            ("jota (j, ge, gi)", |w| w.contains('j') || w.contains("ge") || w.contains("gi")),
            ("z et ce, ci (θ)", |w| w.contains('z') || w.contains("ce") || w.contains("ci")),
            ("ñ", |w| w.contains('ñ')),
            ("accent tonique écrit", |w| w.chars().any(|c| "áéíóú".contains(c))),
        ]
    } else {
        &[
            ("th", |w| w.contains("th")),
            ("h aspiré", |w| w.starts_with('h')),
            ("r anglais", |w| w.contains('r')),
            ("terminaison -ed", |w| w.ends_with("ed")),
            ("i long / i bref", |w| w.contains("ee") || w.contains("ea") || (w.len() <= 4 && w.contains('i'))),
        ]
    };
    let mut found: Vec<(usize, &str)> = rules
        .iter()
        .map(|(name, matches)| (words.iter().filter(|w| matches(w)).count(), *name))
        .filter(|(n, _)| *n > 0)
        .collect();
    found.sort_by(|a, b| b.0.cmp(&a.0));
    found.into_iter().map(|(_, name)| name.to_string()).collect()
}

/// True when two diff entries are all correct or only differ by accents.
#[uniffi::export]
pub fn well_said(diff: Vec<WordDiff>) -> bool {
    diff.iter().all(|d| d.verdict != Verdict::Wrong || d.expected.is_empty())
}

const SENTENCES_ES: [&str; 8] = [
    "El perro corre rápido por el parque.",
    "Mi jefe trabaja en un viejo edificio.",
    "Cinco zapatos azules están en la caja.",
    "La niña pequeña sueña con la montaña.",
    "¿Quieres una cerveza o un zumo de naranja?",
    "Ayer llovió mucho en la ciudad.",
    "El ferrocarril llega a las cuatro.",
    "Generalmente desayuno pan con aceite.",
];

const SENTENCES_EN: [&str; 8] = [
    "I think this is the third time.",
    "My brother has a house near the river.",
    "She walked home and watched a film.",
    "These shoes are cheaper than those.",
    "Would you like a cup of coffee?",
    "The weather was very warm yesterday.",
    "He lives three hours from here.",
    "We need to leave before the meeting.",
];

/// Sentences to read aloud or to take as dictation.
#[uniffi::export]
pub fn spoken_sentences(language: String) -> Vec<String> {
    let list: &[&str] = match language.as_str() {
        "es" => &SENTENCES_ES,
        "en" => &SENTENCES_EN,
        _ => &[],
    };
    list.iter().map(|s| s.to_string()).collect()
}

/// Minimal pairs: `prompt` is the other word of the pair, `answer` the first, `hint` the contrast.
#[uniffi::export]
pub fn minimal_pairs(language: String) -> Vec<Drill> {
    let list: &[(&str, &str, &str)] = match language.as_str() {
        "es" => &[
            ("pero", "perro", "r / rr"), ("caro", "carro", "r / rr"), ("casa", "caza", "s / z"),
            ("coser", "cocer", "s / c"), ("pena", "peña", "n / ñ"), ("ajo", "hago", "j / g"),
        ],
        "en" => &[
            ("ship", "sheep", "i bref / long"), ("live", "leave", "i bref / long"),
            ("think", "sink", "th / s"), ("three", "tree", "th / t"),
            ("hair", "air", "h aspiré"), ("bed", "bad", "e / a"),
        ],
        _ => &[],
    };
    list.iter()
        .map(|(a, b, hint)| Drill { prompt: b.to_string(), answer: a.to_string(), hint: hint.to_string() })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn hesitations_do_not_count() {
        let d = spoken_diff("es".into(), "Voy a la playa".into(), "eh voy voy a la em playa".into());
        assert!(well_said(d.clone()));
        assert!(d.iter().all(|w| w.verdict == Verdict::Correct));
    }

    #[test]
    fn missed_words_are_reported_with_their_sounds() {
        let d = spoken_diff("es".into(), "El perro corre".into(), "el pero corre".into());
        assert!(!well_said(d.clone()));
        let missed = d.iter().filter(|w| w.verdict != Verdict::Correct).map(|w| w.expected.clone()).collect();
        assert_eq!(problem_sounds("es".into(), missed), vec!["r roulé (rr, r initial)"]);
    }
}
