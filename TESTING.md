# AHuman — Testing

Last updated: 2026-12-31 (Phases 3–13)

This document covers automated verification. The consolidated physical-device
test plan is in **`FINAL_DEVICE_TESTING.md`**.

## 1. Automated tests

Command (from the project root):

```powershell
Set-Location <project-folder>
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.3.9-hotspot'
.\gradlew.bat :app:testDebugUnitTest
```

Last run: **216 tests, 0 failures, 0 errors**.

| Suite | Tests | What it covers |
|---|---|---|
| `NotificationCoordinatorTest` | 21 | Phase 1/2 end-to-end pipeline: counting, dedupe, sessions, dispatch, revocation, name changes, persistence privacy |
| `Phase3To8IntegrationTest` | 28 | Sensitive filtering, manual learning, shadow evaluation, per-contact independence, encrypted persistence/reload, assisted mode, stale/superseded suggestions, accept/edit/regenerate/ignore, readiness gating, model failure fallback, grounded personal knowledge (location, plan, expiry, visibility), automation gates, cooldown, emergency stop, deletion/reset, permission revocation |
| `ModelManagerTest` | 8 | Load/unload, missing model, unavailable runtime, single-flight, supersede, timeout, readiness test, one resident model |
| `SuggestionOrchestratorTest` | 13 | Sensitive never sent to model, missing model, prompt cleaning, grounded location (language variants, expiry, visibility), plan → needs input, model used for ordinary message, failure reported honestly, prompt content, output cleaning, personal question detector |
| `SensitiveContentFilterTest` | 11 | OTP, credentials, banking, Luhn card, payment requests, personal details, links/phishing, ordinary chat not flagged, redacted preview, priority |
| `LearningEngineTest` | 16 | New profile, English/Hinglish/Devanagari, emoji/greeting patterns, short/direct, formal, decay, bounded vocab, per-contact independence, intent styles, import weighting, sensitive skip, reset, derived preferences |
| `ConfidenceEngineTest` | 11 | Wilson bound, conservatism, messages don't change confidence, decay, readiness requires weight + diversity, rejections reduce confidence, edit similarity, shadow feeds confidence, bounds, labels |
| `TextAnalysisTest` | 12 | Language detection, emoji sequences (ZWJ/VS16/skin tone), intent classification (incoming/reply), feature extraction, shadow evaluator scores, edit similarity |
| `ModelDownloadManagerTest` | 10 | Verified download, checksum mismatch, size mismatch, HTTP error, Range resume, cancel, pause, delete, installed detection, insufficient storage |
| `WhatsAppChatParserTest` | 13 | Android export formats, system/media/sensitive filtering, multi-line, unknown user, unpaired, senders, Hindi/Hinglish, case-insensitive user, empty, preview stats, apply, cancellation |
| `ContactRepositoryTest` | 15 | Encrypted profiles, permissions, timestamps, deletion, corrupt rows |
| `ConversationIdentityResolverTest` | 10 | Shortcut id priority, title fallback, ambiguity, generic titles |
| `MessageDeduperTest` | 9 | Fingerprint dedupe, TTL, bounds |
| `ReplyActionVerifierTest` | 8 | Reply action verification rules |
| `WhatsAppNotificationExtractorTest` | 6 | MessagingStyle extraction, summaries, groups, redaction |
| `ReplyDispatcherTest` | 5 | Single dispatch, empty, expired, immutable, wrong package, outcome notifications |
| `ListenerStatusStoreTest` | 5 | Connection state from callbacks, rebind throttle |
| `ReplySessionStoreTest` | 12 | Atomic single-use consume, expiry, invalidation, replacement, concurrency |
| `IdentityModelTest` | 3 | Contact ids, normalization, generic title policy |

Most integration tests run under **Robolectric** with an in-memory Room DB, a
reversible fake cipher (`FakeCipher`), a deterministic fake inference engine,
and an injected reply-action verifier (Robolectric cannot create a
WhatsApp-owned PendingIntent). Production always uses the Keystore cipher,
llama.cpp engine and real verifier.

### What automated tests cannot prove

- Real inference on the physical arm64 device (native llama.cpp, model quality,
  latency, RAM, battery, thermal behaviour).
- Real HTTPS download from Hugging Face over the phone network and SHA-256
  verification of the real files (the SHA-256 values are pinned from the
  Hugging Face repository metadata; the download logic is tested with a fake
  HTTP source).
- Real WhatsApp notification formats/versions on the F56 (Phase 1 verified).
- Whether Samsung One UI keeps the listener bound in all background states.
- Delivery of forwarded replies (Android cannot observe it).

## 2. Static checks

| Check | Command | Last result |
|---|---|---|
| Unit tests | `.\gradlew.bat :app:testDebugUnitTest` | 216 pass |
| Lint | `.\gradlew.bat :app:lintDebug` | 0 errors; warnings: dependency versions, `mipmap-anydpi-v26` qualifier, ChromeOS x86_64 ABI, `UsableSpace` suggestion |
| Debug build | `.\gradlew.bat :app:assembleDebug` | BUILD SUCCESSFUL (arm64-v8a) |
| Release build | `.\gradlew.bat :app:assembleRelease` | BUILD SUCCESSFUL (unsigned) |
| Native symbols | `llvm-nm -D --defined-only .../libahuman_llm.so` | `Java_com_ahuman_assistant_ai_model_NativeLlama_native{Init,LoadModel,Generate,Cancel,LastError,ModelInfo,Free}` present |
| APK permissions | `aapt2 dump badging app-debug.apk` | `INTERNET`, `POST_NOTIFICATIONS`, AndroidX internal permission only |
| Source logging audit | `grep -rn "Log\.\|println\|printStackTrace\|System.out" app/src/main/java` | no matches |
| Network audit | `grep -rn "HttpURLConnection\|URL(" app/src/main/java` | only `ModelDownloadManager` (HTTPS to Hugging Face) |

## 3. Manual physical-device tests

The consolidated, ordered checklist for **all** phases (1–13) is
**`FINAL_DEVICE_TESTING.md`**. Run those tests on the Samsung Galaxy F56 after
installing the APK.

## 4. ADB verification commands

```powershell
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb shell pm list packages | Select-String ahuman
& $adb shell dumpsys package com.ahuman.assistant | Select-String -Pattern "POST_NOTIFICATIONS|INTERNET|exported"
& $adb shell dumpsys notification --noredact | Select-String "com.ahuman.assistant" | Select-Object -First 5

# Pull app-private files (debug build only: run-as works because it is debuggable)
& $adb exec-out run-as com.ahuman.assistant ls -la databases files files/models shared_prefs
& $adb exec-out run-as com.ahuman.assistant cat databases/ahuman.db > ahuman.db
# Search the raw DB for text you sent/received in this run; expected: no output.
# (Encrypted values are Base64 ciphertext; learning/fact JSON is encrypted too.)
& $adb exec-out run-as com.ahuman.assistant cat shared_prefs/ahuman_settings.xml
# Expected: booleans, numbers and counters only — no names, messages or replies.
```

For the release APK, `run-as` is unavailable; use a rooted/emulator environment
only for forensic verification.
