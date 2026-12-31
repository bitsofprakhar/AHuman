# AHuman — Final Physical-Device Testing Checklist

Target device: **Samsung Galaxy F56** (Android 14 / One UI 6, arm64).
APK: `app\build\outputs\apk\debug\app-debug.apk` (version 1.0.0, versionCode 3).

Run the tests **in order**. Each test lists the steps, the expected result and
what to do if it fails. Phases 0–2 repeat the earlier tests so this file is the
single consolidated checklist. Tick items as you go.

Legend: **PASS/FAIL** is what you observe on the phone. Unless stated, no ADB is
needed; ADB commands are provided where they help.

---

## Preparation

- [ ] **PREP-1** Copy `app-debug.apk` to the phone (USB or file transfer) and install it (allow *Install unknown apps* for the file manager; *Install anyway* on Play Protect).
  - Expected: AHuman appears in the app drawer; version 1.0.0.
  - Troubleshooting: "App not installed" → uninstall an older AHuman first (`com.ahuman.assistant`); "Blocked by Play Protect" → *Install anyway*.
- [ ] **PREP-2** Have a second person / second phone ("Test Contact") able to send normal **one-to-one** WhatsApp messages. Do **not** use a group chat.
- [ ] **PREP-3** Free storage: at least **1 GB** for the 0.5B model (or 2 GB if you also try the 1.5B). Settings → Battery and device care → Storage.
- [ ] **PREP-4** Keep AHuman installed (do not uninstall between phases).

---

## Phase 0 — Foundation

- [ ] **P0-1** Open AHuman. Expected: Welcome/onboarding screen loads with no crash.
- [ ] **P0-2** Rotate the phone / switch dark mode (Settings → Display → Dark). Expected: layout readable in both themes, no clipped text.

---

## Phase 1 — WhatsApp notification detection & manual reply forwarding

- [ ] **P1-1 Onboarding & permissions.** Tap *Continue to setup*. Grant **Notification access** (Settings → Notification access → AHuman notification access ON) and **Show notifications**. Return to AHuman.
  - Expected: Setup shows *Access: Granted*, *Notifications: Enabled*, *WhatsApp installed: Yes*. Tap *Continue*. Home shows Notification access, Our notifications, Listener service = **Connected** (green).
  - Troubleshooting: if listener shows *Not connected* while access is granted, tap **Reconnect listener**; toggle notification access off/on.
- [ ] **P1-2 Detection & authorisation.** Test Contact sends "Hello from AHuman test". Open **Contacts** tab → *Recently detected* shows the contact. Tap **Authorise**, keep the label, confirm.
  - Expected: contact appears under *Authorised*. Home → Authorised contacts shows 1.
- [ ] **P1-3 Learning is OFF by default.** Do not enable anything yet. Test Contact sends another message.
  - Expected: **no** AHuman notification appears; Diagnostics shows `SKIPPED_LEARNING_DISABLED` (or the message is counted as unique incoming and skipped). Contacts → contact → Learning mode is OFF.
- [ ] **P1-4 Enable learning.** Contacts → contact → **Learning mode** ON.
- [ ] **P1-5 Manual reply forwarding.** Test Contact sends "Test reply please". AHuman posts *"Reply to <name>"*.
  - Tap **Reply** on AHuman's notification, type "Got it, thanks", send.
  - Expected: AHuman's prompt is replaced by *"Reply captured — dispatch accepted by Android…"*. WhatsApp shows the sent message to the Test Contact. Diagnostics: `INTERACTIVE_NOTIFICATION_POSTED`, `REPLY_CAPTURED`, `DISPATCH_ACCEPTED_UNVERIFIED`.
  - Troubleshooting: `REPLY_ACTION_UNSUPPORTED` → WhatsApp version's notification format differs; note `lastActionUnsupportedReason` on Diagnostics. Nothing is sent automatically — never guess.
- [ ] **P1-6 Ignore.** New message → tap **Ignore** on AHuman notification.
  - Expected: notification disappears; nothing sent to WhatsApp; Diagnostics `SESSION_IGNORED_BY_USER`.
- [ ] **P1-7 Pause learning (notification action).** New message → tap **Pause learning**.
  - Expected: Learning mode turns OFF for that contact; notification disappears; next message produces no prompt; Diagnostics `CONTACT_PAUSED_BY_USER`.
