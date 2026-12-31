# AHuman — Personalised On-Device AI Reply Assistant for WhatsApp (Android)

[![Android CI](https://github.com/bitsofprakhar/AHuman/actions/workflows/android-ci.yml/badge.svg)](https://github.com/bitsofprakhar/AHuman/actions/workflows/android-ci.yml)
![Kotlin](https://img.shields.io/badge/Kotlin-2.0.21-7F52FF?logo=kotlin&logoColor=white)
![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2028--35)-3DDC84?logo=android&logoColor=white)
![On-device](https://img.shields.io/badge/AI-100%25%20on--device-134E3A)
![License](https://img.shields.io/badge/License-MIT-green)

> A privacy-first Android assistant that learns **how you write to each person** and suggests replies with a **real Small Language Model running entirely on your phone**. No cloud AI, no paid API, no analytics, no account.

**Status:** `v1.0.0-rc1` — release candidate. Automated verification passes (216 tests, lint clean, native runtime built for arm64). Physical-device verification on a Samsung Galaxy F56 is in progress; see [`FINAL_DEVICE_TESTING.md`](FINAL_DEVICE_TESTING.md).

---

## Highlights

- **100% on-device inference** — llama.cpp (MIT) compiled into the app, running Qwen2.5 0.5B Instruct Q4_K_M on CPU. The only network request is the model download *you* start.
- **Per-contact personalisation without per-contact models** — one shared model plus an encrypted, decaying statistical profile per contact: language (Hindi / English / Hinglish), length, tone, emoji, capitalisation, punctuation, greetings, acknowledgements, phrases, timing and context-dependent styles.
- **Shadow learning** — in Manual mode AHuman writes a private draft, never shows or sends it, and compares it with what you actually wrote. Confidence is a conservative Wilson lower bound over real evaluated outcomes only.
- **Three modes per contact**
  - **Manual learning** — you type every reply; AHuman learns.
  - **Assisted reply** — personalised suggestion with *Send*, *Edit*, *Regenerate*, *Write manually*, *Ignore*, *Pause learning*. Nothing is sent without your tap.
  - **Limited automation** — off by default, opt-in, only short routine low-risk replies, gated by confidence/acceptance thresholds, cooldown, daily limit, auto-reply disclosure and a global emergency stop. Never answers money, OTP, location, medical, legal, relationship, promise or factual questions.
- **Sensitive-content filter** — OTPs, passwords, banking details, payment requests, personal identifiers and links are never learned from, never sent to the model and never auto-replied. English + Hindi + Hinglish.
- **Encrypted storage** — contact profiles, learned preferences and personal facts are AES-256-GCM encrypted with Android Keystore keys. Raw messages and replies are never written to disk. Backups disabled.
- **Personal knowledge** — optional user-saved facts with expiry and per-contact visibility. *"Kaha hai?"* → *"Room pe hu"* when you saved status `Room`; otherwise AHuman asks you instead of inventing.
- **Chat export bootstrap** — optional local import of a WhatsApp `.txt` export you pick, with preview, sender confirmation, sensitive/media filtering and cancellation.

## Screens

| Home | Contacts | Contact profile | Learning progress |
|---|---|---|---|
| Assistant status, AI model readiness, activity, global pause | Authorised / removed / recently detected, search | Identity, permissions, mode, preferences, confidence, reset/delete | Confidence, examples, shadow scores, acceptance, areas to improve |

Plus: Onboarding, Setup, **AI model** (download / pause / resume / cancel / verify / delete / import / readiness test), **Review** (pending suggestions), **Suggestion detail** (send / edit / regenerate / reject / ignore / pause learning), **Personal knowledge**, **Privacy & security settings**, **Diagnostics**, **Chat import**.

## Tech stack

| Layer | Choice |
|---|---|
| Language | Kotlin 2.0.21, Coroutines / Flow |
| UI | Jetpack Compose + Material 3, Navigation Compose |
| Storage | Room 2.6.1 (schema v2, migration 1→2) + Android Keystore AES-256-GCM |
| AI runtime | llama.cpp v1.2.0 (MIT), CPU-only static library via NDK 27.3 + CMake 3.22.1, JNI bridge |
| Default model | **Qwen2.5 0.5B Instruct Q4_K_M** — 491,400,032 bytes (~468.6 MiB), Apache-2.0 |
| Optional models | Qwen2.5 1.5B Instruct Q4_K_M (1.12 GB, Apache-2.0, in-app download); Gemma 3 1B IT (manual GGUF import, Gemma Terms of Use) |
| Build | AGP 8.7.3, Gradle 8.9, compileSdk/targetSdk 35, minSdk 28, `arm64-v8a` |
| Tests | JUnit 4 + Robolectric 4.14.1 (IronRule on JVM, no device required) |

## Download / install

**Release asset:** [`AHuman-v1.0.0-rc1.apk`](https://github.com/bitsofprakhar/AHuman/releases/download/v1.0.0-rc1/AHuman-v1.0.0-rc1.apk) (~48.5 MiB, arm64-v8a, signed with the project's debug key for RC testing — not a Play-publishable key) · [Release page](https://github.com/bitsofprakhar/AHuman/releases/tag/v1.0.0-rc1) · [SHA-256](https://github.com/bitsofprakhar/AHuman/releases/download/v1.0.0-rc1/SHA256SUMS.txt)

1. Copy the APK to your phone and open it (allow *Install unknown apps* for the file manager; choose *Install anyway* if Play Protect warns).
2. Open **AHuman** → **Continue to setup** → grant **Notification access** (AHuman notification access) and **Show notifications**.
3. **Settings → AI model → Download** next to *Qwen2.5 0.5B Instruct (Q4_K_M)* → wait for SHA-256 verification → **Readiness test**.
4. Ask a test contact to send a WhatsApp message → **Contacts → Recently detected → Authorise** → enable **Learning mode**.
5. Reply manually from AHuman's notification for a few messages, then watch **Contact → Learning progress**. At 80% readiness (default) switch the contact to **Assisted reply**.

### Model download requirements

- **The APK does not bundle a model.** The AI suggestion / shadow-draft features need a GGUF model downloaded inside the app; manual replies, learning from your replies and personal-knowledge answers work without it.
- **Default model:** *Qwen2.5 0.5B Instruct (Q4_K_M)* — **491,400,032 bytes (468.64 MiB)** from the official Hugging Face repository (`Qwen/Qwen2.5-0.5B-Instruct-GGUF`), Apache-2.0, SHA-256 `74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db` (verified automatically; a mismatch deletes the file).
- **Space:** keep ≈600 MB free on the phone (≈1.2 GB for the optional Qwen2.5 1.5B Q4_K_M at 1,117,320,736 bytes).
- **Connection:** HTTPS to `huggingface.co` only; downloads can be paused and resumed. This is the only network request the app makes.
- **Hardware:** arm64-v8a phone (e.g. Samsung Galaxy F56), Android 8.0+; ~750 MB RAM while the 0.5B model is loaded; it unloads after 5 minutes idle.
- **Optional manual import:** Gemma 3 1B IT (accept Google's Gemma Terms of Use on Hugging Face, download a Q4 GGUF, then AI model → **Import GGUF**) — see [`MODEL_SETUP.md`](MODEL_SETUP.md).

Step-by-step beginner guide: [`INSTALLATION.md`](INSTALLATION.md) · Model details: [`MODEL_SETUP.md`](MODEL_SETUP.md) · Model rationale: [`MODEL_SELECTION.md`](MODEL_SELECTION.md).

## Build from source

Requirements: JDK 17–21, Android SDK (platform 35, build-tools 35.0.0), NDK `27.3.13750724`, CMake `3.22.1`.

```bash
git clone https://github.com/bitsofprakhar/AHuman.git
cd ahuman
echo "sdk.dir=/path/to/Android/Sdk" > local.properties
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

Output: `app/build/outputs/apk/debug/app-debug.apk` (debug, ~64 MiB, includes the native llama.cpp runtime; **no model is bundled**).

Unsigned release: `./gradlew :app:assembleRelease` → `app/build/outputs/apk/release/app-release-unsigned.apk`.

## How it works (summary)

```
WhatsApp notification ──▶ NotificationListenerService (WhatsApp only)
        │  dedupe · stable conversation identity · authorised contact · verified reply action
        ▼
Sensitive filter ──▶ (sensitive) → redacted preview only, no AI, no learning
        │
        ▼
ConversationContextStore (RAM only, ≤10 min) ──▶ Mode? ── Manual ─▶ private shadow draft
        │                                            ├─ Assisted ─▶ suggestion shown in notification
        │                                            └─ Limited automation ─▶ safety gates ─▶ routine reply or fallback
        ▼
User replies (notification field, Send suggestion, Edit) ──▶ verified WhatsApp reply PendingIntent
        │
        ▼
LearningEngine (EMA, bounded, decaying) + ShadowEvaluator ──▶ ContactProfile  ──▶ ConfidenceEngine (Wilson lower bound)
```

Persistent state: encrypted Room (`ahuman.db` v2) for contact profiles, learned profiles and personal facts; non-sensitive SharedPreferences for settings/counters; GGUF model files in `filesDir/models`. Raw messages, replies, drafts and suggestions never touch disk.

Architecture detail: [`ARCHITECTURE.md`](ARCHITECTURE.md) · Privacy: [`PRIVACY.md`](PRIVACY.md) · Decisions: [`DECISIONS.md`](DECISIONS.md).

## Privacy & security

- No cloud processing, no external AI API, no remote analytics, no ads, no account.
- `INTERNET` is declared **only** for the user-initiated HTTPS model download from the official Hugging Face repository (`cleartextTrafficPermitted=false` everywhere).
- No `Log` / `println` calls in `src/main`; llama.cpp logging is silenced. Diagnostics are aggregate counters + event codes only.
- Backups excluded (`allowBackup=false`, all domains excluded in `backup_rules.xml` and `data_extraction_rules.xml`).
- Only the launcher activity is exported; the listener service and both receivers are `exported=false`.
- No accessibility service, no root, no location/microphone/camera/contacts permissions.

Report a vulnerability: please open a private security advisory on GitHub rather than a public issue.

## Testing

```bash
./gradlew :app:testDebugUnitTest   # 216 tests, 0 failures
./gradlew :app:lintDebug           # 0 errors
```

Coverage: notification pipeline, identity isolation, dedupe, sessions, dispatch, encryption/persistence, sensitive filter (OTP/credentials/banking/payment/personal/links), learning updates, confidence math, shadow evaluation, suggestion orchestration, model load/unload/supersede/timeout, download resume/verify/cancel/pause, automation gates, personal knowledge, chat export parsing, reset/deletion, permission revocation, restart/reload.

Full inventory: [`TESTING.md`](TESTING.md) · Physical-device plan: [`FINAL_DEVICE_TESTING.md`](FINAL_DEVICE_TESTING.md).

## Known limitations (honest)

- **Physical-device verification is in progress.** Real llama.cpp inference on the Galaxy F56 (latency, RAM, battery), live Hugging Face download/SHA-256 and current WhatsApp notification formats are verified by build/symbol checks and fakes, not yet by a full device run.
- Android cannot confirm WhatsApp delivery; "accepted by Android" is not proof of delivery.
- Limited automation is reachable only after real evidence (confidence ≥ 85%, ≥ 25 learned examples, ≥ 10 shadow evaluations, recent acceptance ≥ 70%); title-only identities never use it.
- The "Undo" action appears only when WhatsApp exposes its own "Delete message" action at capture time.
- RC APK is signed with a local debug key for testing; CI builds are unsigned. Use your own release keystore for production distribution.
- No per-contact fine-tuning; style quality depends on the small model and the amount of manual replies you provide.

## Roadmap

- [x] Phases 0–13: foundation, notification pipeline, encrypted profiles, privacy/filter, learning, on-device model, shadow learning, assisted modes & limited automation, personal knowledge, chat import, full UI, reliability, tests, docs.
- [ ] Full physical-device pass on Samsung Galaxy F56 (see checklist).
- [ ] Signed release keystore + Play/closed-testing distribution (optional).

## License

MIT — see [`LICENSE`](LICENSE). Third-party notices are included there (llama.cpp MIT; AndroidX/Kotlin Apache-2.0; Qwen2.5 models Apache-2.0 downloaded separately; Gemma manual import under Gemma Terms of Use).

AHuman is an independent project and is not affiliated with WhatsApp, Meta, Google or Alibaba. It uses WhatsApp's own notification reply action and never bypasses Android or WhatsApp restrictions.
