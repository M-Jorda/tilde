//! Conversion of LanguageTool matches into verified faults.
//!
//! All offsets are in Unicode code points (Rust `char`s), never bytes or UTF-16 units.
//! `quoted` is always sliced from the text by this code, never taken from the service.

/// Coarse category of a fault, used for stats and UI badges.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum FaultCategory {
    Spelling,
    Accent,
    Agreement,
    Conjugation,
    Punctuation,
    Preposition,
    Style,
    Other,
}

/// A raw match as returned by the LanguageTool service (offsets in code points).
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct LtMatch {
    pub offset: u32,
    pub length: u32,
    pub message: String,
    pub rule_id: String,
    pub category: String,
    pub replacements: Vec<String>,
}

/// A validated fault, with the quoted text extracted from the source text.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct Fault {
    pub start: u32,
    pub length: u32,
    pub quoted: String,
    pub category: FaultCategory,
    pub rule_id: String,
    pub message: String,
    pub suggestion: Option<String>,
}

/// Classify by `rule_id` first (more specific), then by LanguageTool `category`.
pub(crate) fn classify(rule_id: &str, category: &str) -> FaultCategory {
    let r = rule_id.to_uppercase();
    let c = category.to_uppercase();
    let has = |s: &str, keys: &[&str]| keys.iter().any(|k| s.contains(k));

    // Rule id patterns. Order matters: accent before spelling (spellers often flag accents).
    if has(&r, &["ACCENT", "DIACRIT"]) {
        FaultCategory::Accent
    } else if has(&r, &["MORFOLOGIK", "HUNSPELL", "SPELLER", "SPELLING", "TYPO"]) {
        FaultCategory::Spelling
    } else if has(&r, &["AGREEMENT", "CONCORD", "SUBJECT_VERB", "GENDER", "NUMBER_AGR"]) {
        FaultCategory::Agreement
    } else if has(&r, &["VERB", "TENSE", "CONJUG", "SUBJUNCTIVE"]) {
        FaultCategory::Conjugation
    } else if has(&r, &["PREP"]) {
        FaultCategory::Preposition
    } else if has(&r, &["COMMA", "PUNCT", "UPPERCASE_SENTENCE", "WHITESPACE", "QUOTE"]) {
        FaultCategory::Punctuation
    } else if has(&r, &["STYLE", "REDUNDAN", "WORDINESS"]) {
        FaultCategory::Style
    // Fall back on the LanguageTool category.
    } else if has(&c, &["TYPOS", "SPELL"]) {
        FaultCategory::Spelling
    } else if has(&c, &["PUNCTUATION", "TYPOGRAPHY", "CASING"]) {
        FaultCategory::Punctuation
    } else if has(&c, &["STYLE", "REDUNDANCY", "PLAIN_ENGLISH"]) {
        FaultCategory::Style
    } else if has(&c, &["AGREEMENT"]) {
        FaultCategory::Agreement
    } else if has(&c, &["VERB", "TENSE"]) {
        FaultCategory::Conjugation
    } else if has(&c, &["PREPOSITION"]) {
        FaultCategory::Preposition
    } else {
        FaultCategory::Other
    }
}

/// Build faults from LanguageTool matches.
///
/// - Rejects empty matches and matches that fall outside the text.
/// - Extracts `quoted` from `text` (offsets are code points).
/// - Keeps the first of any overlapping/duplicate matches (input order).
/// - Returns faults sorted by `start`.
#[uniffi::export]
pub fn build_faults(text: String, matches: Vec<LtMatch>) -> Vec<Fault> {
    let chars: Vec<char> = text.chars().collect();
    let total = chars.len() as u64;
    let mut kept: Vec<Fault> = Vec::new();

    for m in matches {
        let start = m.offset as u64;
        let end = start + m.length as u64;
        if m.length == 0 || end > total {
            continue;
        }
        if kept
            .iter()
            .any(|f| start < f.start as u64 + f.length as u64 && (f.start as u64) < end)
        {
            continue;
        }
        let quoted: String = chars[start as usize..end as usize].iter().collect();
        let suggestion = m.replacements.into_iter().find(|r| !r.is_empty());
        kept.push(Fault {
            start: m.offset,
            length: m.length,
            quoted,
            category: classify(&m.rule_id, &m.category),
            rule_id: m.rule_id,
            message: m.message,
            suggestion,
        });
    }
    kept.sort_by_key(|f| f.start);
    kept
}

#[cfg(test)]
mod tests {
    use super::*;

    fn m(offset: u32, length: u32, rule: &str, cat: &str, repl: &[&str]) -> LtMatch {
        LtMatch {
            offset,
            length,
            message: "msg".into(),
            rule_id: rule.into(),
            category: cat.into(),
            replacements: repl.iter().map(|s| s.to_string()).collect(),
        }
    }

    #[test]
    fn empty_text_rejects_everything() {
        assert!(build_faults("".into(), vec![m(0, 1, "X", "Y", &[])]).is_empty());
        assert!(build_faults("".into(), vec![]).is_empty());
    }

