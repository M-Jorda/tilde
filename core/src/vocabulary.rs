//! Vocabulary to broaden: frequent words of the user's level band that they never use.
//! The frequency list (most frequent first) is data passed in by the app.

use std::collections::HashSet;

use crate::answers::{normalize, strip_accents};

/// Ranks (0-based) covered by each level.
fn band(level: &str) -> (usize, usize) {
    match level {
        "A1" => (0, 600),
        "A2" => (600, 1200),
        "B1" => (1200, 2500),
        "B2" => (2500, 4500),
        "C1" => (4500, 8000),
        "C2" => (8000, 12000),
        _ => (1200, 2500),
    }
}

/// The distinct words of a text, normalised.
#[uniffi::export]
pub fn distinct_words(text: String) -> Vec<String> {
    let mut seen = HashSet::new();
    normalize(&text)
        .split_whitespace()
        .filter(|w| w.chars().all(char::is_alphabetic) && seen.insert(w.to_string()))
        .map(String::from)
        .collect()
}

/// Up to `count` words of the band absent from `known`, spread across the band.
/// `seed` varies the selection from one day to the next.
#[uniffi::export]
pub fn suggest_words(frequency: Vec<String>, known: Vec<String>, level: String, count: u32, seed: u32) -> Vec<String> {
    let known: HashSet<String> = known.iter().map(|w| strip_accents(&w.to_lowercase())).collect();
    let (from, to) = band(&level);
    let pool: Vec<&String> = frequency
        .iter()
        .take(to)
        .skip(from)
        // Crude inflection filter: a word sharing its first five letters with a used one counts as used.
        .filter(|w| {
            let bare = strip_accents(w);
            let stem: String = bare.chars().take(5).collect();
            !known.contains(&bare) && !(stem.chars().count() == 5 && known.iter().any(|k| k.starts_with(&stem)))
        })
        .collect();
    if pool.is_empty() {
        return Vec::new();
    }
    let count = (count as usize).min(pool.len());
    let step = pool.len() / count.max(1);
    (0..count).map(|i| pool[(seed as usize % step.max(1)) + i * step].clone()).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn list() -> Vec<String> {
        (0..1300).map(|i| format!("w{i}")).collect()
    }

    #[test]
    fn suggests_unknown_words_of_the_band() {
        let got = suggest_words(list(), vec!["w600".into()], "A2".into(), 10, 0);
        assert_eq!(got.len(), 10);
        assert!(!got.contains(&"w600".to_string()));
        assert!(got.iter().all(|w| w[1..].parse::<u32>().unwrap() >= 600));
        assert_eq!(got.iter().collect::<HashSet<_>>().len(), 10);
    }

    #[test]
    fn inflections_of_used_words_are_skipped() {
        let list = vec!["trabajo".to_string(), "playa".to_string()];
        assert_eq!(suggest_words(list, vec!["trabajamos".into()], "A1".into(), 5, 3), vec!["playa"]);
    }

    #[test]
    fn empty_pool() {
        assert!(suggest_words(vec![], vec![], "B1".into(), 5, 0).is_empty());
    }
}
