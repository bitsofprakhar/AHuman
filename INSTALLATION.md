# AHuman — Installation & Beginner Guide

This guide assumes you have never used ADB. Everything can be done on the phone
itself.

## 1. Install the APK

The APK is built at:

```
<project-folder>\app\build\outputs\apk\debug\app-debug.apk
```

(≈ 67 MB. A smaller unsigned release build is at
`app\build\outputs\apk\release\app-release-unsigned.apk`; it must be signed with
your own keystore before installing.)

### Option A — copy to the phone (no PC tools needed)

1. Connect the Samsung Galaxy F56 to the PC with a USB cable (file transfer
   mode) or send the APK to yourself (e.g. via a USB drive or your own cloud
   drive — AHuman itself never uploads anything).
2. Copy `app-debug.apk` to the phone's **Downloads** folder.
3. On the phone, open **My Files → Downloads → app-debug.apk → Install**.
4. Android will ask to allow **Install unknown apps** for *My Files* — turn it
   on, go back, tap **Install**. If Play Protect warns about an unknown app,
   choose **Install anyway** (this is your own build).
5. Open **AHuman**.

### Option B — ADB (optional, for developers)

Enable *Developer options → USB debugging* on the phone, connect USB, accept the
RSA prompt, then from PowerShell:

```powershell
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" install -r "<project-folder>\app\build\outputs\apk\debug\app-debug.apk"
```

You can uninstall with `adb uninstall com.ahuman.assistant`.

> **Important:** after installation you do **not** need USB debugging, Developer
> options, Android Studio, root or an accessibility service for AHuman to work.

## 2. First launch — onboarding and permissions

1. **Welcome screen** — read the privacy summary, tap **Continue to setup**.
2. **Setup screen**:
   - **Notification access** → tap **Open notification access** → find
     **AHuman notification access** → turn the switch ON → allow the warning.
     (Android grants access to all notifications; AHuman only acts on WhatsApp
     conversations you authorise.)
   - **Show notifications** → tap **Open app notification settings** → enable
     notifications (the system permission prompt also appears on first launch
     on Android 13+).
   - **WhatsApp** should show *Installed*.
   - Tap **Continue** when both permissions are green.
3. Back on **Home**, all status rows should be green except *AI model*.

## 3. Download the on-device AI model

1. Tap **Set up on-device AI model** (or **Settings → AI model**).
2. Under *Qwen2.5 0.5B Instruct (Q4_K_M)* tap **Download** (491 MB).
   - Keep Wi-Fi on. You can **Pause** and **Resume** later; **Cancel** removes
     the partial file.
   - Free storage needed: about 600 MB.
3. When it says **Installed**, tap **Use this model** (it may already be active).
4. Tap **Readiness test** — the phone will load the model and generate a short
   test reply. A green message means it works.
5. (Optional) Prefer higher quality? Download **Qwen2.5 1.5B** instead (1.12 GB,
   needs ~1.5 GB RAM) — slower but better. You can delete the 0.5B afterwards.
   **Gemma 3 1B** is a manual import: see `MODEL_SETUP.md` §3.

> No model is bundled in the APK. Without a model, manual replies and learning
> from your replies still work; only AI suggestions and shadow drafts need it.
> Personal-knowledge answers (e.g. "Kaha hai?") also work without the model.

## 4. Authorise a contact

1. Ask a friend (your test contact) to send you a normal **one-to-one WhatsApp
   message**. (Group chats are ignored.)
2. Open **AHuman → Contacts** tab.
3. Under **Recently detected** you will see the conversation (the name WhatsApp
   showed). Tap **Authorise**, confirm the label (this label is only used inside
   AHuman), tap **Authorise**.
4. The contact now appears under **Authorised**. Open the contact → turn on
   **Learning mode**. (New contacts always start with learning OFF.)
5. Leave AHuman running in the background (it does not need to be open to
   receive messages).

## 5. Enable learning and reply manually

