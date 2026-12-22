//! Code checks on AI answers obtained without the PC service: what the model invented is dropped.

use crate::faults::LtMatch;

/// A fault as reported by a model, before any check.
#[derive(Debug, Clone, uniffi::Record)]
pub struct AiFault {
    pub quoted: String,
    pub correction: String,
    pub explanation: String,
    /// One of the `FaultCategory` names, in any case.
    pub category: String,
}

/// Locate each quoted fault in the text (code point offsets). Faults that are not there, or that
/// change nothing, are dropped. A whole word is preferred to the same letters inside a word.
#[uniffi::export]
pub fn ai_matches(text: String, faults: Vec<AiFault>) -> Vec<LtMatch> {
    let chars: Vec<char> = text.chars().collect();
    let mut taken = vec![false; chars.len()];
    let mut out = Vec::new();
    for f in faults {
        let q: Vec<char> = f.quoted.chars().collect();
        if q.is_empty() || f.quoted == f.correction || q.len() > chars.len() {
            continue;
        }
        let free: Vec<usize> = (0..=chars.len() - q.len())
            .filter(|&i| chars[i..i + q.len()] == q[..] && !taken[i..i + q.len()].contains(&true))
            .collect();
        let whole = |i: usize| {
            (i == 0 || !chars[i - 1].is_alphanumeric())
                && chars.get(i + q.len()).map_or(true, |c| !c.is_alphanumeric())
        };
        let Some(at) = free.iter().copied().find(|&i| whole(i)).or_else(|| free.first().copied()) else {
            continue;
        };
        taken[at..at + q.len()].fill(true);
        out.push(LtMatch {
            offset: at as u32,
            length: q.len() as u32,
            message: f.explanation,
            rule_id: format!("AI_{}", f.category.to_uppercase()),
            category: String::new(),
            replacements: vec![f.correction],
        });
    }
    out
}

/// The corrected sentence must be the sentence with the fault, and only the fault, replaced.
#[uniffi::export]
pub fn explanation_ok(sentence: String, start: u32, length: u32, correction: String, corrected: String) -> bool {
    let chars: Vec<char> = sentence.chars().collect();
    let (s, end) = (start as usize, start as usize + length as usize);
    if length == 0 || end > chars.len() || correction.trim().is_empty() {
        return false;
    }
    let quoted: String = chars[s..end].iter().collect();
    let fixed: String = chars[..s]
        .iter()
        .copied()
        .chain(correction.chars())
        .chain(chars[end..].iter().copied())
        .collect();
    correction != quoted && corrected == fixed
}

/// One blank, a usable answer, and the prompt does not give it away.
#[uniffi::export]
pub fn exercise_ok(prompt: String, answer: String) -> bool {
    let answer = answer.trim().to_lowercase();
    prompt.matches("___").count() == 1
        && !answer.is_empty()
        && !answer.contains("___")
        && !prompt.to_lowercase().split(|c: char| !c.is_alphanumeric()).any(|w| w == answer)
}

/// Comments on a recording may only be about words of the sentence.
#[uniffi::export]
pub fn words_in_sentence(sentence: String, words: Vec<String>) -> bool {
    let said = crate::vocabulary::distinct_words(sentence);
    words
        .iter()
        .all(|w| crate::vocabulary::distinct_words(w.clone()).iter().all(|x| said.contains(x)))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::faults::{build_faults, FaultCategory};

    fn fault(quoted: &str, correction: &str, category: &str) -> AiFault {
        AiFault { quoted: quoted.into(), correction: correction.into(), explanation: "e".into(), category: category.into() }
    }

    #[test]
    fn invented_faults_are_dropped_and_whole_words_preferred() {
        let text = "😀 Sesame es un sol, es rico.".to_string();
        let got = ai_matches(
            text.clone(),
            vec![fault("es", "está", "conjugation"), fault("gato", "gata", "agreement"), fault("sol", "sol", "other")],
        );
        assert_eq!(got.len(), 1);
        assert_eq!(got[0].offset, 9);
        let faults = build_faults(text, got);
        assert_eq!(faults[0].category, FaultCategory::Conjugation);
        assert_eq!(faults[0].suggestion.as_deref(), Some("está"));
    }

    #[test]
    fn explanation_may_only_change_the_fault() {
        let ok = |c: &str| explanation_ok("muy rico.".into(), 4, 4, "rica".into(), c.into());
        assert!(ok("muy rica."));
        assert!(!ok("muy buena."));
        assert!(!explanation_ok("a".into(), 5, 2, "b".into(), "b".into()));
    }

    #[test]
    fn exercises_and_comments() {
        assert!(exercise_ok("La sopa está ___.".into(), "rica".into()));
        assert!(!exercise_ok("rica ___".into(), "rica".into()));
        assert!(!exercise_ok("sin hueco".into(), "a".into()));
        assert!(words_in_sentence("El perro corre.".into(), vec!["Perro".into()]));
        assert!(!words_in_sentence("El perro corre.".into(), vec!["gato".into()]));
    }
}
