# AHuman — Privacy & Security

AHuman is designed so that your messages, replies and personal details never
leave the phone. It has no cloud processing, no external AI API, no remote
analytics and no account.

## 1. Data AHuman stores

| Data | Where | Protection | Retention |
|---|---|---|---|
| WhatsApp conversations (raw messages, replies, drafts, suggestions, temporary history) | **RAM only** (`ConversationContextStore`, `ReplySessionStore`, `RecentReplyTargets`, `ReplyUndoStore`) | not persisted | ≤ 10 minutes / until the reply is handled, superseded or the app process ends |
| Contact profiles (identity key, user label, observed name, permissions, timestamps) | `ahuman.db` → `contacts` | identity, label, observed name, preferences: AES-256-GCM (Android Keystore key `ahuman_contact_store_v1`, non-exportable) | until deleted |
| Learned communication profiles (statistics, bounded counters, confidence evidence) | `ahuman.db` → `learning_profiles` | whole JSON encrypted AES-256-GCM | until deleted / reset / app reset |
| Personal facts | `ahuman.db` → `personal_facts` | whole JSON encrypted AES-256-GCM | until deleted, expiry, or app reset |
| Session metadata | `ahuman.db` → `session_meta` | encrypted | until reset |
| Settings & aggregate counters (global pause, automation master, target %, model id, replies forwarded, suggestions generated/accepted/edited, automation sent) | `ahuman_settings.xml` | plaintext (non-sensitive) | until reset |
| Downloaded/imported model files (GGUF) | `filesDir/models/*.gguf` + `manifest.json` | non-sensitive weights; metadata only | until deleted |
| Model download partial files | `filesDir/models/*.gguf.part` | non-sensitive | deleted on cancel / verification failure |
| Diagnostics | RAM only | aggregate counters + event codes only | until process ends |

**Never stored on disk:** raw incoming messages, typed replies, AI drafts,
suggestions, temporary conversation history, extracted message text, phone
numbers, message timestamps, PendingIntents, RemoteInputs.

## 2. Encryption details

- Key: 256-bit AES key generated in the Android Keystore, `PURPOSE_ENCRYPT | PURPOSE_DECRYPT`, block mode GCM, no padding, randomised encryption (fresh 12-byte IV per value), not user-authentication-bound and non-exportable.
- Stored format: `Base64(IV || ciphertext || 128-bit GCM tag)`.
- AAD is not used; each value is independent.
- **Failure handling:** a row that cannot be decrypted (corruption, key reset
  after device restore) is skipped, never crashes. Deleting the profile or
  "Delete all personal data" clears it.
- **What this protects against:** offline reading of app storage / backup
  extraction by another app or a device forensic copy without the Keystore key.
  It does not protect against a rooted/compromised device with an unlocked
  Keystore. File-based encryption (Android FBE) is the first layer.

## 3. Backups

- `android:allowBackup="false"`.
- `res/xml/backup_rules.xml` excludes root, file, database, sharedpref and
  external domains.
- `res/xml/data_extraction_rules.xml` excludes the same domains for cloud
  backup and device-to-device transfer.
- No data is exported for backup. Google Drive backup of AHuman data is impossible.

## 4. Sensitive-content filtering

`SensitiveContentFilter` (deterministic regexes, English + Hindi + Hinglish)
classifies text into: OTP, password/credentials, banking/financial, payment
request, personal details (Aadhaar, PAN, email, phone, 10+ digit numbers, card
numbers via Luhn), suspicious links/phishing.

When a message is sensitive:
- it is **not** sent to the language model,
- it is **not** learned from (incoming or reply),
- it is **not** auto-replied to,
- the notification and Review screen show only: *"Sensitive message (<category>)
  — preview hidden. Open WhatsApp to view."*
- the manual reply path still works; the typed reply is forwarded but not learned.

The filter is conservative: a false positive only disables AI/learning for one
message; manual replying is always available.

## 5. Logging and diagnostics

- No `android.util.Log`, `println`, `printStackTrace` or `System.out` in
  `src/main`.