- [ ] **P1-8 Swipe away.** Re-enable learning. New message → swipe away AHuman's notification. Tap Reply from the (gone) notification is impossible; Diagnostics should show no dispatch. Expected: no message sent.
- [ ] **P1-9 Duplicate prevention.** Send one message; wait for prompt; tap Reply once and send "once only". Expected: exactly one WhatsApp message; second attempt (if possible) shows `DUPLICATE_OR_STALE_REPLY_BLOCKED`.
- [ ] **P1-10 Counting.** Diagnostics → Incoming pipeline: for one fresh message with the chat closed, *Raw notification events* increases by 1 (or 2 if WhatsApp also posts a summary), *Unique incoming messages* by 1, *Group summaries ignored* by 0–1, *Updates/reposts skipped* may increase on shade refreshes.
- [ ] **P1-11 Global pause.** Home → **Global pause** ON. Test Contact sends a message. Expected: nothing processed; Diagnostics `SKIPPED_PAUSED`. Turn Global pause OFF.
- [ ] **P1-12 Permission revocation.** Android Settings → Notification access → AHuman OFF. Send a message. Re-open AHuman.
  - Expected: Home *Notification access: Not granted*, *Listener service: Not connected*. No prompt appears while revoked. Re-grant → listener reconnects.

---

## Phase 2 — Persistent contact profiles, identity & permissions

- [ ] **P2-1 Persistence.** Force-stop AHuman (Settings → Apps → AHuman → Force stop), reopen. Contacts → authorised contact, its Learning mode state, label and permissions are still there.
- [ ] **P2-2 Reboot persistence.** Restart the phone, open AHuman once. Contacts intact; Home listener shows Connected after opening the app; send a test message → prompt appears.
  - Troubleshooting: if listener shows *Not connected*, tap **Reconnect listener**; on Samsung set Settings → Battery → Background usage limits → never sleeping apps → add AHuman (optional).
- [ ] **P2-3 Labels.** Contact profile → **Edit label** → save a new label. Expected: label changes only in AHuman; WhatsApp unchanged.
- [ ] **P2-4 Name change.** Ask Test Contact to change their WhatsApp display name and send a message. Expected: contact shows a **Name changed** pill and a card: *"WhatsApp now shows this conversation as … Your label was not changed."* Tap **Keep current** (first time), then test again with **Update label** → label changes.
- [ ] **P2-5 Duplicate names.** If two chats share a display name, both appear with distinct `Ref xxxxxx`. Expected: authorising one does not affect the other.
- [ ] **P2-6 Revoke / re-authorise / delete.**
  - Contact profile → **Revoke** → appears under Contacts → *Removed authorisations*. Re-authorise → Learning mode is OFF again.
  - Contact profile → **Delete profile** → confirm → gone from Contacts; any open prompt cancelled.
- [ ] **P2-7 Encrypted database check (optional, ADB, debug build).** Run the ADB commands in `TESTING.md` §4. Expected: `ahuman.db` contains no plaintext contact label or a marker from a test message; `ahuman_settings.xml` has only booleans/numbers.

---

## Phase 3 — Privacy and encrypted persistence

- [ ] **P3-1 Sensitive incoming is excluded.** Test Contact sends "Your OTP is 482913 do not share". Expected: AHuman notification shows *"Sensitive message (OTP / verification code) — preview hidden. Open WhatsApp to view."*; no AI suggestion is shown; Diagnostics *Sensitive messages filtered* = 1. Reply manually (send "ok"). Then open the contact's profile: *Learning examples* must **not** increase; *Sensitive skipped* increments.
- [ ] **P3-2 Sensitive reply not learned.** Send a normal message ("hello"). Reply via AHuman with "my password is abc123". Expected: message is forwarded; Learning examples unchanged; Diagnostics *Sensitive replies not learned* increments.
- [ ] **P3-3 Other categories.** Try messages: "500 rupaye bhej do", "click here to claim prize https://bit.ly/x", "my aadhaar is 1234 5678 9012". Expected: each shows a redacted preview with the right category (payment/bank, link, personal details) and is not learned.
- [ ] **P3-4 Raw content not persisted (ADB, debug build).** After sending a unique marker message and reply, pull `ahuman.db` and `shared_prefs/ahuman_settings.xml` and search for the marker (commands in `TESTING.md` §4). Expected: **no matches**. The `learning_profiles.profileCiphertext` and `personal_facts.factCiphertext` values are Base64-like ciphertext, not readable JSON.
- [ ] **P3-5 Temporary context expiry.** Send a message, do not reply. Expected: after ~10 minutes the prompt auto-expires ("Reply expired") and Review tab no longer lists the exchange; Diagnostics *Expired sessions* increments.
- [ ] **P3-6 Backups disabled.** Settings → Apps → AHuman → *Back up* / verify `allowBackup=false` via ADB `dumpsys package` (optional). Expected: AHuman data not included in Google backup.
- [ ] **P3-7 Individual deletion.** Contact profile → Delete profile. Facts scoped only to that contact remain visible as global facts; profile and learning gone.
- [ ] **P3-8 Complete local deletion.** Settings → Delete local data → **Delete all personal data**. Expected: Contacts empty, Learning empty, Review empty, Knowledge empty (if any), Diagnostics reset, Global pause OFF. Model stays installed.
- [ ] **P3-9 Permission revocation clears state.** With an open prompt, revoke Notification access in Android Settings, then re-open AHuman. Expected: prompt disappeared; Diagnostics `ALL_SESSIONS_INVALIDATED_ACCESS_REVOKED`; Review empty.
- [ ] **P3-10 No logs.** (ADB optional) `adb logcat -d | Select-String "482913|marker"` → no output from AHuman. AHuman writes nothing to Logcat.

