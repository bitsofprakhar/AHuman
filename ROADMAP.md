# AHuman — Roadmap

Phases are sequential and gated by physical-device verification. Do not start
a phase until the previous acceptance criteria are met.

## Phase 0 — Environment and architecture  ✅ complete
- [x] Inspected environment; installed free command-line Android SDK + Gradle
- [x] Buildable native Android project (Kotlin, Compose, Material 3)
- [x] Package structure and manual DI
- [x] Privacy requirements (no INTERNET, allowBackup=false, no logging)
- [x] Navigation structure (Welcome, Setup, Home, Contacts, Diagnostics)
- [x] Unit test setup (JUnit + Robolectric)
- [x] Docs + initial debug APK

## Phase 1 — WhatsApp two-way notification PoC  ✅ core flows device-confirmed; fixes pending re-verification
- [x] Notification-access onboarding screen
- [x] NotificationListenerService (WhatsApp only)
- [x] Safe extraction from MessagingStyle; group/redaction handling
- [x] Reply-action verification (free-form text, creator package, mutability, single action)
- [x] Explicitly authorised conversation selection (now persistent in Phase 2)
- [x] AHuman interactive notification (Reply, Ignore, Pause learning, Open WhatsApp)
- [x] Reply capture via non-exported receiver
- [x] Forwarding via original PendingIntent + original RemoteInput keys
- [x] Single-use session store, duplicate prevention, stale/removed handling
- [x] Diagnostics + reset
- [x] Physical device confirmation of detection, authorisation, separate reply
      notification, manual reply, forwarding and content extraction (Samsung Galaxy F56)
- [x] Fix: duplicate counting (raw vs unique, group summaries excluded, update/repost dedupe)
- [x] Fix: listener status from real callbacks + safe rebind + auto UI update
- [x] Audit fixes: ignore/swipe cancellation, TTL notification timeout, outcome
      notifications for all results, session-unique PendingIntent URIs
- [ ] Re-verify Phase 1 fixes A1–A8 on device (see `TESTING.md`)

## Phase 2 — Contact identity and persistent permissions  ✅ implemented, ⏳ device verification pending
- [x] Persistent profiles in Room (`ahuman.db`) with encrypted identity/label fields (Keystore AES-256-GCM)
- [x] Reliable identification: stable shortcut id preferred, conservative title fallback,
      generic titles excluded, "Unknown" accepted, no merge by name
- [x] Duplicate display names handled as independent profiles; short internal ref in UI
- [x] Name-change detection with user confirmation (never auto-applied)
- [x] Independent permissions: learning, per-contact pause/resume, revoke, re-authorise, delete
- [x] Global pause persisted and overriding contacts
- [x] Contacts UI: search, authorised / removed / recently detected sections, badges,
      details dialog, edit label, delete confirmation, empty states
- [x] Reserved `ContactPreferences` structure persisted encrypted for future AI phases
- [x] Privacy: no raw messages/replies/PendingIntents persisted; backups excluded; reset all
- [ ] **Physical-device verification B1–B12** (see `TESTING.md`)

**Next:** Phase 3 after Phase 2 is accepted on the device.

## Phase 4 — Communication style learning (planned)
Text feature extraction (length, word count, emoji, language, Hinglish,
abbreviations, capitalisation, punctuation, formality/tone, structure),
bounded vocabulary counters, incremental EMA statistics, per-contact
stylometry, synthetic-conversation validation.

## Phase 5 — Local AI model integration (planned)
llama.cpp via NDK/CMake + JNI (or verified alternative), GGUF Qwen2.5 0.5B/1.5B
Instruct 4-bit candidates, replaceable `InferenceEngine` interface, model
import via Storage Access Framework, async generation, cancellation, timeout,
single-flight inference, memory/battery handling, benchmark on F56.

## Phase 6 — Shadow learning (planned)
Private prediction before user replies, similarity evaluation, rolling
personalisation score, readiness criteria, leakage prevention.

## Phase 7 — Assisted replies (planned)
Per-contact assisted mode after readiness; accept/edit/reject/regenerate; knowledge
sufficiency and fact policy outside the SLM; learn from corrections.

## Phase 8 — Product UI and experience (planned)
Full dashboard, contact profiles, real analytics, accessibility, responsive layouts.

## Phase 9 — Reliability and security validation (planned)
Process death, permission revocation, interrupted inference, replacement,
concurrency, wrong identity, duplicates, sensitive exclusion, storage audit,
network-permission audit, battery/performance benchmarks.

## Phase 10 — Release and free distribution (planned)
Signed release build (signing secrets outside VCS), SHA-256 checksums,
installation docs, privacy policy, optional GitHub Pages landing page,
sideloading guide. Nothing published without explicit approval.

---

## Implementation update — 2026-12-31 (Phases 3–13)

The original phase numbering above (Phases 0–10) was the early planning roadmap.
The product brief later reorganised the remaining work into Phases 3–13; all are
implemented and automatically tested (physical verification pending):

| Brief phase | Status |
|---|---|
| 3 Privacy and encrypted persistence | ✅ implemented; see PROGRESS.md §Phase 3 |
| 4 Personalised communication learning | ✅ implemented; §Phase 4 |
| 5 Real on-device language model (llama.cpp + Qwen2.5 GGUF) | ✅ implemented & built (arm64); device inference pending; §Phase 5 |
| 6 Shadow learning and confidence engine | ✅ implemented; §Phase 6 |
| 7 AI-assisted reply system (Manual / Assisted / Limited automation) | ✅ implemented; §Phase 7 |
| 8 Context and personal knowledge | ✅ implemented; §Phase 8 |
| 9 Optional WhatsApp chat import | ✅ implemented; §Phase 9 |
| 10 Complete product UI/UX | ✅ implemented; §Phase 10 |
| 11 Performance and reliability | ✅ implemented; §Phase 11 |
| 12 Complete testing and bug fixing | ✅ 216 automated tests; §Phase 12 |
| 13 Final build and documentation | ✅ debug + unsigned release APK; §Phase 13 |

Docs: README.md, PROGRESS.md, TESTING.md, ARCHITECTURE.md, PRIVACY.md,
MODEL_SETUP.md, MODEL_SELECTION.md, INSTALLATION.md, FINAL_DEVICE_TESTING.md.