1. When that contact sends another WhatsApp message, AHuman posts its own
   notification: *"Reply to <name>"* showing the message.
2. Tap **Reply** on the notification, type your reply exactly as you normally
   would, and send it.
3. AHuman forwards the reply through WhatsApp's own reply action and shows
   *"Reply captured — check WhatsApp"*. **Check WhatsApp to confirm delivery.**
4. Repeat with several messages — use **different kinds of messages** (greeting,
   question, plan, thanks, etc.).
5. After each reply, open **Contacts → contact → Learning progress** (or the
   **Review** tab → contact → *Review & send* → *Personalise*) to see:
   - learning examples processed,
   - learned communication preferences,
   - private draft (shadow) evaluation scores,
   - confidence % and the **areas needing more learning**.

The AI model is loaded briefly in the background for each message and unloaded
after 5 minutes of inactivity.

## 6. Test personalised suggestions

1. Once the contact's confidence reaches the **readiness target** (default
   **80%**, configurable in Settings → Personalisation), open the contact's
   profile and change the mode to **Assisted reply**.
2. On the next WhatsApp message from that contact:
   - AHuman's notification shows the message and **"Suggested reply (On-device
     AI): …"**.
   - Actions: **Send suggestion**, **Edit**, **Regenerate**, **Reply** (manual),
     **Ignore**, **Pause learning**, **Open WhatsApp**.
   - Tapping **Edit** opens the in-app Review screen with the suggestion
     pre-filled so you can change it and send.
   - Nothing is ever sent until you tap Send / Send suggestion / Send edited reply.
3. Open **Review** tab to see every pending suggestion, its status, and the
   learned language/intent.

### Why might confidence stay low at first?

Confidence is a conservative statistical lower bound over **evaluated outcomes**
only (private draft vs your reply, accepted/edited/rejected/ignored suggestions).
Receiving messages does not raise it. With the model installed, each manual
reply in Manual learning mode produces a private draft that is compared with
your reply. Roughly 20–40 real evaluated replies across several message types
are usually needed to approach 80%.

## 7. Understand confidence

| Display | Meaning |
|---|---|
| **Confidence %** | 90% Wilson lower bound on outcome quality (0–100%). Decays over time (90-day half-life) so preferences can evolve. |
| **Readiness target** | You set it (default 80%, 50–95). Both confidence ≥ target, evidence weight ≥ 20 and ≥ 3 distinct contexts are required. |
| **Learning examples** | Replies learned into the style profile. |
| **Shadow evaluations** | Times a private draft was compared with your actual reply. |
| **Suggestion acceptance** | (accepted + edited) ÷ (accepted + edited + rejected + ignored). |

Reaching the target only unlocks Assisted mode for that contact. It never
enables automation or sending on its own.

## 8. Limited automation (optional, off by default)

1. On a contact profile, choose **Limited automation** (requires readiness).
2. In **Settings → Emergency stop & automation**, turn on the **Automation
   master switch**.
3. The contact must have: stable conversation ID, confidence ≥ 85%, ≥ 25 learned
   examples, ≥ 10 shadow evaluations, recent acceptance ≥ 70%.
4. Only very short routine messages (greetings, thanks, acknowledgements, tiny
   statements) may be auto-answered. Everything else falls back to a normal
   Assisted prompt.
5. Limits: 10-minute cooldown per contact, max 3 automated replies/day,
   duplicate prevention, first automated reply includes "(auto-reply by AHuman
   assistant)" so the recipient knows.
6. **Emergency stop**: the **Global pause** switch on Home/Settings blocks
   everything instantly and clears temporary context.
7. An automated-reply notification shows **Undo (delete sent message)** when
   WhatsApp exposed its own "Delete message" action at capture time.

## 9. Personal knowledge (optional)

1. **Settings → Personal knowledge** (or Home → Knowledge).
2. **Add a fact**, e.g. Category *Current status / location*, Value `Room`.
   Optionally choose an expiry (temporary) and which contacts may use it.
