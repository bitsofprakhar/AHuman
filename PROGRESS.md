# AHuman — Progress

Last updated: 2026-12-31 (Phases 3–13 implemented, built and automatically tested)

## Device test results received so far

Confirmed working on the physical Samsung Galaxy F56 (Phase 1):

- WhatsApp notification detection
- Contact authorisation
- AHuman's separate reply notification
- Manual reply through AHuman
- Successful message forwarding through WhatsApp's native reply action
- Notification content extraction

Note recorded from the device: **"Unknown" is a real saved contact name** and is
not treated as an identity failure.

**Phases 3–13 have NOT yet been tested on the physical device.** All verification
for these phases so far is automated (JVM / Robolectric) — see `TESTING.md`.

---

## Implementation checklist

| Phase | State |
|---|---|
| 0 — Environment and architecture | ✅ complete |
| 1 — WhatsApp notification detection and manual forwarding | ✅ core flows device-confirmed; fixes implemented + automated tests |
| 2 — Contact identity, persistent permissions | ✅ implemented + automated tests; device verification pending |
| 3 — Privacy and encrypted persistence | ✅ implemented + automated tests; device verification pending |
| 4 — Personalised communication learning | ✅ implemented + automated tests; device verification pending |
| 5 — Real on-device language model (llama.cpp + Qwen2.5 GGUF) | ✅ implemented, native library built for arm64-v8a; on-device inference NOT yet physically verified |
| 6 — Shadow learning and confidence engine | ✅ implemented + automated tests |
| 7 — AI-assisted reply modes (Manual / Assisted / Limited automation) | ✅ implemented + automated tests; Limited automation off by default |
| 8 — Context and personal knowledge | ✅ implemented + automated tests |
| 9 — Optional WhatsApp chat export import | ✅ implemented + automated tests |
| 10 — Complete product UI/UX | ✅ 11 screens implemented, compiles, lint clean |
| 11 — Performance and reliability | ✅ implemented (idle unload, single-flight, timeouts, low-memory, restart handling); not benchmarked on device |
| 12 — Automated testing and bug fixing | ✅ 216 unit/integration tests, 0 failures; lint 0 errors |
| 13 — Final build and documentation | ✅ debug APK + unsigned release APK; docs updated |

---

## Phase 3 — Privacy and encrypted persistence ✅

- **Keystore-backed protection**: every sensitive column is AES-256-GCM with a
  non-exportable Android Keystore key (`ahuman_contact_store_v1`): contact
  identity key, display label, last observed name, legacy preferences JSON,
  the complete learned profile JSON and every personal fact JSON.
- **Encrypted contact profiles and learned preferences**: `learning_profiles` and
  `personal_facts` tables in `ahuman.db` (v2, migration 1→2) store only
  ciphertext. `session_meta` is encrypted too.
- **Sensitive-content filtering** (`SensitiveContentFilter`, `ai/`): detects and
  excludes OTPs, passwords/credentials, banking/financial details, payment
  requests, personal identifiers (Aadhaar/PAN/email/phone/long numbers), and
  links/phishing cues — in English, Hindi (Devanagari) and Hinglish. A message
  classified as sensitive is not sent to the model, not learned from and shows
  a redacted preview only.
- **No sensitive content in logs/diagnostics**: zero `Log.`/`println` calls in
  `src/main`; diagnostics contain only aggregate counters and event enum names
  plus short machine codes (never text, names or numbers). Native llama.cpp
  logging is silenced.
- **Raw messages/replies never persisted**: temporary exchange context lives in
  `ConversationContextStore` (memory only, TTL 10 min, max 32 exchanges, max 4
  history lines per contact). Verified by integration test.
- **Backup exclusion**: `allowBackup=false`, `fullBackupContent` and
  `dataExtractionRules` exclude every domain (root, file, database, sharedpref,
  external).
- **Individual profile deletion**: removes the contact row, its learning profile,
  its open sessions, temporary context, undo targets and contact-scoped facts.
- **Complete local deletion**: Settings → "Delete all personal data" (keeps
  models) and "…AND downloaded models" (also deletes GGUF files).
- **Permission revocation**: revoking notification access invalidates every
  session, clears temporary context and cancels generation (listener
  `onNotificationDisconnected`, every notification callback, app resume).
- **Encryption failures**: corrupt/undecryptable rows are skipped, never crash;
  deleting the profile/reset clears them.
- **Component audit**: launcher activity is the only exported component; listener
  service, reply receiver and action receiver are `exported=false`.