---

## Phase 4 — Personalised communication learning

> Re-authorise the Test Contact and enable Learning mode before continuing.
> Do this with the AI model installed if you want shadow learning too (Phase 5).

- [ ] **P4-1 Language mix.** Exchange ~6–8 messages in Hinglish (e.g. "kaha hai bhai" → reply "ghar pe hu yaar"), then ~4 in English, ~2 in Devanagari. Contact profile → *Learned preferences → Languages* should show a mix dominated by Hinglish/English/Devanagari as used.
- [ ] **P4-2 Length & tone.** Reply briefly ("haan", "ok") several times, then once with a longer sentence. *Reply length* shows average characters/words and Short/Medium/Detailed; *Tone* shows something like Short and direct / Warm / Formal.
- [ ] **P4-3 Emoji.** Reply with emoji (😂😂, 👍) a few times. *Emoji* shows Frequent/Regular/Occasional and favourite emoji; *Laughter style* shows `😂`/`haha`.
- [ ] **P4-4 Capitalisation & punctuation.** Reply in lowercase without full stops; then in proper capitalisation with "!". *Capitalisation* switches to Mostly lowercase/proper capitals; *Punctuation* reflects `!`, no `.`, questions.
- [ ] **P4-5 Greetings/acknowledgements/sign-offs.** Use "Hi", "haan bhai", "chalo milte hai" a few times. Profile lists them under *Greetings you use*, *Acknowledgements*, *Sign-offs*.
- [ ] **P4-6 Context-dependent.** Reply to "Kaha hai?" with "ghar pe hu"; reply to "kal college aaega?" with "haan bhai aaunga 9 baje". Profile *Context* shows `question where: ~10 chars (n×)` and `question plan: ~22 chars (n×)`.
- [ ] **P4-7 Timing.** Reply quickly once, slowly once. Profile *Reply timing* shows a typical latency bucket and active hours.
- [ ] **P4-8 Independence.** Authorise a second contact and reply in a completely different style (e.g. formal English, no emoji). Each profile shows its own separate statistics; changing one does not alter the other.
- [ ] **P4-9 Decay/adaptation.** Not practical to wait 60 days; verify the code path by unit tests (`LearningEngineTest.decayReducesStyleWeightButKeepsExamplesCount`) — mark N/A on device.
- [ ] **P4-10 Persistence of learning.** Force-stop and reopen. Profile statistics, confidence and suggestion feedback are unchanged (encrypted reload).

---

## Phase 5 — Real on-device language model

- [ ] **P5-1 AI model screen.** Settings → **AI model**. Expected: *Native runtime (llama.cpp, CPU only): Available*; *Active model: None installed*; list shows Qwen2.5 0.5B Instruct (Q4_K_M) — **Recommended**, with Download size ≈ 468.6 MiB, licence Apache-2.0.
- [ ] **P5-2 Download + progress.** Tap **Download** on Qwen2.5 0.5B. Expected: progress bar with bytes / total / % / speed; *Pause* and *Cancel* buttons visible.
- [ ] **P5-3 Pause & resume.** Tap **Pause** mid-download. Expected: state *Paused at X MB of 468.6 MB*; **Resume** continues from X (not from 0).
- [ ] **P5-4 Cancel.** Start again, tap **Cancel**. Expected: returns to *Download* with 0 bytes; partial file gone (storage check in Settings → Storage: AHuman size returns to ~base).
- [ ] **P5-5 Complete + integrity verification.** Download to completion (use Wi-Fi). Expected: *Verifying SHA-256…* then **Installed**, **Active**. Diagnostics `MODEL_DOWNLOAD_COMPLETED`, `MODEL_VERIFIED`.
  - Troubleshooting: `checksum_mismatch` → file deleted; tap **Download again**. `network_error` → Retry resumes. `insufficient_storage` → free space.
- [ ] **P5-6 Readiness test.** Tap **Readiness test**. Expected: brief *"Loading the model and generating a short test reply…"*, then green message *"Model loaded and generated a reply in NNNN ms."* Diagnostics `MODEL_READINESS_TEST_PASSED`.
  - Record the ms value: ______ ms. If it fails: note the message; check storage; try re-download; report.
