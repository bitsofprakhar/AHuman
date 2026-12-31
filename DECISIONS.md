# AHuman — Decisions (ADR log)

Format: decision, context, consequence. Dates are 2026-12-30 unless stated.

## D-001 — Native Android, Kotlin, Compose, single Gradle module
Manual DI through `AppContainer`; modular monolith with package boundaries.
**Why:** simplest structure that keeps UI, domain and Android integration
separate; avoids over-modularisation.
**Consequence:** one `:app` module; testable pure logic in small objects.

## D-002 — No INTERNET permission
The manifest declares the minimum permissions: `POST_NOTIFICATIONS` plus
`<queries>` for `com.whatsapp` (to open WhatsApp from our notification).
**Why:** guarantees local-only Phase 1 behaviour; no accidental telemetry.
**Consequence:** any later feature needing network requires an explicit
decision and user-facing justification; none is planned for the MVP.

## D-003 — Phase 1 state is in-memory only
Contacts, permissions, seen conversations, sessions and diagnostics are not
persisted. Only a single non-sensitive onboarding flag is stored in private
SharedPreferences (`ahuman_onboarding.xml`).
**Why:** spec requires temporary, explicitly authorised test conversations and
zero raw chat retention before encryption infrastructure exists.
**Consequence:** process death clears authorisations (also TEST 12). Phase 2/3
introduces persistent, Keystore-encrypted storage behind the same API.

## D-004 — Never retain message/reply text in sessions or diagnostics
`ReplySession` holds only action/session metadata. Text exists only on the
call stack between notification, capture receiver and `PendingIntent.send()`.
**Why:** zero permanent raw-chat retention; no logs of content.
**Consequence:** shadow prediction (Phase 6) must run before the user replies
and keep predictions in temporary memory only.

## D-005 — Reply forwarding uses only the original action
We use the notification's own reply action's `PendingIntent` and
`RemoteInput` result keys via `RemoteInput.addResultsToIntent()` and
`PendingIntent.send()`. We never construct WhatsApp intents or endpoints.
**Why:** supported Android mechanism; no reverse engineering.
**Consequence:** if the action is missing/immutable/ambiguous/wrong package we
fail safely and report the reason code.

## D-006 — API-31-safe immutability check
`PendingIntent.isImmutable()` is API 31+, not API 29 (lint caught this).
`PendingIntentChecks.isKnownImmutable()` returns false below API 31.
**Why:** correct API usage without lying about capability.
**Consequence:** on Android 9–11 we rely on the platform's pre-immutability
mutability model and report failure honestly.

## D-007 — `ReplySessionStore.consume()` is the single duplicate guard
The broadcast receiver calls `consume()` synchronously on the broadcast thread
before launching background dispatch. The store is a `ConcurrentHashMap` with
atomic `remove`. Our notification's reply PendingIntent also uses
`FLAG_ONE_SHOT` on API 31+.
**Why:** `BroadcastReceiver.onReceive` runs on the main thread; claiming there
makes two concurrent deliveries impossible to both dispatch. Tests cover
8-thread concurrency × 50 iterations.
**Consequence:** any second use of a session id yields `AlreadyUsed` and is
only counted in diagnostics.

## D-008 — No `goAsync()` in the listener service
`NotificationListenerService` does not expose `goAsync()`; work is launched on
a service-owned `CoroutineScope(SupervisorJob() + Dispatchers.Default)` and the
callback returns immediately.
**Why:** never block the system callback; follow the real API.
**Consequence:** the service owns a scope cancelled in `onDestroy`.

## D-009 — Our own notification reply uses AndroidX RemoteInput, not platform
The platform `RemoteInput.Builder` is not accepted by
`androidx.core.app.NotificationCompat.Action.Builder`. We use
`androidx.core.app.RemoteInput.Builder` for our own notification, and keep the
original WhatsApp inputs as platform `android.app.RemoteInput` for forwarding.
**Why:** compile-time compatibility of AndroidX NotificationCompat.

## D-010 — Explicit creator-package check
`PendingIntent.getCreatorPackage()` must equal `com.whatsapp` both at
verification and at dispatch time.
**Why:** prevents forwarding to an action created by another app even if it
somehow appeared in a WhatsApp notification.
**Consequence:** injectable in unit tests only, because Robolectric cannot
fabricate a PendingIntent owned by another package.

## D-011 — Conservative conversation identity
Shortcut id (`Notification.getShortcutId()`) is the preferred stable identity.
Title-based identity is used only when no other active conversation shares that
normalised title; otherwise the notification is skipped.
**Why:** spec forbids relying solely on display name and requires preventing
cross-contact replies. Android does not expose the notification's internal
conversation id to listeners, so this is the strongest supported signal.
**Consequence:** if WhatsApp does not populate shortcut ids on the F56,
title-based identity still works when unambiguous; two same-named active chats
are safely skipped and must be handled in Phase 2.