3. When someone asks *"Kaha hai?"* AHuman suggests *"Room pe hu"* (Hindi/English
   variants according to your language) — marked **Your personal knowledge**
   (not AI). If you have no saved status, or it expired, AHuman asks you to
   reply yourself instead of guessing — it never invents your location.
4. Edit or delete any fact at any time. Stored encrypted.

## 10. Import a WhatsApp chat export (optional)

1. In WhatsApp: open the chat → ⋮ → **More → Export chat → Without media**.
   Save the `.txt` file on the phone.
2. AHuman → contact profile → **Import WhatsApp chat export** (or Review → import
   link from the contact screen).
3. **Choose chat export file** → pick the `.txt`.
4. Confirm **which sender is you**.
5. Check the **preview statistics** (pairs, skipped media/system/sensitive).
6. Select the contact → **Start learning from this export**. You can **Cancel**
   at any time. Raw chat text is never stored.
7. **Reset learning for this contact** removes everything learned (including
   the import).

## 11. Manage privacy and reset data

- **Settings → Privacy & security** summarises the protections.
- **Settings → Delete local data**:
  - **Delete all personal data** — contacts, learning, facts, settings,
    diagnostics, sessions (models kept).
  - **Delete all personal data AND downloaded models** — also deletes GGUF files.
- **Per contact**: contact profile → **Delete profile** or **Reset learning for
  this contact**; or Contacts → **Revoke**.
- **Global pause** is the emergency stop.
- Revoking notification access in Android Settings immediately invalidates open
  sessions and clears temporary context.

## 12. Troubleshooting

| Problem | Fix |
|---|---|
| No AHuman notification when a message arrives | Home → check *Notification access*, *Our notifications*, *Listener service*. If access is granted but listener not connected, tap **Reconnect listener**. Ensure the contact is authorised and **Learning mode** is ON and not paused. |
| Home says "Listener service — Not connected" | Tap **Reconnect listener**; toggle notification access off/on; on Samsung allow AHuman battery usage = Unrestricted (Settings → Battery → Background usage limits). |
| Diagnostics shows `SKIPPED_LEARNING_DISABLED` | Enable Learning mode for that contact. |
| Diagnostics shows `REPLY_ACTION_UNSUPPORTED` | WhatsApp's notification format changed or the reply action is missing; nothing is guessed or sent. |
| Diagnostics shows `SKIPPED_GROUP_CONVERSATION` | Group chats are intentionally ignored. |
| "No suggestion: install the on-device AI model" | Settings → AI model → download/import a model. |
| "No suggestion: generation timed out" | Increase timeout in AI model → Generation settings, reduce max tokens, or use the 0.5B model. |
| "Sensitive message — preview hidden" | Expected: OTP/bank/password/link messages are excluded from AI and learning. Reply manually in WhatsApp. |
| Suggestion is in the wrong language | Keep replying manually in your language — the profile learns the language mix; make sure the learned language shows correctly in the contact's profile. |
| "Assisted reply" cannot be chosen | Readiness not reached yet. Keep replying manually; check *Areas needing more learning*. |
| Reply says "could not be forwarded" | WhatsApp removed/changed its notification before you replied. Nothing was sent; reply in WhatsApp. |
| After phone restart nothing works | Open AHuman once — Android rebinds the listener on app open; Home should show Connected. |
| Download stuck | Pause/Resume or Retry — resumes from the same byte. Check Wi-Fi and free storage. |
| Model load failed | Re-download or re-import the GGUF; check the Readiness test message. |
| Suggestion uses wrong wording | Tap **Edit**, fix it, and send — the correction is learned. Or **Regenerate**. |
| Nothing appears in Review tab | The Review tab shows live in-memory exchanges only (≤10 min, cleared when handled). |

## 13. Uninstall / clean removal

- Android Settings → Apps → AHuman → Uninstall. This removes the database,
  encrypted facts, settings and downloaded models.
- Or `adb uninstall com.ahuman.assistant`.
