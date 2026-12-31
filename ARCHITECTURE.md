# AHuman — Architecture

## Scope

Phase 0: buildable native Android project, package boundaries, navigation,
unit tests.
Phase 1: WhatsApp two-way notification proof of concept (learning mode).

Single Gradle module (`:app`), manual dependency injection (`AppContainer`),
Kotlin + Jetpack Compose + Material 3, Coroutines/StateFlow. No Room, no
Firebase, no network libraries, no AI runtime yet.

## Package structure

```
com.ahuman.assistant
├── AHumanApplication        creates AppContainer; no persistence
├── AppContainer.kt          manual DI + NotificationCoordinator (orchestration)
├── MainActivity.kt          Compose host; POST_NOTIFICATIONS request
├── model/
│   └── ContactModels.kt     ConversationIdentity, ContactIds (SHA-256 -> ct_xxxxxxxx),
│                            ContactProfile, normalizeConversationTitle
├── notification/
│   ├── NotificationModels.kt              ExtractedNotification / IncomingMessage / ExtractionResult
│   ├── WhatsAppNotificationExtractor.kt   safe extraction from StatusBarNotification
│   ├── ReplyActionVerifier.kt             verifies the original WhatsApp reply action
│   ├── ConversationIdentityResolver.kt    identity resolution + ambiguity rules; ReplyInputExtractor
│   ├── PendingIntentChecks.kt             API-31-safe isImmutable wrapper
│   ├── NotificationReplyBuilder.kt        builds AHuman's interactive notification
│   ├── ReplyDispatcher.kt                 builds fill-in intent and calls original PendingIntent.send()
│   ├── WhatsAppNotificationListenerService.kt  NotificationListenerService (background scope)
│   ├── ReplyCaptureReceiver.kt            non-exported; captures our RemoteInput reply
│   └── NotificationActionReceiver.kt      non-exported; Ignore / Pause learning / Dismiss
├── session/
│   ├── ReplySession.kt      ReplySession, SessionTermination, ConsumeResult
│   └── ReplySessionStore.kt in-memory single-use session map (ConcurrentHashMap)
├── storage/
│   ├── ContactStore.kt            in-memory ContactStore + AppSettingsStore (global pause)
│   ├── SeenConversationRegistry.kt in-memory metadata of seen conversations
│   └── OnboardingStore.kt         single boolean SharedPreferences flag
├── diagnostics/
│   ├── DiagnosticsStore.kt  aggregate counters + bounded recent event list (codes only)
│   └── ListenerStatusStore.kt  listener connected state + ActiveConversationHints
└── ui/
    ├── AHumanApp.kt         NavHost + bottom navigation (Home, Contacts, Diagnostics)
    ├── AHumanViewModel.kt   AndroidViewModel exposing StateFlows + user actions
    ├── theme/Theme.kt       light/dark Material 3 theme
    ├── components/          shared Compose components
    └── screens/             Welcome, Setup, Home, Contacts, Diagnostics
```

## Data flow (incoming notification)

```
System -> WhatsAppNotificationListenerService.onNotificationPosted(sbn)
  (non-com.whisapp ignored immediately before any work)
  -> ActiveConversationHints.put(hint)
  -> [background Dispatchers.Default] NotificationCoordinator.onNotificationPosted
      1. global pause?             -> SKIPPED_PAUSED
      2. access still granted?     -> if not: invalidate all sessions, stop
      3. notifications enabled?    -> SKIPPED_NO_NOTIFICATION_PERMISSION
      4. WhatsAppNotificationExtractor.extract(sbn)
           - FLAG_GROUP_SUMMARY            -> ignored (group_summary)
           - MessagingStyle via AndroidX   -> latest incoming (non-self) message
           - no Messages / only outgoing   -> unsupported
           - no MessagingStyle             -> title+text fallback
           - no title/text                 -> treated as Redacted
      5. group conversation (multiple senders)? -> ignored
      6. ConversationIdentityResolver.resolve
           - shortcutId (stable)           -> "shortcut:<id>"
           - else title, only if no other active conversation shares title -> "title:<norm>"
           - else ambiguous                -> SKIPPED_AMBIGUOUS_IDENTITY
      7. SeenConversationRegistry.record(identity, label, ts)   (no message text)
      8. authorised profile?            -> else SKIPPED_UNAUTHORISED_CONVERSATION
      9. learningEnabled?               -> else SKIPPED_LEARNING_DISABLED
     10. ReplyActionVerifier.verify
           - exactly one action with exactly one free-form RemoteInput
           - title/label is a known reply label
           - PendingIntent not immutable (API 31+), creatorPackage == com.whatsapp
           - else REPLY_ACTION_UNSUPPORTED + reason code; stop
     11. invalidate previous sessions for same notification key (replacement)
     12. ReplySessionStore.create (128-bit random id, TTL 10 min)
     13. NotificationReplyBuilder.build -> NotificationManagerCompat.notify
```