## D-012 — Diagnostics show codes only
`DiagnosticsStore` records event enums, short reason codes and counters. No
contact names, numbers, content or PendingIntent details.
**Why:** spec's logging restrictions also apply to diagnostics/UI.

## D-013 — Conservative reply-action matching
Exactly one action with exactly one free-form (non-data-only) RemoteInput whose
title/label is a known reply label ("Reply", "Respond", "Answer", Hindi
variants). Anything else is unsupported with a reason code.
**Why:** never guess result keys or trigger arbitrary notification actions.

## D-014 — Toolchain
Gradle 8.9 + AGP 8.7.3 + Kotlin 2.0.21 + Compose BOM 2024.10.01, compile/target
SDK 35, min SDK 28. Verified artifact availability before use.
**Why:** stable, mutually compatible set; JDK 21 is supported by AGP 8.7.

## D-015 — Single bottom navigation, Home is the anchor
Bottom tabs are Home, Contacts, Diagnostics; Welcome/Setup are full-screen
routes outside the bottom bar. Tab navigation pops back to Home.
**Why:** predictable back behaviour.

## D-016 — `ReplyDispatcher` has an injectable creator-package resolver
Default is the real `PendingIntent.creatorPackage`; tests inject
`com.whatsapp` to exercise the positive send path in Robolectric.
**Why:** lets automated tests prove the fill-in `RemoteInput` results reach the
original PendingIntent without pretending Robolectric is WhatsApp.

## Open questions for physical testing

- Does WhatsApp on the Galaxy F56 populate `Notification.getShortcutId()` for
  personal chats? (Affects identity strength.)
- Is WhatsApp's reply `PendingIntent` mutable? (Expected yes; if not, the exact
  reason code will show in Diagnostics.)
- Does the reply action title match our conservative label set in the device
  locale?
- Does WhatsApp use `MessagingStyle` on One UI 7 / Android 15? (If it uses the
  title/text fallback instead, extraction still works but group detection is
  weaker.)

---

# Phase 1 fixes and Phase 2 decisions

## D-017 — Separate raw notification events from unique incoming messages
Diagnostics count every WhatsApp post callback as `rawNotificationEvents`, then
filter group summaries, updates/reposts and duplicates before counting
`uniqueIncomingMessages` and before any session/prompt is created.
**Why:** one incoming message produced two or more counters because WhatsApp's
group summary and reposts all incremented the single "seen" counter.
**Consequence:** Home shows unique messages; Diagnostics shows raw events,
unique messages, updates skipped and summaries ignored separately.

## D-018 — In-memory fingerprint dedupe of messages
`MessageDeduper` stores SHA-256(identity key + message timestamp + sender +
text) in a bounded (512), TTL (24 h), in-memory LRU.
**Why:** reposts/updates of the same notification must not count twice or
re-alert; identical consecutive messages sent at different times must remain
distinct. Hashing keeps no message text.
**Consequence:** dedupe state resets on process death; a repost of an old
message after restart could be counted again (acceptable; no raw text kept).
Title fallback notifications use `postTime` as timestamp, so repost detection
is weaker there. Two identical messages in the same millisecond cannot be told
apart from a repost; different-timestamp consecutive messages are preserved.

## D-019 — Listener connection state strictly from service callbacks
`ListenerStatusStore` is updated only by `onListenerConnected`,
`onNotificationPosted` (`onCallback` promotes to connected), and
`onListenerDisconnected`/`onDestroy`. The previous access re-check inside
`onListenerConnected` that flipped state to disconnected was removed.
**Why:** it produced false "Not connected" while notifications were processed.
**Consequence:** a real posted callback self-heals stale state; UI additionally
requires access granted. Safe reconnection uses rate-limited
`requestRebind()` plus a manual Reconnect button; no optimistic UI state.

## D-020 — Room + KSP for persistent profiles; version bump
Room 2.6.1 (`room-runtime`, `room-ktx`, compiler via KSP 2.0.21-1.0.28,
`room-testing`), database `ahuman.db` version 1, `exportSchema = false`.
versionCode 2 / versionName `0.2.0-phase2`.
**Why:** structured, testable persistence with suspend DAO; Room does not
encrypt, so field encryption is explicit.
**Consequence:** KSP added to build; Robolectric tests use in-memory DB with
`@SQLiteMode(NATIVE)`.

