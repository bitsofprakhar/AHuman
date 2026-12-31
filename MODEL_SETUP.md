# AHuman — On-Device AI Model Setup

AHuman uses **one shared on-device Small Language Model** for all contacts.
Personalisation comes from each contact's encrypted preference profile (in the
prompt), not from per-contact models or fine-tuning.

The runtime is **llama.cpp v1.2.0** (MIT) compiled into the APK
(`lib/arm64-v8a/libahuman_llm.so`, CPU only). Models are **GGUF** files.

## 1. Which model should I install?

| Model | Size | ~RAM while loaded | Licence | How to get it |
|---|---|---|---|---|
| **Qwen2.5 0.5B Instruct Q4_K_M** (recommended) | 491,400,032 bytes (≈469 MiB) | ~750 MB | Apache-2.0 | Download button in AHuman |
| Qwen2.5 1.5B Instruct Q4_K_M | 1,117,320,736 bytes (≈1.04 GiB) | ~1.5 GB | Apache-2.0 | Download button in AHuman |
| Gemma 3 1B IT (QAT Q4_0 GGUF) | depends on file | ~1.1 GB | Gemma Terms of Use | You download from the official page and **import** the GGUF |

### Why Qwen2.5 0.5B is the default

- Apache-2.0 → can be redistributed and downloaded directly without a licence gate.
- Multilingual training data covers English, Hindi (Devanagari) and romanised
  Hindi (Hinglish), which is the target conversation mix.
- 0.5B Q4_K_M is small enough to fit alongside Android and WhatsApp in the
  Galaxy F56's RAM and to keep CPU inference responsive on the Exynos 1380
  (ARMv8.2-A, dot-product and FP16 extensions; the runtime is compiled with
  `-march=armv8.2-a+dotprod+fp16`).
- Smaller = lower battery use, faster replies, less risk of thermal throttling.

The 1.5B model gives better instruction following and Hinglish quality if you
can spare the RAM and are happy with slower generation. You can switch models
at any time from **Settings → AI model**.

### Why Gemma is manual import only

Google's Gemma Terms of Use require the user to accept the licence on Hugging
Face before download. AHuman does not accept licences for you and does not
mirror the file. Open the official page from the AI model screen, accept the
terms, download a **Q4 GGUF** (e.g. `gemma-3-1b-it-qat-q4_0.gguf`), then use
**Import GGUF** — the file stays on your phone.

## 2. Downloading the recommended model

1. Make sure the phone has **≥ 600 MB free** (the 0.5B model needs ~491 MB plus
   ~64 MB safety margin; the 1.5B needs ~1.2 GB).
2. Open **AHuman → Settings → AI model**.
3. Under *Recommended models* tap **Download** next to Qwen2.5 0.5B.
4. Progress shows bytes downloaded, percent and speed. You can **Pause**
   (keeps a `.part` file), **Resume** (continues with an HTTP Range request),
   **Cancel** (deletes the partial file) or **Retry**.
5. When the download finishes, AHuman verifies the **SHA-256** against the pinned
   hash:
   - Qwen2.5 0.5B Q4_K_M: `74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db`
   - Qwen2.5 1.5B Q4_K_M: `6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e`
   If it does not match, the file is deleted and the download must be retried.
6. The model shows **Installed / Active**.
7. Tap **Readiness test**. AHuman loads the model and generates a short reply
   to a synthetic message ("Namaste! Kaise ho?"). Success shows the elapsed ms.

## 3. Importing a GGUF manually (Gemma or any other llama.cpp model)

1. On the official page (for Gemma 3: `https://huggingface.co/google/gemma-3-1b-it-qat-q4_0-gguf`),
   accept the licence and download a **Q4_K quantised GGUF** file to the phone.
2. AHuman → **Settings → AI model → Import GGUF**.
3. Pick the file with Android's system file picker.
4. AHuman streams it into private storage, checks the `GGUF` magic bytes and
   records its SHA-256. On success it becomes the active model.
5. **Verify integrity** re-hashes the stored file at any time; **Delete**
   removes it.

Imported models are not restricted to the catalogue: any llama.cpp-compatible
GGUF chat model works (Qwen2.5, Llama 3.2 1B/3B, Phi, SmolLM2, etc.). Keep the
model small (≈0.5–1.5 GB) for a phone.

## 4. Where models are stored

`/data/data/com.ahuman.assistant/files/models/`

- `qwen2.5-0.5b-instruct-q4_k_m.gguf`, `qwen2.5-1.5b-instruct-q4_k_m.gguf`
- `custom_<id>.gguf` for imported models
- `manifest.json` — imported model metadata only (name, size, hash)
- `*.gguf.part` — incomplete downloads, never loaded

`Settings → Delete local data → "…AND downloaded models"` removes them.
Models are not bundled in the APK (keeps the APK ~67 MB debug / ~51 MB release).

## 5. Generation settings (AI model screen)

| Setting | Default | Range | Effect |
|---|---|---|---|
| Max reply tokens | 80 | 16–200 | Shorter = faster, less battery |
| Temperature | 0.70 | 0.00–1.20 | Lower = more predictable, higher = more varied |
| Timeout | 20 s | 5–60 s | A generation that exceeds this is cancelled |
| Unload after inactivity | 5 min | 1–30 min | Frees RAM when idle |

## 6. Runtime behaviour

- **Single-flight**: at most one generation at a time. A newer request cancels
  the older one and the stale result is discarded (generation id check).
- **Loads on demand**: the model is only loaded when a suggestion/draft is
  needed (or for the readiness test).
- **Unloads**: after the idle timeout, on **Unload now**, on low memory
  (`onTrimMemory`), on global pause/reset, and on app exit.
- **CPU only** (no GPU backend is compiled). Threads = `min(cores-1, 4)`.
- **Cooperative cancellation**: `llama_set_abort_callback` stops decoding when
  the user regenerates, pauses, or the session is superseded.

## 7. Troubleshooting

| Symptom | Cause / fix |
|---|---|
| "Native runtime unavailable" | The APK is arm64-v8a only; the device must be 64-bit ARM (Galaxy F56 is). Reinstall the arm64 APK. |
| Download fails (`network_error`) | Check connection; tap **Retry** — it resumes. |
| `checksum_mismatch` | File corrupted/modified — file was deleted; download again. |
| `insufficient_storage` | Free ≥ 600 MB (0.5B) / ≥ 1.2 GB (1.5B). |
| Readiness test fails: "could not be loaded" | File corrupt or not a supported gguf; re-download or re-import. |
| Very slow replies | Use 0.5B Q4_K_M; reduce max tokens; close other apps; phone may be thermal-throttling. |
| Suggestions say "No suggestion: model not installed" | Download or import a model, then select **Use this model**. |
| Model unloaded quickly | Idle unload default is 5 min — it reloads automatically on the next message. |
| Readiness test passes but replies look weak | Small models need the learned style profile; keep replying manually so the prompt gets better descriptors. The model never invents your location/plans (see Personal knowledge). |