- [ ] **P5-7 Real suggestion quality (quick check).** With the contact in Manual learning mode, send "kaise ho bhai?". AHuman generates a private draft (not shown). Reply manually. Open contact profile → *Private draft evaluation (shadow learning)* shows Overall/Semantic/Tone/Length/Emoji/Language/Intent scores > 0. Diagnostics `SHADOW_DRAFT_GENERATED`, `SHADOW_DRAFT_EVALUATED`.
- [ ] **P5-8 Unload & reload.** Wait 5 minutes without messages (or tap **Unload now**). Expected: *Model in memory: Not loaded*. Next message/readiness test loads it again automatically.
- [ ] **P5-9 Generation settings.** AI model → Generation settings: change max tokens/temperature/timeout; values persist after restart (force-stop, reopen).
- [ ] **P5-10 Optional 1.5B.** (If time) Download Qwen2.5 1.5B (1.12 GB), **Use this model**, readiness test, compare speed/quality, then delete 0.5B or return to it.
- [ ] **P5-11 Optional Gemma import.** Tap **Open official page** → accept Gemma terms in the browser → download a Q4 GGUF → return → **Import GGUF** → pick file. Expected: *Imported "…". It is now the active model.* **Verify integrity** passes; readiness test passes. Delete afterwards.
- [ ] **P5-12 Model deletion.** Delete the active model (confirm). Expected: *Active model: None installed*; next message in Assisted mode → notification says *"No suggestion: install the on-device AI model"*; manual reply still works.
- [ ] **P5-13 Performance/battery (observe).** Reinstall 0.5B. Send 5 messages over a few minutes and watch generation time and battery/temperature in Device care → Battery. Record average latency: ______ ; phone warm/hot? ______.
  - Troubleshooting: very slow → use 0.5B, lower max tokens (40–60), close other apps. Overheating → reduce max tokens, leave 5+ min between heavy use.

---

## Phase 6 — Shadow learning and confidence engine

- [ ] **P6-1 Confidence starts at 0%.** Fresh contact: Learning progress shows *0% confidence*, *No evidence yet*, examples 0, shadow evaluations 0; *Areas needing more learning* lists “No evaluated examples yet…”.
- [ ] **P6-2 Receiving messages alone does not raise confidence.** Send 5 messages but do not reply. Expected: confidence stays 0%; examples/shadow evaluations 0.
- [ ] **P6-3 Manual replies raise evidence.** Reply manually to 5–10 messages with the model installed. Expected: Learning examples and Shadow evaluations increase; Confidence % begins to rise (small — a conservative lower bound); *Evaluated outcomes* = examples + suggestion outcomes.
- [ ] **P6-4 Suggestion feedback (assisted).** Once readiness is reached and Assisted is selected: accept one suggestion, edit one, regenerate one, ignore one, reject one. Contact profile → *Suggestion feedback* counts them; *Recent outcomes* shows ✓/✗; acceptance % updates.
- [ ] **P6-5 Readiness target configurable.** Settings → Personalisation → move slider to 60% then 95%. Expected: contact's *Readiness target* updates; Assisted becomes selectable when confidence ≥ target AND evidence weight ≥ 20 AND ≥ 3 distinct contexts.
- [ ] **P6-6 Reaching target does not send or automate.** When the target is reached, the profile shows *"Ready for assisted replies. Readiness never enables automation or sends anything automatically."* Nothing has been sent without your tap; mode stays Manual until you choose Assisted.
- [ ] **P6-7 Display fields.** Learning progress screen displays for each contact: examples processed, confidence %, readiness bar, shadow evals, acceptance, areas needing learning. Profile shows per-metric shadow scores.

---

## Phase 7 — AI-assisted reply modes

> To reach Assisted mode on device: either (a) keep replying manually with the model installed until readiness is reached (may take many replies), or (b) for a quick UI test of the Assisted notification, note that the mode cannot be forced from the UI — this gating is intentional. Plan a longer session for the full flow.

- [ ] **P7-1 Mode selection gating.** Fresh contact → contact profile → *Operating mode*: **Assisted** and **Limited automation** rows show **Use** disabled; text explains the target is not reached. Expected: cannot enable yet.
- [ ] **P7-2 Switch to Assisted (after readiness).** Once ready, tap **Use** on *Assisted reply*. Expected: *Current* pill on Assisted. Diagnostics `SUGGESTION_GENERATED` on next message.
- [ ] **P7-3 Notification in Assisted mode.** Test Contact sends "kaise ho bhai?". Expected: AHuman notification shows the message and *"Suggested reply (On-device AI): …"*; expanded text shows *Suggested reply (On-device AI)*; actions include **Send suggestion**, **Edit**, **Regenerate**, **Reply**, **Ignore**, **Pause learning**, **Open WhatsApp**. Preview line shows *Suggested: …*.
  - Nothing is sent until you tap an action.