## Data flow (user reply)

```
User types in AHuman notification -> system delivers RemoteInput intent
  -> ReplyCaptureReceiver.onReceive (non-exported, main thread)
      - extract our EXTRA_REMOTE_INPUT via RemoteInput.getResultsFromIntent
      - ReplySessionStore.consume(sessionId)  <-- atomic, single-use, synchronous
      - if Ready: background thread -> coordinator.dispatchClaimedSession(session, text)
      - if Expired / AlreadyUsed / NotFound: report only; NO dispatch
  -> dispatchClaimedSession:
      - re-check contact still exists, learningEnabled, not globally paused
      - ReplyDispatcher.dispatch(session, text):
          * empty -> EMPTY
          * expired -> SESSION_EXPIRED
          * immutable / wrong creator package -> FAILED
          * fillInIntent = Intent(); results[key] = text for original keys
          * RemoteInput.addResultsToIntent(originalInputs, fillInIntent, results)
          * originalPendingIntent.send(context, 0, fillInIntent, null, null, null, null)
          * CanceledException -> SESSION_EXPIRED; Security/IllegalArgument -> FAILED
          * success -> ACCEPTED_UNVERIFIED + replace our notification with a
            non-replyable "unverified" status
```

Raw message and reply text exist only on the stack of these calls. They are
never stored in `ReplySession`, never written to disk, never logged.

## Key invariants

1. **One reply action = one session.** Sessions are bound to
   `(notificationKey, contactId, replyPendingIntent, remoteInputs, textResultKeys)`.
2. **Atomic single use.** `ReplySessionStore.consume()` removes the entry; only
   one caller can get `Ready`. Concurrent calls are covered by tests.
3. **No reuse across contacts.** A session's contact id is derived from the
   conversation identity (shortcut id preferred). A reply is dispatched only if
   that contact is still authorised and enabled.
4. **No arbitrary actions.** Only actions verified by `ReplyActionVerifier` are
   used. No other notification action is ever fired by AHuman.
5. **No guessed keys.** Result keys come from the original `RemoteInput`.
6. **Failure is explicit.** Every non-dispatch produces a code in diagnostics;
   nothing is retried.
7. **Process death = no sessions.** Nothing about sessions is persisted.
8. **Removal / replacement invalidation.** `onNotificationRemoved(sbn.key)`
   and a new post for the same key invalidate matching sessions.
9. **Access revocation.** Checked on every posted notification; also
   `AHumanViewModel.refreshDashboard()` invalidates all sessions when access is
   not granted.

## Security and privacy design (Phase 1)

- Manifest: `POST_NOTIFICATIONS` only, plus `<queries><package com.whatsapp>`.
  No `INTERNET`. `allowBackup=false` and backup/data-extraction rules exclude
  all domains.
- Listener service, reply receiver and action receiver are all
  `android:exported="false"`. The listener requires
  `BIND_NOTIFICATION_LISTENER_SERVICE`.
