//! Deterministic checking of typed answers, alignment of texts, and sentence extraction.

use unicode_normalization::UnicodeNormalization;

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum Verdict {
    Correct,
    /// Right letters, wrong or missing accents (ñ counts as a letter of its own).
    AccentOnly,
    Wrong,
}

/// Lower case, NFC, punctuation dropped, single spaces.
pub(crate) fn normalize(s: &str) -> String {
    let lowered: String = s.nfc().collect::<String>().to_lowercase();
    lowered
        .replace('’', "'")
        .split(|c: char| !(c.is_alphanumeric() || c == '\'' || c == '-'))
        .filter(|w| !w.is_empty())
        .collect::<Vec<_>>()
        .join(" ")
}

pub(crate) fn strip_accents(s: &str) -> String {
    s.chars()
        .map(|c| match c {
            'á' | 'à' | 'â' => 'a',
            'é' | 'è' | 'ê' => 'e',
            'í' | 'ì' | 'î' => 'i',
            'ó' | 'ò' | 'ô' => 'o',
            'ú' | 'ù' | 'û' | 'ü' => 'u',
            other => other,
        })
        .collect()
}

#[uniffi::export]
pub fn check_answer(expected: String, given: String) -> Verdict {
    let (e, g) = (normalize(&expected), normalize(&given));
    if e == g {
        Verdict::Correct
    } else if strip_accents(&e) == strip_accents(&g) {
        Verdict::AccentOnly
    } else {
        Verdict::Wrong
    }
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct WordDiff {
    /// Empty when the word was added by the user.
    pub expected: String,
    /// Empty when the word is missing.
    pub given: String,
    pub verdict: Verdict,
}

/// Word-level alignment (edit distance) of what was written against what was expected.
#[uniffi::export]
pub fn align_words(expected: String, given: String) -> Vec<WordDiff> {
    let e: Vec<String> = normalize(&expected).split_whitespace().map(String::from).collect();
    let g: Vec<String> = normalize(&given).split_whitespace().map(String::from).collect();
    let cost = |i: usize, j: usize| match check_answer(e[i].clone(), g[j].clone()) {
        Verdict::Correct => 0usize,
        Verdict::AccentOnly => 1,
        Verdict::Wrong => 3,
    };
    const GAP: usize = 2;
    let mut d = vec![vec![0usize; g.len() + 1]; e.len() + 1];
    for i in 0..=e.len() {
        for j in 0..=g.len() {
            d[i][j] = if i == 0 {
                j * GAP
            } else if j == 0 {
                i * GAP
            } else {
                (d[i - 1][j - 1] + cost(i - 1, j - 1))
                    .min(d[i - 1][j] + GAP)
                    .min(d[i][j - 1] + GAP)
            };
        }
    }
    let (mut i, mut j) = (e.len(), g.len());
    let mut out = Vec::new();
    while i > 0 || j > 0 {
        if i > 0 && j > 0 && d[i][j] == d[i - 1][j - 1] + cost(i - 1, j - 1) {
            let verdict = check_answer(e[i - 1].clone(), g[j - 1].clone());
            out.push(WordDiff { expected: e[i - 1].clone(), given: g[j - 1].clone(), verdict });
            i -= 1;
            j -= 1;
        } else if i > 0 && d[i][j] == d[i - 1][j] + GAP {
            out.push(WordDiff { expected: e[i - 1].clone(), given: String::new(), verdict: Verdict::Wrong });
            i -= 1;
        } else {
            out.push(WordDiff { expected: String::new(), given: g[j - 1].clone(), verdict: Verdict::Wrong });
            j -= 1;
        }
    }
    out.reverse();
    out
}

/// The sentence holding a fault, with the faulty segment replaced by `___`.
/// Offsets are code points; an out-of-bounds segment gives an empty string.
#[uniffi::export]
pub fn cloze_sentence(text: String, start: u32, length: u32) -> String {
    let chars: Vec<char> = text.chars().collect();
    let (s, len) = (start as usize, length as usize);
    if len == 0 || s.checked_add(len).map_or(true, |end| end > chars.len()) {
        return String::new();
    }
    let ends = |c: &char| matches!(c, '.' | '!' | '?' | '\n' | '…');
    let from = chars[..s].iter().rposition(ends).map_or(0, |p| p + 1);
    let to = chars[s + len..].iter().position(ends).map_or(chars.len(), |p| s + len + p + 1);
    let before: String = chars[from..s].iter().collect();
    let after: String = chars[s + len..to].iter().collect();
    format!("{}___{}", before.trim_start(), after.trim_end())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn verdicts() {
        assert_eq!(check_answer("Está".into(), " está. ".into()), Verdict::Correct);
        assert_eq!(check_answer("está".into(), "esta".into()), Verdict::AccentOnly);
        assert_eq!(check_answer("año".into(), "ano".into()), Verdict::Wrong);
        // Decomposed input (e + combining acute) is the same word.
        assert_eq!(check_answer("qué".into(), "que\u{301}".into()), Verdict::Correct);
    }

    #[test]
    fn alignment_finds_missing_and_added_words() {
        let d = align_words("voy a la playa".into(), "voy la playa hoy".into());
        assert_eq!(d.iter().filter(|w| w.given.is_empty()).count(), 1);
        assert_eq!(d.iter().filter(|w| w.expected.is_empty()).count(), 1);
        assert_eq!(d.iter().filter(|w| w.verdict == Verdict::Correct).count(), 3);
    }

    #[test]
    fn cloze_keeps_only_the_sentence() {
        let t = "😀 Hola. Ayer comimos muy rico. Adiós.";
        let start = t[..t.find("rico").unwrap()].chars().count() as u32;
        assert_eq!(cloze_sentence(t.into(), start, 4), "Ayer comimos muy ___.");
        assert_eq!(cloze_sentence(t.into(), 500, 2), "");
        assert_eq!(cloze_sentence(t.into(), 0, 0), "");
    }
}