- [ ] **P7-4 Send suggestion.** Tap **Send suggestion**. Expected: WhatsApp receives the suggested text; notification → *Reply captured*; Diagnostics `SUGGESTION_ACCEPTED`, `LEARNING_EXAMPLE_RECORDED (accepted_suggestion)`. Profile: *Accepted* +1.
- [ ] **P7-5 Edit.** New message → tap **Edit** → AHuman opens the *Suggested reply* screen with the suggestion pre-filled in *Your reply* → change the text → **Send edited reply**. Expected: the edited text is sent; *Edited* +1; *avg edit similarity* recorded; `SUGGESTION_EDITED`. Also test **Send reply** without changes when the text field equals the suggestion (recorded as accepted-like reply).
- [ ] **P7-6 Regenerate.** New message → tap **Regenerate**. Expected: suggestion area shows *Writing a personalised suggestion…* then a new suggestion; `SUGGESTION_REGENERATED`; *Regenerated* +1.
- [ ] **P7-7 Ignore / Reject / Write manually / Pause learning.** From the notification: **Ignore** removes prompt, records *Ignored* +1; **Pause learning** turns learning off for the contact. From the review screen: **Reject** records *Rejected*; **Write manually** returns to notification Reply field; **Pause learning** disables learning.
- [ ] **P7-8 Stale suggestion cannot be sent.** Notification shows a suggestion; before tapping, Test Contact sends a *second* message. Expected: old prompt replaced (new session); if you tap an old action (not possible after replacement), `SUGGESTION_SUPERSEDED` is recorded. The new suggestion is generated for the new message.
- [ ] **P7-9 Regenerate during generation cancels stale.** With slow model: trigger message, immediately tap Regenerate. Expected: only the newer generation's suggestion is shown; `GENERATION_CANCELLED` or `SUGGESTION_SUPERSEDED` appears; no stale text.
- [ ] **P7-10 Grounded reply not presented as AI.** Add status "Room" (Phase 8). Send "Kaha hai?" in Assisted mode. Expected: suggestion "Room pe hu" tagged *Your personal knowledge*, not *On-device AI*. `PERSONAL_KNOWLEDGE_USED`.
- [ ] **P7-11 No suggestion → manual.** Delete the model (or disable it). Assisted message → notification says *"No suggestion: install the on-device AI model in AHuman → AI model. Write your reply below."* Reply still works and is learned. `SUGGESTION_FAILED` or `shadow skipped`.
- [ ] **P7-12 Limited automation is OFF by default.** Contact profile → *Limited automation*: master switch OFF; text explains the rules. In Settings → Emergency stop & automation: *Automation master switch* OFF.
- [ ] **P7-13 Limited automation gating.** (After readiness) Switch contact to Limited automation with master switch OFF → send "Hi" → Expected: NOT auto-sent; Diagnostics `AUTOMATION_BLOCKED` with `master_switch_off`; normal assisted prompt appears.
- [ ] **P7-14 Enable automation & routine reply.** Turn master switch ON. Send "Hi". Expected (only when confidence ≥ 85%, ≥ 25 examples, ≥ 10 shadow evals, recent acceptance ≥ 70%): WhatsApp receives a short reply ending with "(auto-reply by AHuman assistant)" on the first automated reply; notification *"Auto-reply sent …"*; `AUTOMATION_SENT`; profile *sent 1*.
  - If blocked instead: Diagnostics shows the block code (e.g. `confidence_too_low`, `few_examples`, `few_shadow_evaluations`, `recent_acceptance_low`). Expected until thresholds are met.