- Our notification's reply PendingIntent is explicit (our receiver), mutable
  only where required for `RemoteInput` fill-in (API 31+ adds `FLAG_ONE_SHOT`).
- Our notification uses `VISIBILITY_PRIVATE` with a minimal public version for
  the lock screen (no message text).
- Diagnostics store only aggregate counters and event enum names / short reason
  codes. No message text, contact names, phone numbers, PendingIntent details
  or prompts are logged or displayed.
- Contact display labels are shown only in the app UI and in the title of our
  notification ("Reply to <label>"); on the lock screen only the title and
  "New message — unlock to view" appear.
- Incoming message text is treated as untrusted display data: it is placed in
  the notification text only and never parsed as instructions, never used to
  alter permissions or identity.

## Lifecycle and memory

- `NotificationCoordinator` is owned by the `Application` (process lifetime).
- `ReplySessionStore` stores `PendingIntent` and `RemoteInput` references only
  while the session is active (≤10 min, invalidated on removal/replacement/
  pause/contact removal/reset). Terminated session ids keep only a short reason
  code (bounded to 256 entries).
- `SeenConversationRegistry` is bounded to 50 entries.
- `DiagnosticsStore` keeps the last 100 events.

## Error handling

- Listener callbacks catch `Throwable` around background work so a failure can
  never crash the system-bound service.
- `ReplyDispatcher` catches `PendingIntent.CanceledException`,
  `SecurityException`, `IllegalArgumentException`.
- `NotificationManagerCompat.notify` `SecurityException` is caught (e.g.
  permission revoked mid-flight).

## Debugging notes

- Build output APK: `app/build/outputs/apk/debug/app-debug.apk`.
- No logging calls exist in `src/main` (verified by grep for `Log.`/`println`).
  Keep it that way; use the Diagnostics screen instead.

---

# Phase 1 fixes and Phase 2 additions

## New / changed packages

```
com.ahuman.assistant
├── data/contacts/
│   ├── ContactDatabase.kt        Room @Entity ContactEntity, ContactDao, ContactDatabase (ahuman.db v1)
│   ├── ContactRepository.kt      ContactRepository interface + RoomContactRepository
│   ├── ContactCrypto.kt          PayloadCipher + AndroidKeystoreCipher (AES-256-GCM)
│   └── ContactPreferencesCodec.kt JSON codec for ContactPreferences
├── notification/MessageDeduper.kt in-memory bounded message fingerprint dedupe
├── diagnostics/ListenerStatusStore.kt  ListenerStatusStore, ListenerRebinder, ActiveConversationHints
├── storage/AppSettingsStore.kt   persisted global pause (ahuman_settings.xml)
└── model/ContactModels.kt        ContactProfile (+authorised/paused/name-change/timestamps/
                                  preferences), ContactPreferences, IdentityConfidence,
                                  ConversationTitlePolicy
```

`AppContainer` now owns `ContactRepository` (Room + cipher), persisted
`AppSettingsStore`, `MessageDeduper` and the (still in-memory) `ReplySessionStore`,
`SeenConversationRegistry`, `DiagnosticsStore`, `ActiveConversationHints`.
`RoomContactRepository.load()` runs once in `AppContainer` init so the profile
cache (`StateFlow<List<ContactProfile>>`) is ready before the first callback.

Injectables (default = production behaviour, overridden only in tests):
`cipher`, `database`, `clock`, `verifyReplyAction`, `creatorPackageOf`,
`notificationAccessGranted`.

## Updated incoming-notification flow