- **No cloud processing, no external AI API, no remote analytics.**

## Phase 4 — Personalised communication learning ✅

- Triggered on every manual reply sent through AHuman (notification reply field
  or the in-app edited-suggestion path). Incoming text is used only for intent
  classification and discarded after the update.
- Learns per contact: language mix (Hindi / English / Hinglish), average reply
  length and words, formal/casual formality, directness, emoji frequency and
  favourite emoji, capitalisation style, punctuation (`!`, `.`, `?`, `...`),
  greetings, acknowledgements, sign-offs, laughter, common openers, common
  short phrases, friendliness, humour, context-dependent intent styles, reply
  timing (latency EMA + bucket + active hours), and suggestion corrections
  (accepted/edited/rejected/ignored/regenerated + edit similarity).
- **Incremental statistical learning** with EMA (style weight saturates at 40),
  bounded maps (≤10 patterns, ≤12 emoji, ≤8 openers, ≤150 words, ≤40 phrases,
  ≤12 intents) and no raw text — the profile is statistics, not conversations.
- **Independent per contact**, stored encrypted per contact id.
- **One shared model** for every contact; personalisation is done by putting
  the contact's derived descriptors into the prompt (no per-contact model or
  fine-tuning).
- **Decay/adaptation**: 60-day half-life on style, language, patterns, vocab,
  timing; confidence evidence also decays (90-day half-life).
- Legacy `ContactPreferences` in `contacts.preferencesCiphertext` is kept in sync
  for compatibility.

## Phase 5 — Real on-device language model ✅ (built; device inference unverified)

- **Selected implementation**: llama.cpp v1.2.0 (MIT) compiled as a static
  native library (`libahuman_llm.so`, arm64-v8a, CPU only, NEON/dotprod/fp16
  tuned for ARMv8.2) via NDK 27.3 + CMake 3.22.1, bridged with JNI
  (`NativeLlama`, `ahuman_llm_jni.cpp`). Model format: GGUF.
- **Selected default model**: **Qwen2.5 0.5B Instruct Q4_K_M** (491 MB,
  Apache-2.0, multilingual incl. Hindi and Hinglish). Optional: Qwen2.5 1.5B
  Instruct Q4_K_M (1.12 GB, Apache-2.0) for better quality if RAM allows.
  Gemma 3 1B IT is offered as a **manual import** because its licence requires
  accepting Google's Gemma Terms of Use on Hugging Face; AHuman never downloads
  it automatically.
- **Model setup screen** (`ModelManagementScreen`): model name, description,
  download size, estimated free-space requirement, approx. RAM, licence,
  resumable download with progress + speed, Pause / Resume / Cancel / Retry /
  Dismiss, SHA-256 integrity verification, installed/active status, Use / Delete,
  manual GGUF import via the system file picker (with SHA-256 and GGUF magic
  check), generation settings (max tokens, temperature, timeout, idle unload)
  and a model readiness test that loads the model and generates a short reply.
- **Inference rules**: runs on `Dispatchers.IO` inside a `CoroutineScope`, never
  on the UI thread; single-flight `ModelManager` (at most one resident model and
  one generation, a newer request cancels and supersedes an older one); smoke
  timeout; cooperative cancellation; idle unload (default 5 min, configurable);
  low-memory unload from `MainActivity.onTrimMemory`; explicit `Unavailable`
  outcomes instead of fake replies; no hardcoded AI pretence.
- **Network**: the only network use is the explicit HTTPS model download from
  Hugging Face (`INTERNET` permission, cleartext forbidden in
  `network_security_config.xml`). Nothing else is sent anywhere.

## Phase 6 — Shadow learning and confidence engine ✅

- In **Manual learning mode**, each new message generates a private draft (never
  shown, never sent). When the user types a reply, the draft is compared with
  the real reply: semantic/lexical similarity (unigram + bigram Dice + char
  trigram cosine), language match, tone match, length score, emoji score,
  intent match → weighted overall score.
- Per-contact confidence = 90% Wilson lower bound over the weighted outcome
  quality (shadow evaluations + suggestion outcomes), with evidence decay.
  Receiving a message never changes confidence; only evaluated outcomes do.
- **Readiness** (default 80%, configurable 50–95 in Settings) requires:
  confidence ≥ target, decayed evidence weight ≥ 20, and ≥ 3 distinct incoming
  contexts. Reaching it unlocks Assisted / Limited automation mode selection for
  that contact only; it never enables automation or sending itself.