- [ ] **P7-15 Cooldown & daily limit.** Immediately send another routine "Hello" → Expected blocked (`cooldown`). After 10 min send routine messages up to 3 in the day → 4th blocked (`daily_limit`).
- [ ] **P7-16 High-risk never automated.** With automation seemingly active, send each: "500 rupaye bhej do", "Your OTP is 482913", "Kaha hai?", "doctor ko dawa chahiye", "emergency help me", "court notice aaya hai", "breakup ho gaya", "kal aaoge?", "did you watch the match?", "what is the price?", "click here to claim prize". Expected: none auto-sent; `AUTOMATION_BLOCKED` with category codes; normal prompt appears (with a suggestion in Limited automation fallback).
- [ ] **P7-17 Undo.** After an automated or suggestion reply, the outcome notification shows **Undo (delete sent message)** only if WhatsApp exposed a "Delete message" action at capture. Tap it. Expected: WhatsApp attempts to delete the just-sent message (depends on WhatsApp's own action; may be unavailable). If the button is not shown, mark N/A (documented limitation).
- [ ] **P7-18 Emergency stop.** With global pause ON, send "Hi" in an automation-enabled contact. Expected: nothing sent; `SKIPPED_PAUSED`; context cleared; any open prompt gone.

---

## Phase 8 — Context and personal knowledge

- [ ] **P8-1 Add a fact.** Settings → Personal knowledge → **Add a fact** → Category *Current status / location* → Value `Room` → Save. Expected: appears under *Saved facts*, "Visible to all authorised contacts", "Updated …". `PERSONAL_FACT_SAVED`.
- [ ] **P8-2 Grounded location reply.** Test Contact (Assisted mode) sends "Kaha hai?". Expected: suggestion *"Room pe hu"* with badge *Your personal knowledge*. Send it → WhatsApp receives "Room pe hu".
- [ ] **P8-3 Language variants.** In English "Where are you?" → "I'm at Room". In Devanagari "कहाँ हो?" → "Room पर हूँ".
- [ ] **P8-4 No fact → asks for input.** Delete the status fact. Send "Kaha hai?". Expected: *"AHuman doesn't know where you are right now, so it won't guess. Set your current status or write the reply yourself."* No suggestion is sent; `PERSONAL_KNOWLEDGE_NEEDS_INPUT`. (No model call.)
- [ ] **P8-5 Plan question never invented.** Send "Kal college aaega?". Without a saved status/availability, Expected: *Needs your input* — AHuman does not promise anything. Add an Availability fact `Haan kal college aaunga` scoped to this contact → send "Kal college aaega?" → the saved first-person reply is suggested verbatim (badge *Your personal knowledge*).
- [ ] **P8-6 Expiry.** Add a status fact with expiry *1 hour* (e.g. "Canteen"). Send "Kaha hai?" → suggested. Wait for expiry (or edit via device time? not recommended) — mark "Expired" appears struck-through after expiry; after expiry the question returns to Needs input.
- [ ] **P8-7 Contact visibility.** Add status `Hostel` visible only to Contact B. As Contact A send "Kaha hai?" → Needs input (or other status). As Contact B → "Hostel pe hu".
- [ ] **P8-8 Edit/delete.** Edit a fact's value → suggestion uses the new value. Delete → no longer used. `PERSONAL_FACT_DELETED`.
- [ ] **P8-9 Encrypted facts.** (ADB optional) `personal_facts.factCiphertext` does not contain "Room"/"Hostel" in plaintext.
- [ ] **P8-10 No silent collection.** Verify no Location/Microphone/Camera/Contacts permission is requested (Settings → Apps → AHuman → Permissions). Expected: none.

---

## Phase 9 — Optional WhatsApp chat export import

- [ ] **P9-1 Prepare export.** In WhatsApp open the Test Contact chat → ⋮ → More → **Export chat → Without media** → save/share the `.txt` to the phone (e.g. Files/Download).
- [ ] **P9-2 Pick file.** AHuman → contact profile → **Import WhatsApp chat export** → **Choose chat export file** → pick the `.txt` via the system file picker (no storage permission requested). Expected: *Selected: _chat.txt* and *Confirm which sender is you*.
- [ ] **P9-3 Sender confirmation.** Choose your WhatsApp display name. Expected: *Preview before learning* shows usable pairs, parsed messages, skipped system/media/sensitive/unpaired, average reply length, emoji %, languages.
- [ ] **P9-4 Associate & preview.** Choose the authorised contact under *Associate with a contact*. Buttons enabled only when pairs > 0.
- [ ] **P9-5 Learn.** Tap **Start learning from this export**. Expected: progress bar *Learning from X of Y pairs…*; **Cancel import** available; completion message *Import complete: N example(s) applied. Sensitive pairs were excluded. Raw chat text was not stored.* `CHAT_IMPORT_STARTED`, `CHAT_IMPORT_COMPLETED`. Contact profile: *imported examples* = N; languages/emoji/length updated; **Confidence unchanged** (imports do not raise confidence).
- [ ] **P9-6 Cancellation.** Start a large import and tap **Cancel import**. Expected: stops; `CHAT_IMPORT_CANCELLED`; message *Import cancelled. Nothing was learned.* (Any already-applied pairs are kept — limited to the progress shown.)
- [ ] **P9-7 Sensitive + media + system excluded.** Use an export containing `<Media omitted>`, "This message was deleted", an OTP exchange, a link. Expected: preview counts them under skipped media/system/sensitive; no learned content from them.
- [ ] **P9-8 Hindi/English/Hinglish.** Export a chat with mixed languages; preview *Detected languages* lists them; profile *Languages* reflects them.
- [ ] **P9-9 Reset learning after import.** After completion tap **Reset learning for this contact** → confirm. Expected: profile statistics cleared to 0, mode back to Manual learning; authorisation and label kept. `LEARNING_PROFILE_RESET`.
- [ ] **P9-10 Raw import not persisted.** (ADB optional) search `ahuman.db` for a unique phrase from the export → no match.
- [ ] **P9-11 No WhatsApp database access.** Verify the app has no storage/special permissions beyond notification access (Settings → Apps → AHuman → Permissions). Expected: none.

---

## Phase 10 — Complete product UI/UX

- [ ] **P10-1 Navigation.** Bottom tabs: **Home, Contacts, Review, Settings**. Every button navigates or acts (no dead buttons).
- [ ] **P10-2 Home dashboard** shows: Global pause switch; Status (Notification access, Our notifications, Listener service, WhatsApp, On-device AI runtime, AI model); Assistant activity (Active contacts, Authorised contacts, Suggestions generated, Suggestions accepted, Suggestions edited & sent, Replies forwarded, Unique incoming messages (this session), Open reply sessions); Learning overview; Tools buttons (AI model, Knowledge, Review, Diagnostics, Privacy & settings).
  - Expected: numbers change with real actions; nothing simulated.
- [ ] **P10-3 Contacts screen.** Search; authorised section with pills (Active, Paused, Learning off, Name changed); removed authorisations; Recently detected; empty states when nothing matches. Tap a contact → **Contact profile**.
- [ ] **P10-4 Contact profile.** Identity & state; name-change card; Permissions toggles (learning, pause, edit label, revoke/re-authorise); Operating mode; Learning progress (bar, confidence, examples, shadow evals, acceptance, evidence note); Learned preferences (all descriptors); Shadow evaluation metrics; Suggestion feedback; Learning tools (Import, Reset learning, Delete profile).
- [ ] **P10-5 Learning progress screen.** From Home → Progress / Settings → Learning progress: per-contact cards with confidence pill, bar, counts, first area needing learning; tap → contact.
- [ ] **P10-6 AI model screen.** Covered in Phase 5 (runtime status, cards, download states, import, generation settings, About).
- [ ] **P10-7 Review screen.** With a pending suggestion, Review tab lists the exchange card (contact, mode, language, intent, incoming message, suggestion card, status pill). Tap → Suggestion detail screen (message, suggestion, edit field, Send, Regenerate, Reject, Pause learning, Write manually, Ignore). After handling, the card disappears.
- [ ] **P10-8 Personal knowledge screen.** Facts list, Add, Quick status "Room", Edit/Delete, expiry chips, visibility chips, explanation.
- [ ] **P10-9 Privacy & security settings.** Permissions status rows + Setup/Notification access/App settings buttons; Emergency stop & automation switches; Personalisation slider + Learning progress/Knowledge/Model buttons; privacy summary; Delete local data (two options); About version 1.0.0.
- [ ] **P10-10 Diagnostics.** System health; Incoming pipeline; Reply action verification; Interactive notifications & replies; Learning, AI & privacy counters; Recent events; Danger zone Reset all local data.
- [ ] **P10-11 Dark mode & accessibility.** Toggle Android dark mode; screens readable; touch targets work; TalkBack reads labels (optional).
- [ ] **P10-12 Loading/empty/error states.** Review with nothing pending shows *"Nothing waiting right now"*; Diagnostics with no events shows *"No events yet"*; model without runtime/failed shows red banners with actionable text.

---

## Phase 11 — Performance and reliability

- [ ] **P11-1 Restart & process death.** With an open prompt, force-stop AHuman. Expected: leftover AHuman notifications are cancelled on next app open (sessions are memory-only); sending a new message after reopening produces a fresh prompt.
- [ ] **P11-2 Multiple conversations.** Two authorised contacts send messages within a minute. Expected: each gets its own prompt/suggestion with the right label; replying to one sends to that contact only; suggestions are per contact.
- [ ] **P11-3 Notification burst.** Test Contact sends 5 messages quickly. Expected: one prompt per contact (latest message), no duplicates, no crash, session for the latest message works; Diagnostics shows replacements/skips.
- [ ] **P11-4 Simultaneous generation.** Contact A and B send at nearly the same time. Expected: at most one generation runs at a time; both eventually get suggestions (second may show *Generating…* briefly); no stale cross-contact text.
- [ ] **P11-5 Duplicate reply forwarding.** Covered by P1-9; re-check for **Send suggestion** (double tap) → only one message sent; second tap `DUPLICATE_OR_STALE_REPLY_BLOCKED` or ignored.
- [ ] **P11-6 Offline.** Turn on airplane mode (model already installed). Send message; manual reply and Assisted suggestion work offline. Model download fails with `network_error` and resumes on Retry when back online.
- [ ] **P11-7 Insufficient storage.** Fill storage until < 500 MB free (or simulate by huge). Try downloading a model → Expected `insufficient_storage` error banner; no crash; partial deleted.
- [ ] **P11-8 Incomplete download.** Pause at ~50%, force-stop AHuman, reopen AI model screen. Expected: shows Paused/Continue with bytes already downloaded; **Resume** continues. Incomplete `.part` is never used by readiness test.
- [ ] **P11-9 Unsupported notification format.** If possible send from a contact where WhatsApp shows a non-replyable notification (e.g. a redacted/locked notification or a business template) → Diagnostics shows `REPLY_ACTION_UNSUPPORTED` / `IGNORED_REDACTED`; no crash.
- [ ] **P11-10 Low memory.** Open many heavy apps, then send a message. Expected: no crash; model may unload and reload; reply still possible.
- [ ] **P11-11 One UI background.** Lock the phone for 15+ minutes; send a WhatsApp message. Expected: listener still receives (or Home shows Not connected with **Reconnect listener**); if delayed, add AHuman to *Never sleeping apps* and re-test.
- [ ] **P11-12 No continuous polling / battery.** Settings → Battery → AHuman usage after idle ~1 hour: Expected low background usage (no foreground service running).
- [ ] **P11-13 Phone restart.** Reboot; open AHuman; verify settings, contacts, facts, models, learning persist and listener reconnects (see P2-2).

---

## Phase 12 — Automated results (no device action needed)

Automated runs completed on the build machine (see `TESTING.md`):

- [x] 216 unit/integration tests pass (0 failures, 0 errors).
- [x] Lint: 0 errors.
- [x] Debug and release APKs build; native JNI symbols exported; arm64-v8a.
- [x] Logging audit clean; network audit restricted to model download.
- [x] Synthetic conversations only; no private data used.

Physical tests above remain to be performed by you.

---

## Phase 13 — Final build & documentation checks

- [ ] **P13-1** Version shown in Settings → About is **1.0.0** (versionCode 3).
- [ ] **P13-2** APK installs on a clean device (uninstall first, then install).
- [ ] **P13-3** Documentation exists in the project folder: README, PROGRESS, TESTING, ARCHITECTURE, PRIVACY, MODEL_SETUP, MODEL_SELECTION, INSTALLATION, FINAL_DEVICE_TESTING.

---

## Summary sheet

| Phase | Tests | Passed | Failed | Notes |
|---|---|---|---|---|
| 0 Foundation | 2 | | | |
| 1 Notification + forwarding | 12 | | | |
| 2 Profiles & permissions | 7 | | | |
| 3 Privacy & encryption | 10 | | | |
| 4 Learning | 10 | | | |
| 5 On-device model | 13 | | | record readiness ms: ____ |
| 6 Shadow & confidence | 7 | | | |
| 7 Assisted & automation | 18 | | | |
| 8 Personal knowledge | 10 | | | |
| 9 Chat import | 11 | | | |
| 10 UI/UX | 12 | | | |
| 11 Reliability | 13 | | | |
| 12 Automated | — | ☑ | | |
| 13 Build/docs | 3 | | | |

## Cross-cutting troubleshooting

| Symptom | Check |
|---|---|
| No prompt at all | Home all green? Contact authorised? Learning mode ON? Contact not paused? Global pause OFF? Group chat? |
| `SKIPPED_*` codes | Diagnostics → Recent events → the exact code explains the gate that stopped processing. |
| Prompt appears but "No suggestion" | Model installed & active? Runtime available? Message sensitive? Personal question without fact? Check AI model → Readiness test. |
| Suggestion wrong / stale | Regenerate or Edit; ensure the newer message didn't supersede the session. |
| Assisted/Limited automation greyed out | Confidence < target, evidence weight < 20, or < 3 contexts. Keep replying manually with model installed. |
| Automation never fires | Master switch ON? Per-contact mode Limited automation? Readiness AND confidence ≥ 85% AND ≥ 25 examples AND ≥ 10 shadow evals AND recent acceptance ≥ 70%? Routine message? Cooldown/daily limit? |
| Model download problems | See `MODEL_SETUP.md` §7. |
| App crashes | Note the screen/action; (debug) `adb logcat -d | Select-String "AndroidRuntime|ahuman"`. AHuman itself logs nothing. |
| Data privacy doubt | Settings → Delete all personal data / AND models; check ADB commands in `TESTING.md`. |