```
onNotificationPosted(sbn)
  raw package filter (com.whatsapp only)
  listenerStatus.onCallback()                 # real callback => connected
  sessionStore.pruneExpired()
  diagnostics: WHATSAPP_NOTIFICATION_RAW (+1)
  global pause? -> SKIPPED_PAUSED
  access granted? (deps.notificationAccessGranted) no -> invalidateAllForAccessRevoked
  notifications enabled? no -> SKIPPED_NO_NOTIFICATION_PERMISSION
  extractor: group summary -> IGNORED_GROUP_SUMMARY (NOT a message)
             redacted/unsupported/group-chat/no-text -> ignored
  identity resolver:
      shortcutId -> "shortcut:<id>" (HIGH confidence)
      else generic title -> IGNORED_GENERIC_TITLE (no identity)
      else title with no competing active conversation -> "title:<norm>" (LOW)
      else ambiguous -> SKIPPED_AMBIGUOUS_IDENTITY
  title-only identity + existing stable profile with same displayed name -> SKIPPED_AMBIGUOUS_IDENTITY
  messageDeduper.markIfNew(identity.key, latestMessage):
      false -> NOTIFICATION_UPDATE_OR_REPOST_SKIPPED; return (no count, no session, no prompt)
  diagnostics: UNIQUE_INCOMING_MESSAGE (+1)
  seenRegistry.record(...)                    # metadata only, memory
  repository.findById(identity.contactId):
      null / !authorised -> SKIPPED_UNAUTHORISED_CONVERSATION
  repository.recordSeen(id, observedLabel)    # lastSeenAt; nameChangePending if label differs (stable ids only)
      paused -> SKIPPED_CONTACT_PAUSED
      !learningEnabled -> SKIPPED_LEARNING_DISABLED
  verify original reply action (deps.verifyReplyAction)
  invalidate previous sessions for same notification key AND same contact
  create session; post prompt (notification id stable per contact)
```

### Counting semantics

- `rawNotificationEvents`: every WhatsApp post callback.
- `uniqueIncomingMessages`: new messages after summaries, redaction, generic
  titles, ambiguity and `MessageDeduper` filtering.
- `updateOrRepostSkipped`: same fingerprint seen again (same conversation
  identity + timestamp + sender + text).
- Fingerprints are SHA-256 hex kept only in memory (bounded 512, 24 h TTL);
  identical consecutive messages with different timestamps stay distinct.

## Listener connection state

- `ListenerStatusStore` is updated only by real service callbacks:
  `onListenerConnected → onConnected()`, `onNotificationPosted → onCallback()`
  (also self-heals a stale disconnected state), `onListenerDisconnected` /
  `onDestroy → onDisconnected()`.
- `onListenerDisconnected`: if access still granted → `ListenerRebinder`
  (rate-limited `NotificationListenerService.requestRebind`); else
  `coordinator.invalidateAllForAccessRevoked()`.
- `AHumanViewModel.refreshDashboard()` requests a rate-limited rebind when
  access is granted but not connected; Home/Diagnostics expose a manual
  **Reconnect listener** button. UI never displays Connected unless callbacks
  say connected AND access is granted.

## Persistence model

`ContactEntity` (table `contacts`):

| Column | Protection | Notes |
|---|---|---|
| `id` (PK) | plaintext | deterministic `ct_` + 8 bytes of SHA-256(identityKey) |
| `identityCiphertext` | AES-256-GCM (Keystore) | e.g. `shortcut:<id>` or `title:<normalized>` |
| `identitySource` | plaintext enum name | `SHORTCUT_ID` / `CONVERSATION_TITLE` |
| `displayNameCiphertext` | AES-256-GCM | user-approved label |
| `lastObservedNameCiphertext` | AES-256-GCM | latest name WhatsApp showed (rename detection) |
| `authorised`, `learningEnabled`, `paused`, `nameChangePending` | plaintext booleans | defaults: true / **false** / false / false |
| `createdAtMs`, `updatedAtMs`, `authorisedAtMs`, `lastSeenAtMs` | plaintext longs | |
| `preferencesCiphertext` | AES-256-GCM | reserved `ContactPreferences` JSON; null until used |

`AndroidKeystoreCipher`: alias `ahuman_contact_store_v1`, 256-bit AES, GCM, no
padding, randomized IV (12 bytes) prepended to ciphertext, Base64. Decryption
failures (corrupt row / reset key) cause the row to be skipped, never a crash.