- Profile UI shows: examples processed, shadow evaluations, confidence label
  and %, suggestion acceptance %, learned preferences in plain language, recent
  suggestion outcomes, per-metric shadow scores and areas needing more learning.

## Phase 7 — AI-assisted reply modes ✅

- Per-contact mode: **Manual learning** → **Assisted reply** → **Limited
  automation** (all selectable on the contact profile once readiness is met;
  new contacts start in Manual learning).
- **Assisted**: notification shows incoming message + suggested reply with
  actions **Send suggestion**, **Edit** (opens in-app review screen prefilled),
  **Regenerate**, **Reply** (type manually), **Ignore**, **Pause learning**,
  **Open WhatsApp**. The in-app Review tab / suggestion screen also offers Send,
  Edit & send, Regenerate, Reject, Ignore, Write manually, Pause learning.
  Explicit user action is always required; stale/superseded suggestions can
  never be sent (generation id check).
- **Limited automation** (off by default; needs the global automation master
  switch ON, per-contact mode set, stable conversation ID, confidence ≥ 85%,
  ≥ 25 learned examples, ≥ 10 shadow evaluations, recent acceptance ≥ 70%):
  only short routine greetings/acknowledgements/thanks/short statements are
  eligible. Hard-blocked: financial, OTP/credentials, location questions,
  medical, emergency, legal, relationship-conflict, sensitive personal data,
  unverified factual questions, promises/commitments, any question, group-like
  messages, links, sensitive content, stale reply targets, duplicates. Includes
  10-minute per-contact cooldown, max 3/day, in-memory duplicate prevention,
  first-automated-reply disclosure suffix ("auto-reply by AHuman assistant"),
  and global pause as emergency stop. Blocked attempts fall back to the normal
  assisted prompt (or a manual prompt in Manual mode).
- One-step **Undo** on the outcome notification fires WhatsApp's own verified
  "Delete message" action when it was captured from the notification; never
  synthesised.
- **Honest limitation**: Android gives no delivery confirmation; a forwarded
  reply means Android accepted the send request.

## Phase 8 — Context and personal knowledge ✅

- `KnowledgeScreen` + encrypted `personal_facts`: add / edit / delete facts in
  categories Status, Availability, Routine, Name/nickname, College, Profession,
  Interests, Preferred languages, Custom. Optional expiry (1 h, 8 h, 1 day,
  7 days, none) and per-contact visibility (all authorised or selected contacts).