    #[test]
    fn accents_and_enye_use_code_points() {
        // "é" and "ñ" are 2 bytes in UTF-8 but 1 code point.
        let text = "Él mañana está aquí".to_string();
        let f = build_faults(text, vec![m(3, 6, "MORFOLOGIK_RULE_ES", "TYPOS", &["mañana"])]);
        assert_eq!(f.len(), 1);
        assert_eq!(f[0].quoted, "mañana");
        assert_eq!(f[0].start, 3);
        assert_eq!(f[0].suggestion.as_deref(), Some("mañana"));
    }

    #[test]
    fn emoji_counts_as_one_code_point() {
        // "😀" is 4 bytes UTF-8, 2 UTF-16 units, 1 code point.
        let text = "😀 helo world".to_string();
        let f = build_faults(text, vec![m(2, 4, "MORFOLOGIK_RULE_EN_US", "TYPOS", &["hello"])]);
        assert_eq!(f.len(), 1);
        assert_eq!(f[0].quoted, "helo");
    }

    #[test]
    fn out_of_bounds_is_rejected() {
        let text = "hello".to_string();
        let ms = vec![
            m(3, 5, "A", "B", &[]),          // end beyond text
            m(5, 1, "A", "B", &[]),          // starts at end
            m(u32::MAX, 10, "A", "B", &[]),  // overflow-safe
            m(0, 0, "A", "B", &[]),          // empty segment
            m(0, 5, "A", "B", &[]),          // exactly the text: ok
        ];
        let f = build_faults(text, ms);
        assert_eq!(f.len(), 1);
        assert_eq!(f[0].quoted, "hello");
    }

    #[test]
    fn overlap_keeps_first_and_drops_duplicates() {
        let text = "abcdefghij".to_string();
        let ms = vec![
            m(2, 4, "FIRST", "", &[]),  // 2..6
            m(4, 4, "SECOND", "", &[]), // overlaps -> dropped
            m(2, 4, "DUP", "", &[]),    // duplicate -> dropped
            m(6, 2, "ADJ", "", &[]),    // adjacent, kept
            m(0, 2, "BEFORE", "", &[]), // adjacent before, kept
        ];
        let f = build_faults(text, ms);
        let ids: Vec<&str> = f.iter().map(|x| x.rule_id.as_str()).collect();
        assert_eq!(ids, vec!["BEFORE", "FIRST", "ADJ"]); // sorted by start
    }

    #[test]
    fn first_wins_even_if_later_in_text() {
        let text = "abcdefghij".to_string();
        let f = build_faults(text, vec![m(5, 3, "A", "", &[]), m(3, 3, "B", "", &[])]);
        assert_eq!(f.len(), 1);
        assert_eq!(f[0].rule_id, "A");
    }

    #[test]
    fn suggestion_is_first_non_empty_or_none() {
        let t = "abc".to_string();
        let f = build_faults(t.clone(), vec![m(0, 1, "A", "", &["", "x", "y"])]);
        assert_eq!(f[0].suggestion.as_deref(), Some("x"));
        let f = build_faults(t, vec![m(0, 1, "A", "", &[])]);
        assert_eq!(f[0].suggestion, None);
    }

    #[test]
    fn classify_by_rule_id() {
        use FaultCategory::*;
        assert_eq!(classify("MORFOLOGIK_RULE_EN_US", "TYPOS"), Spelling);
        assert_eq!(classify("ES_ACCENT_MISSING", "TYPOS"), Accent); // rule beats category
        assert_eq!(classify("SUBJECT_VERB_AGREEMENT", "GRAMMAR"), Agreement);
        assert_eq!(classify("VERB_FORM", "GRAMMAR"), Conjugation);
        assert_eq!(classify("PREPOSITION_MISUSE", "GRAMMAR"), Preposition);
        assert_eq!(classify("COMMA_PARENTHESIS_WHITESPACE", "TYPOGRAPHY"), Punctuation);
        assert_eq!(classify("EN_STYLE_X", "GRAMMAR"), Style);
    }

    #[test]
    fn classify_by_category_fallback() {
        use FaultCategory::*;
        assert_eq!(classify("UNKNOWN_1", "TYPOS"), Spelling);
        assert_eq!(classify("UNKNOWN_2", "PUNCTUATION"), Punctuation);
        assert_eq!(classify("UNKNOWN_3", "STYLE"), Style);
        assert_eq!(classify("UNKNOWN_4", "GRAMMAR"), Other);
        assert_eq!(classify("", ""), Other);
        assert_eq!(classify("lowercase_accent", ""), Accent); // case-insensitive
    }

    #[test]
    fn category_is_set_on_fault() {
        let f = build_faults("hello".into(), vec![m(0, 5, "X", "PUNCTUATION", &[])]);
        assert_eq!(f[0].category, FaultCategory::Punctuation);
    }
}
