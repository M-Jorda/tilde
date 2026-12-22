# Tilde

A small, sober Android app to learn languages (Spanish first, English second),
with a French interface. Local-first: the core works without AI and without a network.

**Status:** early work in progress, not yet tried on a real phone.

## Features

- Self-assessment and written diagnostic (LanguageTool), fault notebook.
- Spaced repetition (FSRS): cards from your own faults, a small exercise bank, conjugation.
- Vocabulary to broaden, from frequency lists.
- Speaking and listening: Android speech synthesis and recognition, dictation, minimal pairs.
- Optional AI (explanations, new exercises, opinion on a recording), checked by code, with your
  own Gemini API key. Requests made while the service is unreachable are sent later.
- Import your own exercises: one per line, `sentence with ___`, answer and hint, tab-separated.

## Architecture

- `core/`: Rust library with the deterministic logic, exposed to Kotlin with
  [UniFFI](https://mozilla.github.io/uniffi-rs/).
- `app/`: Android app in Kotlin and Jetpack Compose.
- `server/`: Python (FastAPI) service that you run on your own computer.

## Without a server

Enter your own [Gemini API key](https://aistudio.google.com/apikey) in the app settings: text
correction, explanations, exercises and pronunciation then use Gemini directly (your texts and
recordings go to Google). Exercises, vocabulary and dictation need no network at all.

## Optional server

It adds correction by LanguageTool, a local rule-based checker.

```sh
cd server
python3 -m venv .venv && .venv/bin/pip install -r requirements.txt
cp .env.example .env               # see "Keys" below
./lancer_languagetool.sh &         # local LanguageTool, needs Docker
.venv/bin/uvicorn app.main:app --env-file .env --host 127.0.0.1 --port 8000
```

To reach it from a phone, publish it over HTTPS on a private network, then enter its address in
the app settings.

### Keys

Each person uses their own Gemini API key.

- **You run the service for yourself:** set `GEMINI_API_KEY` in `.env`. Set `TILDE_ACCESS_KEY`
  as well if anyone else can reach the address, and enter it in the app.
- **You let others use your service:** set `TILDE_GUEST_KEY` and give it to them. Each of them
  enters it in the app with their own Gemini key; yours is never used for them. The app only
  sends a personal key over HTTPS. Their texts and recordings go through your computer.

## Build

Requirements: Rust (with the `aarch64-linux-android` and `x86_64-linux-android` targets),
`cargo-ndk`, Android SDK + NDK 27, JDK 17.

```sh
./build.sh          # tests, native libs, Kotlin bindings, debug APK
./build.sh install  # same, then install on the connected device with adb
```

## License

Code: MIT. Word lists in `app/src/main/assets/vocab/`: CC BY-SA 4.0, derived from
[wordfreq](https://github.com/rspeer/wordfreq) (see `LICENSE.txt` there).