- Deterministic `GroundedReplyEngine` (not presented as AI — badge "Your
  personal knowledge"): "Kaha hai?" with Status "Room" → "Room pe hu"
  (Hindi: "Room पर हूँ", English: "I'm at Room"). If no fact (or expired / not
  visible), returns **Needs user input** and asks the user to reply instead of
  inventing. "Kal college aaega?" without a matching fact never invents a
  commitment; a saved first-person status/availability is used verbatim only
  when it is relevant.
- Saved personal facts are also included as grounding context in the model
  prompt ("never invent facts").
- No location, microphone, camera, contacts or unrelated app data is ever
  collected.

## Phase 9 — Optional WhatsApp chat export import ✅

- `ChatImportScreen`: system file picker → user confirms which sender is
  themselves → preview statistics (usable pairs, parsed messages, system/media/
  sensitive/unpaired skipped, average reply length, emoji %, detected languages)
  → choose authorised contact → local learning with progress and Cancel →
  optional "Reset learning for this contact".
- `WhatsAppChatParser` handles Android export formats (M/D/YY h:mm AM/PM,
  D/M/YY HH:mm, YYYY-MM-DD), bracketed and dash forms, multi-line messages,
  Hindi/English/Hinglish. Media placeholders, system messages, deleted-message
  notices and sensitive pairs are excluded. Raw imported text is never stored;
  imported examples get reduced weight (0.5) and do not change confidence.

## Phase 10 — Complete product UI/UX ✅

Screens: Welcome/onboarding, Setup, Home dashboard, Contacts, Contact profile,
Learning progress, AI model management, Review (suggestions), Suggestion detail,
Personal knowledge, Privacy & security settings (Settings), Diagnostics, Chat
import. Material 3 theme with light/dark (existing palette preserved), bottom
navigation (Home, Contacts, Review, Settings), loading indicators, empty states,
actionable errors. Home shows assistant status, listener connectivity, AI model
readiness, active/authorised contacts, learning activity, suggestions generated/
accepted/edited, replies forwarded, automation sent, and global pause. All
numbers displayed come from real state (no fabricated analytics).

## Phase 11 — Performance and reliability ✅ (implemented)

- Model loaded on demand, unloaded after inactivity and on low memory.
- Single-flight generation, supersede/cancel, timeout, stale guard.
- Duplicate reply prevention unchanged (atomic session consume + ONE_SHOT).
- Notification bursts: exchanges bounded (32), old ones evicted; dedupe bounded.
- Restart/process death: sessions/context are memory-only; leftover notifications
  cancelled on app start; settings and encrypted profiles survive.
- Offline: everything except model download works offline.
- Incomplete download (`.part`) is never used as a model; resumes with Range.
- Insufficient storage checked before and during download/import.
- Unsupported notification formats handled exactly as Phase 1 (explicit codes).
- No permanent USB debugging, Developer Options, root, accessibility automation
  or Android Studio required for normal use.
- Samsung One UI: listener rebind on disconnect, no continuous polling, no
  foreground service, work happens inside notification callbacks and short
  coroutine jobs. Battery-optimisation exclusion is not required; if One UI
  delays notifications the user can allow unrestricted battery usage (documented).

## Phase 12 — Automated testing ✅

`./gradlew :app:testDebugUnitTest` → **216 tests, 0 failures, 0 errors** (see
`TESTING.md` for the breakdown). `:app:lintDebug` → 0 errors (benign warnings:
dependency version notices, one `mipmap-anydpi-v26` qualifier notice,
ChromeOS x86_64 ABI notice, UsableSpace suggestion).

### Bugs found and fixed during automated testing

- Parser date-format fall-through (12-hour bracketed lines failed to parse) —
  rewritten `parseLine`.
- System notice lines without date prefix were glued onto the previous reply —
  now dropped.
- Media placeholder lines were counted as system messages — reordered.
- Hinglish lexicon contained ambiguous English words (`the`, `office`, `ok`) —
  removed; capitalisation style now measured by sentence-start casing.
- `Kaha hai?`/`when`/`invite` intent precedence fixed.
- "500 rupaye bhej do" payment request not detected — regex extended.
- Devanagari `\b` word boundaries never matched — replaced with `(?<![\p{L}])`
  / `(?!\p{L})` in all regexes containing Hindi text.
- Sensitive automation-blocked messages in Limited automation mode produced no
  suggestion for the fallback prompt — now generated as in Assisted mode.
- Pause/cancel during a blocked model download could be overwritten by a late
  progress update, and an early EOF after pause was misread as `size_mismatch` —
  fixed in `ModelDownloadManager`.
- Ignored suggestion exchange was re-added to the in-memory context store after
  removal — fixed.
- Initial suggestion state was not stored in the exchange until generation
  finished — fixed.
- Grounded personal-knowledge suggestions were rejected by the send guard —
  fixed.
- `LlamaHandle`/`ModelManager` failed to check model-loaded state before
  generating — fixed.

## Phase 13 — Final build and documentation ✅

- Debug APK: `app/build/outputs/apk/debug/app-debug.apk` (≈67 MB).
- Unsigned release APK: `app/build/outputs/apk/release/app-release-unsigned.apk`
  (≈51 MB). No signing credentials were created or exposed.
- Docs: `README.md`, `PROGRESS.md`, `TESTING.md`, `ARCHITECTURE.md`,
  `PRIVACY.md`, `MODEL_SETUP.md`, `INSTALLATION.md`, `FINAL_DEVICE_TESTING.md`.

## Remaining limitations / not verified

- On-device llama.cpp inference, model download over the phone's network, and
  actual model quality/speed on the Galaxy F56 are **not yet physically
  verified**; only the build, JNI symbol export and fake-engine logic were
  verified automatically.
- Delivery cannot be confirmed by Android.
- Limited automation cannot be triggered for a contact until the confidence,
  example and evaluation thresholds are reached (by design); therefore it may
  not be reachable during a short device test unless synthetic evidence is
  built up first through real replies and shadow evaluations.
- Title-only identities can never use Limited automation (by design).
- The "Undo" action depends on WhatsApp exposing a "Delete message" action in
  its notification; if not present, the Undo button is not shown.
- Debug APK contains SQLCipher-free plaintext Room schema but encrypted values;
  debug builds are debuggable — use the release APK for daily use after signing.
- The release APK is unsigned (no production signing credentials were created).
- Physical-device verification for Phases 2–13 is pending — see
  `FINAL_DEVICE_TESTING.md`.