## D-021 — Field-level AES-256-GCM via Android Keystore
`AndroidKeystoreCipher` encrypts identity key, display label, last observed
label and preference JSON with a non-exportable Keystore key (alias
`ahuman_contact_store_v1`), random 12-byte IV per value, Base64(IV||ciphertext).
Flags/timestamps stay plaintext.
**Why:** identity keys and contact labels are personal data; Phase 2 requires
appropriate Keystore-backed protection before AI phases.
**Consequence:** Keystore is unavailable in Robolectric, so tests inject
`FakeCipher`; rows that fail decryption are skipped. DB export would reveal
only ciphertext for those fields.

## D-022 — Permissions default OFF; revoke vs delete are distinct
New and re-authorised profiles always start with `learningEnabled = false`,
`paused = false`. "Remove authorisation" keeps the encrypted profile with
`authorised = false`; "Delete profile" removes the row. Delete requires UI
confirmation.
**Why:** explicit authorisation; users can keep labels while revoked or remove
data entirely.

## D-023 — Generic titles are never identities; "Unknown" is legitimate
`ConversationTitlePolicy` blocks a small conservative set of WhatsApp
system/aggregate titles (e.g. "WhatsApp", "Checking for new messages",
"Group summary") from becoming a title-based identity. Only used when no
stable shortcut id exists; with a stable id, identity still comes from it.
"Unknown" and other unusual saved names are not generic.
**Why:** device testing showed "Unknown" is a real saved contact name; rejecting
it would break legitimate contacts. Generic titles without ids would otherwise
merge unrelated chats.

## D-024 — Name changes require confirmation; title identities never merge
For stable-id profiles, a differing observed WhatsApp name sets
`nameChangePending` + `lastObservedLabel`; `displayLabel` changes only on
`applyObservedNameChange` or manual edit. A title-only notification is skipped
as ambiguous if any stored stable-id profile has that displayed name.
**Why:** never merge unrelated conversations by name; never silently overwrite
the user-approved label.

## D-025 — Injectable test seams in `AppContainer`
`cipher`, `database`, `clock`, `verifyReplyAction`, `creatorPackageOf` and
`notificationAccessGranted` are constructor-injectable; production defaults
use real Room/Keystore/verifier/access checks.
**Why:** Robolectric cannot fabricate WhatsApp-owned PendingIntents or a real
Android Keystore; the seams let the coordinator pipeline be tested end-to-end
without weakening production behaviour.

## D-026 — Prompt lifecycle hardening
Our prompt gets a swipe-away `deleteIntent` (invalidates session), a
`setTimeoutAfter` matching TTL, session-scoped data URIs on every PendingIntent,
and outcome replacement for every dispatch/expiry result. `onNotificationRemoved`
and a new message for the same contact both invalidate prior sessions;
`Application.onCreate` cancels prompts left from a dead process.
**Why:** Phase 1 audit found ignore/swipe did not retire prompts, failure paths
left reply fields usable, and PendingIntents could theoretically collide.
**Consequence:** a consumed or expired session can never be replied to twice
from the UI, in addition to atomic `consume()`.

---

## 2026-12-31 — Phases 3–13 decisions

- **Inference runtime**: llama.cpp v1.2.0 bundled as a static arm64 CPU
  library via NDK/CMake (no extra runtime AAR, full GGUF support, cancellable,
  offline). Rejected cloud APIs, ML Kit GenAI/AICore (unavailable on Exynos),
  and per-contact fine-tuning.
- **Default model**: Qwen2.5 0.5B Instruct Q4_K_M (Apache-2.0, 491 MB, Hindi +
  Hinglish capable); Qwen2.5 1.5B offered; Gemma 3 1B is manual import only
  because its licence requires user acceptance.
- **No model bundled**: keeps APK ~67 MB debug / ~51 MB release; model is an
  explicit, verifiable, resumable download (pinned SHA-256).
- **INTERNET permission** is now declared solely for the user-initiated model
  download; cleartext HTTP is forbidden.
- **Personalisation** = per-contact encrypted bounded statistics rendered into
  a prompt; no per-contact models or on-device training.
- **Confidence** = Wilson lower bound over evaluated outcomes only; readiness
  default 80% (configurable 50–95) requires evidence weight ≥ 20 and ≥ 3 contexts.
- **Sensitive filter is deterministic regex-based** (EN/HI/Hinglish) so it is
  predictable, testable, offline and never depends on the model.
- **Grounded personal knowledge** is deterministic and clearly labelled as "Your
  personal knowledge" — not AI; it never invents facts and returns Needs-user-input
  when no fact exists.
- **Limited automation** is off by default, gated by a global master switch,
  per-contact opt-in, high thresholds and a conservative allow-list; questions
  and all high-risk categories are always blocked; global pause is the emergency stop.
- **Clipboard/undo**: the "Undo" action uses only WhatsApp's own verified
  "Delete message" PendingIntent if it was present on the notification; never
  synthesised.
- **AI scope** uses an injectable dispatcher so Robolectric tests can drive the
  async pipeline deterministically.