Repository operations: `load`, `findById`, `authorise`, `setLearningEnabled`,
`setPaused`, `setAuthorised`, `updateLabel`, `recordSeen`,
`applyObservedNameChange`, `dismissObservedNameChange`, `updatePreferences`,
`delete`, `deleteAll`. Every mutation refreshes the `contacts` StateFlow.

## Identity and permissions rules

- Hidden/absent stable id → title fallback only if: not generic
  (`ConversationTitlePolicy`), no other active conversation has the same title,
  and no stored stable-id profile has that name. Title-only notifications are
  never merged into a stable-id profile.
- Generic titles (e.g. "WhatsApp", "Checking for new messages", "Group summary")
  never form an identity without a stable id. "Unknown" and other unusual saved
  names are legitimate and accepted.
- Two profiles with the same display name are independent when their stable ids
  differ; UI shows `Ref <6 hex>` from the internal id.
- Name change on a stable-id profile: `recordSeen` sets `nameChangePending` and
  `lastObservedLabel`; `displayLabel` is untouched until the user calls
  `applyObservedNameChange` (or updates the label manually).
- Effective processing requires `authorised && learningEnabled && !paused &&
  !globalPaused && accessGranted && notificationsEnabled`.

## Session / notification changes

- `NotificationReplyBuilder.build`: adds deleteIntent (`ACTION_DISMISS`),
  session-scoped data URIs on all intents, `setTimeoutAfter` matching the TTL.
- `ReplyDispatcher.dispatch`: always replaces the prompt with a non-replyable
  outcome notification (accepted-unverified / failed / empty / expired) via
  `NotificationReplyBuilder.notifyOutcome` (explicit POST_NOTIFICATIONS check).
- `ReplySessionStore.ConsumeResult.Expired` now carries `ourNotificationId` so
  the receiver can retire the stale prompt; termination records keep only
  reason + id.
- `AHumanApplication.onCreate` cancels leftover AHuman notifications from a
  previous process (their sessions no longer exist).

## Test seams

`FakeCipher` (test-only reversible non-plaintext cipher) and in-memory Room DBs
are injected through `AppContainer`. `verifyReplyAction`, `creatorPackageOf`
and `notificationAccessGranted` exist so Robolectric tests can exercise the
full pipeline without fabricating a WhatsApp-owned PendingIntent. Production
always uses the real checks.

---

# Phases 3–13 additions (2026-12-31)

## New packages and files

