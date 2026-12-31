# AHuman v1.0.0-rc1 — Release Candidate

**Release date:** 2026-12-31
**Version:** 1.0.0 (versionCode 3) · `com.ahuman.assistant` · minSdk 28 · targetSdk 35 · arm64-v8a
**Artifact:** `AHuman-v1.0.0-rc1.apk` (~48.5 MiB)
**SHA-256:** `20d2fe9ae3d409b0adccb45b863b17df4d369df38f42a70350ed848a9725f5cf`

## What's in this release

- WhatsApp notification detection with stable conversation identity, dedupe and verified native reply forwarding.
- Encrypted (AES-256-GCM, Android Keystore) contact profiles, learned communication preferences and personal facts.
- Sensitive-content filter (OTP, credentials, banking, payment requests, personal IDs, links; English/Hindi/Hinglish).
- Per-contact statistical learning (language, length, tone, emoji, capitalisation, punctuation, greetings/acknowledgements/phrases, timing, intent styles) with decay.
- Real on-device Small Language Model: bundled llama.cpp v1.2.0 CPU runtime (arm64), Qwen2.5 0.5B Instruct Q4_K_M default (491,400,032 bytes, Apache-2.0, SHA-256 verified download), optional Qwen2.5 1.5B download, manual GGUF import for Gemma 3 and other llama.cpp models.
- Model management: resumable download, pause/resume/cancel/retry, integrity verification, delete, generation settings, readiness test, idle unload.
- Shadow learning + conservative Wilson-lower-bound confidence with configurable readiness target (default 80%).
- Assisted reply mode (Send / Edit / Regenerate / Write manually / Ignore / Pause learning).
- Limited automation mode (off by default): routine low-risk allow-list, high thresholds, cooldown, daily limit, duplicate guard, auto-reply disclosure, global emergency stop.
- Personal knowledge with expiry and contact visibility; grounded replies that never invent facts.
- Optional WhatsApp chat export import via the system file picker.
- 13 screens (Compose Material 3, light/dark), diagnostics with aggregate counters only.
- 216 automated tests passing, Android lint 0 errors.

## Installation

1. Allow installation from unknown sources for the file manager / browser on the phone.
2. Open `AHuman-v1.0.0-rc1.apk` and install. If Play Protect warns (unknown developer), choose **Install anyway**.
3. Open AHuman → grant Notification access + Show notifications.
4. Settings → AI model → Download **Qwen2.5 0.5B Instruct (Q4_K_M)** (491 MB) → Readiness test.

Upgrading over `0.2.0-phase2` (versionCode 2): install with `adb install -r AHuman-v1.0.0-rc1.apk` or open the APK on the phone — existing encrypted profiles are kept (Room migration 1→2). **Note:** the RC is signed with the local debug key; to replace an earlier debug installation signed with a different debug keystore, uninstall first.

## Known limitations

- Physical-device verification on Samsung Galaxy F56 is pending for Phases 3–13 and real on-device inference/downloads.
- RC APK is signed with a development key, not a production release key.
- Delivery of forwarded replies cannot be confirmed by Android.
- Limited automation requires significant real evaluation evidence before it can be enabled; it never answers questions or high-risk content.
- "Undo" only appears when WhatsApp exposes its own "Delete message" action.

## Checksums

```
SHA-256  AHuman-v1.0.0-rc1.apk  20d2fe9ae3d409b0adccb45b863b17df4d369df38f42a70350ed848a9725f5cf
```

## Verification performed

- `./gradlew :app:testDebugUnitTest` — 216 tests, 0 failures, 0 errors.
- `./gradlew :app:lintDebug` — 0 errors.
- `./gradlew :app:assembleDebug` / `:app:assembleRelease` — success; native `libahuman_llm.so` arm64-v8a with JNI symbols exported.
- `apksigner verify` — v3 signature verified (1 signer), `allowBackup=false`, not debuggable.
- Source logging audit clean; network code limited to `ModelDownloadManager` (HTTPS).
