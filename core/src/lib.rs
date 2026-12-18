//! Tilde core: deterministic logic shared with the Android app through UniFFI.

uniffi::setup_scaffolding!();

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