```
com.ahuman.assistant
├── AppContainer.kt (extended)      ModelStore, ModelManager, ModelDownloadManager,
│                                   LearningStore/LearningRepository, SuggestionOrchestrator,
│                                   ConversationContextStore, RecentReplyTargets,
│                                   ReplyUndoStore, ChatImportProcessor; NotificationCoordinator
│                                   now orchestrates privacy → learning → AI → modes
├── ai/
│   ├── SensitiveContentFilter.kt    SensitiveCategory, SensitivityAssessment, assess/text
│   ├── SuggestionModels.kt          SuggestionSource, SuggestionUnavailableReason
│   ├── PromptBuilder.kt             per-contact style prompt + cleanOutput
│   ├── PromptBuilderAutomation.kt   routine automation prompt
│   ├── SuggestionOrchestrator.kt    sensitive gate → grounded facts → model → outcome
│   ├── AutomationPolicy.kt          high-risk gates, limits, cooldown, disclosure, dedupe
│   └── model/
│       ├── NativeLlama.kt           JNI bridge (UTF-8 byte arrays)
│       ├── LlamaInferenceEngine.kt  InferenceEngine implementation
│       ├── InferenceEngine.kt       interface + GenerationRequest/Outcome
│       ├── ModelCatalog.kt          Qwen2.5 0.5B/1.5B (pinned SHA-256), Gemma manual
│       ├── ModelStore.kt            filesDir/models, .part, SHA-256, GGUF import
│       ├── ModelDownloadManager.kt  resumable HTTPS, verify, pause/cancel/retry/delete
│       └── ModelManager.kt          load on demand, single-flight, supersede, timeout, idle unload
├── learning/
│   ├── LearningModels.kt            ContactMode, ReplySource, StyleStats, LanguageMix,
│   │                                PatternStats, IntentStyle, TimingStats, VocabStats,
│   │                                CorrectionStats, ShadowStats, ConfidenceEvidence, AutomationStats
│   ├── LearningEngine.kt            decay, reply learning, suggestion feedback, shadow eval, automation stats
│   ├── ConfidenceEngine.kt          Wilson lower bound, readiness, summary, labels
│   ├── ShadowEvaluator.kt           semantic / tone / length / emoji / intent / edit similarity
│   ├── TextAnalysis.kt              LanguageDetector, EmojiUtil, IntentClassifier, FeatureExtractor
│   ├── LearningProfileCodec.kt      defensive JSON codec (encrypted at rest)
│   └── LearningRepository.kt        encrypted per-contact profiles + personal facts, mutex-serialised
├── knowledge/
│   └── PersonalKnowledge.kt         FactCategory, PersonalFact, codec, GroundedReplyEngine
├── importer/
│   ├── WhatsAppChatParser.kt        export parsing, media/system filtering
│   └── ChatImportProcessor.kt       preview stats + incremental application with cancel
├── data/learning/LearningStore.kt   Room entities learning_profiles/personal_facts/session_meta,
│                                    LearningDao, LearningStore (encrypted payload cache)
├── data/contacts/ContactDatabase.kt Room v2 with MIGRATION_1_2 (contacts + 3 new tables)
├── context/ConversationContext.kt   ConversationContextStore + PendingExchange + SuggestionState
├── notification/
│   ├── NotificationReplyBuilder.kt  suggestion area, Send suggestion/Edit/Regenerate actions,
│   │                                sensitive redaction, outcome with Undo, needs-input notice
│   ├── ReplyCaptureReceiver.kt      passes claimed session + source to coordinator
│   ├── NotificationActionReceiver.kt Ignore/Pause/Dismiss/Send suggestion/Regenerate/Undo
│   ├── ReplyUndoStore.kt            UndoableReply, RecentReplyTargets, UndoActionVerifier
│   └── ReplyDispatcher.kt           + dispatchUsingTarget, dispatchDelete
├── storage/AppSettingsStore.kt      non-sensitive settings + aggregate counters
├── diagnostics/DiagnosticsStore.kt  new events and counters for phases 3–9
├── ui/                              AHumanViewModel + 13 screens (see below)
└── cpp/
    ├── CMakeLists.txt               llama.cpp static CPU-only build + ahuman_llm.so
    ├── ahuman_llm_jni.cpp           JNI: load/generate/cancel/error/info/free, silent log
    └── llama.cpp/                   llama.cpp v1.2.0 trimmed (MIT; ggml CPU only)
```

## Incoming-message pipeline (Phases 3–8)

```
onNotificationPosted → (Phase 1/2 checks unchanged: pause/access/permissions/extract/identity/dedupe/authorise)
  verification.replyPendingIntent → RecentReplyTargets.remember(identityKey, fingerprint, target)   [memory]
  sensitive = SensitiveContentFilter.assess(text)                [deterministic, EN/HI/Hinglish]
  profile   = contactRepository.findById; lp = learningRepository.profileOrNew(id); mode = lp.mode
  language  = lp.languageMix.dominant() (default Hinglish)
  session   = sessionStore.create(..., deletePendingIntent)
  exchange  = contextStore.put(PendingExchange(..., assessment, intent, language, learningExcluded,
                                               mode, generationId, initialSuggestionState))
  if sensitive: diagnostics SENSITIVE_MESSAGE_FILTERED; learning.sensitiveSkipped++; no model, no learning
  if mode == LIMITED_AUTOMATION:
      assessment.sensitive ? BLOCK : AutomationPolicy.assess(...)
      ALLOW → attemptAutomation(): ensureLoaded → routine prompt (max 24 tokens) → re-check sensitivity,
              length ≤ 80, no newline, duplicate window → disclose on first → dispatchUsingTarget
              (verified reply PendingIntent) → undoStore.put(deletePendingIntent) → recordAutomation(sent)
              → outcome notification "Auto-reply sent …" [no style learning from model text]
      BLOCK → diagnostics AUTOMATION_BLOCKED(code) → fall through to assisted prompt
  postPrompt(notification with mode-appropriate content)
  if !sensitive && mode != MANUAL_LEARNING or Limited-fallback: generateForExchange (AI scope)
  if !sensitive && mode == MANUAL_LEARNING:                         generateForExchange (shadow)
```

