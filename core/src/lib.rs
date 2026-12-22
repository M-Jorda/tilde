//! Tilde core: deterministic logic shared with the Android app through UniFFI.

uniffi::setup_scaffolding!();

mod ai;
mod answers;
mod diagnostic;
mod drills;
mod faults;
mod speech;
mod srs;
mod vocabulary;

pub use ai::{ai_matches, exercise_ok, explanation_ok, words_in_sentence, AiFault};
pub use answers::{align_words, check_answer, cloze_sentence, Verdict, WordDiff};
pub use drills::{bank_drills, conjugation_drills, parse_bank, Drill};
pub use speech::{minimal_pairs, problem_sounds, spoken_diff, spoken_sentences, well_said};
pub use srs::{new_card, review_card, CardState, ReviewRating};
pub use vocabulary::{distinct_words, suggest_words};
pub use faults::{build_faults, Fault, FaultCategory, LtMatch};
pub use diagnostic::{diagnose, CategoryCount, Diagnostic, RepeatedWord};

/// End-to-end smoke test: Kotlin calls this and shows the result on screen.
#[uniffi::export]
pub fn hello(name: String) -> String {
    format!("Hola, {name} — from Rust")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn hello_greets_by_name() {
        assert_eq!(hello("Mel".into()), "Hola, Mel — from Rust");
    }
}