- llama.cpp logs are silenced via `llama_log_set(silent_log, nullptr)`.
- Diagnostics screen shows aggregate counters and event enum names with a short
  machine reason code (e.g. `SKIPPED_PAUSED`, `sensitive_content`) — never text,
  names, numbers or identifiers.
- Message fingerprints for dedupe are SHA-256 hex in memory only (bounded 512,
  24 h TTL).

## 6. Permissions and components

| Component | Exported | Notes |
|---|---|---|
| `MainActivity` | true (launcher only) | — |
| `WhatsAppNotificationListenerService` | false | requires `BIND_NOTIFICATION_LISTENER_SERVICE` |
| `ReplyCaptureReceiver` | false | receives RemoteInput replies from our notification |
| `NotificationActionReceiver` | false | Ignore / Pause / Dismiss / Send suggestion / Regenerate / Undo |

Permissions: `POST_NOTIFICATIONS`, `INTERNET` (model download only). No
accessibility service, no location, microphone, camera, contacts or storage
permissions. Cleartext HTTP is forbidden (`network_security_config.xml`);
networking is limited to `ModelDownloadManager` → `huggingface.co` over HTTPS.

## 7. Network use

The only network request in the app is a user-initiated HTTPS download of a
GGUF model file from the official Hugging Face repository (plus redirects to
their CDN). Request headers contain a generic client identifier only
(`AHuman-Android/1.0 (on-device model download)`). No query parameters, no
device identifiers, no message content. The download is verified against a
SHA-256 pinned in `ModelCatalog` before it is used.

## 8. Temporary context expiry

- `ConversationContextStore`: TTL 10 min, max 32 exchanges, max 4 history lines
  per contact (each 300 chars). Pruned on every notification, on reply, on
  ignore, on pause, on revoke, on global pause and on reset.
- `ReplySessionStore`: single-use, TTL 10 min.
- `RecentReplyTargets`: verified WhatsApp reply targets in memory, 30 min TTL,
  never persisted.
- `ReplyUndoStore`: WhatsApp "Delete message" action for one-step undo, 5 min
  TTL, used once.

## 9. Revocation, pause and reset

- Revoking notification access (listener disconnect, every callback, app
  resume) invalidates all sessions, clears context and cancels generation.
- Global pause is the emergency stop: no processing, no suggestions, no
  automation; sessions invalidated; context cleared.
- Per-contact revoke/delete/pause clears that contact's sessions, context, undo
  targets and (on delete) its learning profile and contact-scoped facts.
- "Delete all personal data" removes contacts, learning profiles, facts,
  settings, diagnostics, sessions and context.
- "Delete all personal data AND downloaded models" also deletes GGUF files.
- The onboarding flag is intentionally kept.

## 10. Personal knowledge

Facts are collected only from manual entry. AHuman never reads location,
microphone, camera, contacts or other apps. Facts can expire and be scoped to
chosen contacts. Grounded answers are derived deterministically from saved
facts; when no fact applies, AHuman asks the user instead of inventing.

## 11. Android backup / device transfer

All domains are excluded in both `backup_rules.xml` and
`data_extraction_rules.xml`; `allowBackup=false`.

## 12. Audited in tests

- `Phase3To8IntegrationTest.rawTextIsNeverPersistedInLearningOrFacts`
- `Phase3To8IntegrationTest.learningProfileSurvivesReloadFromEncryptedDatabase`
- `Phase3To8IntegrationTest.factsAreEncryptedAtRestAndDeletable`
- `Phase3To8IntegrationTest.sensitiveIncomingIsNotSentToModelAndNotLearned`
- `Phase3To8IntegrationTest.sensitiveReplyToNormalMessageIsForwardedButNotLearned`
- `Phase3To8IntegrationTest.globalPauseClearsContextAndCancelsEverything`
- `Phase3To8IntegrationTest.permissionRevocationInvalidatesLearningContextToo`
- `Phase3To8IntegrationTest.resetAllDeletesEveryStore`
- `SensitiveContentFilterTest` (11 tests)
- `NotificationCoordinatorTest.rawMessageAndReplyTextAreNeverPersisted`