### generateForExchange (AI Dispatchers.IO)

```
SuggestionOrchestrator.suggest(...)
  1 SensitiveContentFilter.isSensitive → Unavailable(SENSITIVE_MESSAGE)
  2 GroundedReplyEngine.respond (location/schedule/personal questions)
       Suggestion → Ready(source=PERSONAL_KNOWLEDGE)           [no model call]
       NeedsUserInput → Unavailable(NEEDS_USER_INPUT, reason)  [no model call]
  3 model path missing → Unavailable(MODEL_NOT_INSTALLED); runtime missing → Unavailable(MODEL_UNAVAILABLE)
    ensureLoaded(path) → false → Unavailable(MODEL_UNAVAILABLE)
  4 PromptBuilder.build(learned style + visible facts + intent style + message)
    ModelManager.generate(single-flight, timeout, cooperative cancel)
  5 Success → PromptBuilder.cleanOutput → Ready(source=MODEL, generationId, latencyMs)
    Failure → Unavailable(CANCELLED/TIMEOUT/PROMPT_TOO_LONG/GENERATION_FAILED/MODEL_UNAVAILABLE)
coordinator stale guard: exchange.generationId still == generationId, session still active (assisted)
Manual mode   → exchange.privateDraft = text (never shown)                   SHADOW_DRAFT_GENERATED
Assisted-like → exchange.suggestion = Ready/Unavailable; diagnostics; postPrompt(updated)   SUGGESTION_GENERATED
```

## Reply handling

```
ReplyCaptureReceiver → sessionStore.consume(sessionId)  [atomic]
  Ready → coordinator.onCapturedReply(session, text, source, generationId)
  source MANUAL:
     dispatchClaimedSession (Phase 1 unchanged) → dispatch → outcome
     accepted → settings.repliesForwarded++; undoStore.put(deletePendingIntent)
     learnFromManualReply:
        sensitive reply → SENSITIVE_REPLY_NOT_LEARNED (forwarded, not learned)
        exchange sensitive → no learning
        LearningEngine.recordReply(source=MANUAL)            LEARNING_EXAMPLE_RECORDED
        privateDraft present → ShadowEvaluator.evaluate → recordShadowEvaluation  SHADOW_DRAFT_EVALUATED
        contextStore.appendHistory("Them: …", "You: …")      [memory, bounded]
     discardExchange (remove from context; undo kept separately)
  Send suggestion (notification action → consume → onSendSuggestionTapped) OR
  Edit → MainActivity Intent → Review/Suggestion screen → submitEditedSuggestion (consume → sendSuggestion):
     verify exchange + ready + generationId match (else SUGGESTION_SUPERSEDED, nothing sent)
     verify not sensitive; dispatch(reply)
     accepted → counters; accepted/edited suggestion:
        ShadowEvaluator.evaluate(suggestion, finalText) → recordShadowEvaluation
        LearningEngine.recordReply(final text, source=SUGGESTION_EDITED)
        LearningEngine.recordSuggestionOutcome(ACCEPTED|EDITED, editSimilarity)
        ConfidenceEngine.addOutcome quality → confidence
  Regenerate → new generationId, cancelActive, suggestion=Generating, feedback REGENERATED (once) → generateForExchange(variant=n)
  Ignore/Reject → feedback IGNORED/REJECTED; exchange removed (never re-added)
```

## Confidence and readiness

