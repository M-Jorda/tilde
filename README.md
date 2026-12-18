# Tilde

A small, sober Android app to learn languages (Spanish first, English second),
with a French interface. Local-first: the core works without AI and without a network.

**Status:** early work in progress. Step 1 is done: Kotlin + Jetpack Compose UI
calling a Rust core through UniFFI.

## Architecture

- `core/` — Rust library (deterministic logic: spaced repetition, text comparison, error
  classification), exposed to Kotlin with [UniFFI](https://mozilla.github.io/uniffi-rs/).
- `app/` — Android app in Kotlin and Jetpack Compose.
- AI features (explanations, generated exercises) are planned as an optional layer whose
  outputs are always checked by code before being shown.

## Build

Requirements: Rust (with the `aarch64-linux-android` and `x86_64-linux-android` targets),
`cargo-ndk`, Android SDK + NDK 27, JDK 17.

```sh
./build.sh          # tests, native libs, Kotlin bindings, debug APK
./build.sh install  # same, then install on the connected device with adb
```

## License

MIT
