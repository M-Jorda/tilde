//! Spaced repetition: a thin, FFI-friendly layer over FSRS (`rs-fsrs`).
//! Times are Unix milliseconds so that Kotlin can store them as-is.

use rs_fsrs::{Card, Rating, State, FSRS};

#[derive(Debug, Clone, Copy, PartialEq, uniffi::Record)]
pub struct CardState {
    pub due_ms: i64,
    pub stability: f64,
    pub difficulty: f64,
    pub elapsed_days: i64,
    pub scheduled_days: i64,
    pub reps: i32,
    pub lapses: i32,
    /// 0 new, 1 learning, 2 review, 3 relearning.
    pub state: u8,
    pub last_review_ms: i64,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum ReviewRating {
    Again,
    Hard,
    Good,
    Easy,
}

#[uniffi::export]
pub fn new_card(now_ms: i64) -> CardState {
    CardState {
        due_ms: now_ms,
        stability: 0.0,
        difficulty: 0.0,
        elapsed_days: 0,
        scheduled_days: 0,
        reps: 0,
        lapses: 0,
        state: 0,
        last_review_ms: now_ms,
    }
}

#[uniffi::export]
pub fn review_card(card: CardState, rating: ReviewRating, now_ms: i64) -> CardState {
    // A timestamp chrono cannot represent leaves the card untouched.
    let (Some(now), Some(due), Some(last)) = (
        chrono::DateTime::from_timestamp_millis(now_ms),
        chrono::DateTime::from_timestamp_millis(card.due_ms),
        chrono::DateTime::from_timestamp_millis(card.last_review_ms),
    ) else {
        return card;
    };
    let input = Card {
        due,
        stability: card.stability,
        difficulty: card.difficulty,
        elapsed_days: card.elapsed_days,
        scheduled_days: card.scheduled_days,
        reps: card.reps,
        lapses: card.lapses,
        state: match card.state {
            1 => State::Learning,
            2 => State::Review,
            3 => State::Relearning,
            _ => State::New,
        },
        last_review: last,
    };
    let rating = match rating {
        ReviewRating::Again => Rating::Again,
        ReviewRating::Hard => Rating::Hard,
        ReviewRating::Good => Rating::Good,
        ReviewRating::Easy => Rating::Easy,
    };
    let c = FSRS::default().next(input, now, rating).card;
    CardState {
        due_ms: c.due.timestamp_millis(),
        stability: c.stability,
        difficulty: c.difficulty,
        elapsed_days: c.elapsed_days,
        scheduled_days: c.scheduled_days,
        reps: c.reps,
        lapses: c.lapses,
        state: c.state as u8,
        last_review_ms: c.last_review.timestamp_millis(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const NOW: i64 = 1_800_000_000_000;
    const DAY: i64 = 86_400_000;

    #[test]
    fn good_pushes_further_than_again() {
        let again = review_card(new_card(NOW), ReviewRating::Again, NOW);
        let easy = review_card(new_card(NOW), ReviewRating::Easy, NOW);
        assert!(again.due_ms > NOW);
        assert!(easy.due_ms - NOW >= DAY);
        assert!(easy.due_ms > again.due_ms);
    }

    #[test]
    fn intervals_grow_with_successive_good_reviews() {
        let mut card = review_card(new_card(NOW), ReviewRating::Easy, NOW);
        let first = card.scheduled_days;
        card = review_card(card, ReviewRating::Good, card.due_ms);
        assert!(card.scheduled_days > first);
        assert_eq!(card.reps, 2);
    }

    #[test]
    fn absurd_timestamp_is_ignored() {
        let card = new_card(NOW);
        assert_eq!(review_card(card, ReviewRating::Good, i64::MAX), card);
    }
}