```
confidence = Wilson lower bound (z = 1.2816, 90%) of decayed successSum / weight
evidence weight += 1 per outcome (shadow evaluation or suggestion outcome); quality 0..1
decay: 90-day half-life on evidence; 60-day half-life on style statistics
readiness (default 80%, configurable 50–95) = confidence ≥ target AND weight ≥ 20 AND distinct contexts ≥ 3
Reaching readiness only allows selecting Assisted / Limited automation; never sends or automates itself
Messages received alone never touch confidence
```

## Automation gates (AutomationPolicy.assess) — all must pass

```
globalPaused=false, mode=LIMITED_AUTOMATION, automationMasterEnabled=true, identity=SHORTCUT_ID,
readyForAssisted=true, confidence ≥ 85%, totalExamples ≥ 25, shadow.evaluated ≥ 10,
recent (≤10) acceptance ≥ 70%, not sensitive (filter), not financial/credentials/location/medical/
emergency/legal/relationship/sensitive-personal/unverified-fact/promise/question/group-like,
length ≤ 120, single line, intent ∈ {GREETING, THANKS, ACKNOWLEDGEMENT} or short STATEMENT ≤ 4 words,
cooldown 10 min, ≤ 3/day, duplicate window 30 min (in-memory hash), target fingerprint matches
First automated reply for a contact appends the auto-reply disclosure suffix
Generation output re-checked: sensitive filter, ≤ 80 chars, single line
Global pause = emergency stop (also blocks everything)
```

## Persistence model v2

`ahuman.db` version 2 (migration 1→2 adds 3 tables):
- `contacts` — unchanged columns (encrypted sensitive fields)
- `learning_profiles(contactId PK, profileCiphertext, mode, updatedAtMs)` — profileCiphertext = AES-GCM JSON of LearningProfile
- `personal_facts(id PK, factCiphertext, updatedAtMs)` — AES-GCM JSON of PersonalFact
- `session_meta(key PK, value)` — AES-GCM values (e.g. automation disclosure flag)

`ahuman_settings.xml` (plaintext, non-sensitive): global_paused, automation_master_enabled,
readiness_target_percent, model_idle_unload_minutes, generation_max_tokens, generation_temperature,
generation_timeout_seconds, active_model_id, replies_forwarded, suggestions_generated,
suggestions_accepted, suggestions_edited, automation_sent.

Model files: `filesDir/models/*.gguf`, `*.gguf.part`, `manifest.json`.

## Model runtime

- Native: `libahuman_llm.so` (llama.cpp v1.2.0, CPU-only, arm64-v8a, `-march=armv8.2-a+dotprod+fp16`).
- `ModelManager` single-flight: one resident model; `generate()` increments request id, cancels any
  active request (engine.cancelGeneration), waits for the native lock briefly, rejects stale results,
  enforces timeout, unloads after idle policy (default 5 min) or low memory.
- `ModelDownloadManager`: resumable Range download to `.part`; pause keeps part, cancel deletes it;
  SHA-256 verified before rename; storage checks; never treats early EOF after pause/cancel as size mismatch;
  late progress updates cannot override Paused/Idle.
- JNI exchanges prompts/outputs as UTF-8 byte arrays (Devanagari/emoji safe); native logging silenced.

## Test seams (AppContainer constructor)

`cipher`, `database`, `clock`, `verifyReplyAction`, `creatorPackageOf`, `notificationAccessGranted`,
`inferenceEngine`, `findDeleteAction`, `aiDispatcher` (Dispatchers.IO in production, Unconfined in tests),
`modelPathOverride` (tests only).

## Screens

Welcome, Setup, Home, Contacts, ContactProfile, LearningProgress, ModelManagement, Review,
SuggestionDetail, Knowledge, Settings, Diagnostics, ChatImport. Navigation routes in `AHumanApp.Routes`.
`MainActivity` handles the notification "Edit" intent (`ACTION_EDIT_SUGGESTION` + `EXTRA_SESSION_ID`).
