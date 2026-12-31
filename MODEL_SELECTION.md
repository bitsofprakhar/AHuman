# AHuman — Model & Runtime Selection

This document records the evaluation behind Phase 5 and the final choice.

## Requirements

- Samsung Galaxy F56 (Exynos 1380: 4× Cortex-A78 2.4 GHz + 4× Cortex-A55
  2.0 GHz, ARMv8.2-A, dot-product, FP16; 8 GB RAM class device, arm64 only).
- English, Hindi (Devanagari) and Hinglish capability.
- Fully local inference, no paid API, no cloud, redistributable licence.
- Small download, modest RAM, acceptable latency, low battery use.
- Android runtime compatible without Play Services.

## Runtime comparison

| Runtime | Android support | GGUF / quantisation | Licence | Verdict |
|---|---|---|---|---|
| **llama.cpp** (CPU, static library via NDK) | Native C/C++, builds for arm64 with NDK 27 + CMake | GGUF Q2–Q8, K-quants, imatrix | MIT | **Selected** — no extra runtime APK bloat, broad model support, CPU NEON/dotprod/fp16 tuning, cancellation API, no network, fully offline |
| ONNX Runtime Android + ONNX GenAI | Java AAR, larger dependency | ONNX (+ separate GenAI builder) | MIT | Viable, but needs ONNX-format weights and an extra runtime dependency; less direct GGUF support |
| MediaPipe LLM Inference (tasks-genai) | Java AAR, `.task` model bundles | Own bundle format | Apache-2.0 | Viable but model distribution is tied to Google-provided bundles; Hindi/Hinglish options limited |
| ML Kit GenAI (Gemini Nano) | Only on selected Pixel/Samsung devices via AICore | N/A | Proprietary | Not available on Galaxy F56 / Exynos; rejected |
| Cloud APIs (OpenAI, Gemini, etc.) | N/A | N/A | Paid | Prohibited by requirements |
| Per-contact fine-tuning | N/A | — | — | Rejected: expensive, unnecessary, privacy-risky |

### Why llama.cpp

- A single self-contained `libahuman_llm.so` (~6.2 MB compressed in the APK)
  contains the whole runtime; no external app or Play Services dependency.
- GGUF is the de-facto distribution format for open small models, so users can
  also import models from other publishers without conversion.
- We pinned **v1.2.0** (released 2026-12-16), trimmed the source tree to the
  CPU backend (`ggml/src/ggml-cpu` only), and disabled tools/examples/tests.
- Bag of features used: `llama_model_load_from_file`,
  `llama_init_from_model`, `llama_chat_apply_template` (the model's own chat
  template, ChatML fallback), `llama_tokenize`/`llama_token_to_piece`,
  `llama_batch_ext_*` + `llama_process` (new batch API),
  `llama_sampler_chain_init` with penalties + top-k + top-p + temperature +
  dist, `llama_vocab_is_eog`, `llama_set_abort_callback` (cooperative cancel),
  `llama_memory_clear`.
- Logging silenced with `llama_log_set`, so no prompt or model text can reach
  logcat.
- Built with `-DANDROID_STL=c++_shared`, `-O3`, ABI filter `arm64-v8a`,
  `GGML_CPU_ARM_ARCH=armv8.2-a+dotprod+fp16`.

## Model comparison (GGUF, Q4_K_M unless stated)

| Model | Quantised size | Licence | Languages | RAM (approx.) | Notes |
|---|---|---|---|---|---|
| **Qwen2.5 0.5B Instruct** | 491 MB (Q4_K_M) | Apache-2.0 | English, Chinese, multilingual incl. Hindi; handles romanised Hinglish | ~750 MB | **Selected default** — fastest on phone CPU, lowest battery, directly downloadable |
| Qwen2.5 1.5B Instruct | 1.12 GB | Apache-2.0 | Stronger multilingual/instruction following | ~1.5 GB | Offered optionally — better quality, slower |
| Gemma 3 1B IT (QAT Q4_0) | ~0.7 GB | Gemma Terms of Use (requires acceptance) | 140+ languages incl. Hindi | ~1.1 GB | Manual import only |
| Llama 3.2 1B Instruct | ~0.8 GB | Llama 3.2 Community Licence | English-centric, limited Hindi | ~1.2 GB | Importable manually; less suitable for Hindi |
| SmolLM2 360M / 1.7B | ~0.25 / 1.0 GB | Apache-2.0 | Mainly English | ~0.5 / 1.4 GB | Importable; weaker Hindi |
| Phi-3.5-mini | ~2.2 GB | MIT | Multilingual | ~2.5 GB | Too large/slow for phone default |

### Selected: Qwen2.5 0.5B Instruct Q4_K_M

- **Licence**: Apache-2.0 (Qwen team, Alibaba Cloud) — redistribution and
  download without a licence gate.
- **Size**: 491,400,032 bytes, SHA-256 pinned in `ModelCatalog`.
- **Download source**: `https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf`
  (official upstream repository).
- **Capability**: instruction-tuned chat model with the Qwen2.5 multilingual
  tokenizer (151k vocab), which gives reasonable Devanagari and romanised Hindi
  output for short WhatsApp-style replies. Its chat template is ChatML and is
  read from the GGUF metadata by `llama_chat_apply_template`.
- **Device fit**: Q4_K_M is 4-bit k-quantised; weights ~0.5 GB + KV cache for
  2048-token context (small for Qwen2.5: 24 layers, 2 KV heads of 64 dims → a
  few tens of MB) + llama.cpp compute buffers. Estimated resident memory
  ~750 MB, which fits comfortably on a Galaxy F56 alongside WhatsApp.
- **Speed expectation**: on Cortex-A78/A55 cores with dot-product and FP16 SIMD
  kernels, a 0.5B Q4 model typically generates several tokens per second; a
  60–80 token reply is expected to take a few seconds. **This is an estimate —
  real latency and battery use must be measured on the physical device**
  (`FINAL_DEVICE_TESTING.md`, TEST P5-7).

### Why not 1.5B as default

1.5B Q4_K_M is ~2.3× larger (1.12 GB download, ~1.5 GB RAM while loaded) and
~3× slower on CPU, with more heat and battery use. It is offered as an option
for users who prefer quality and accept the cost.

## Bundle size

No GGUF is bundled in the APK. The debug APK is ≈67 MB and the release APK
≈51 MB, dominated by the llama.cpp native library (6.2 MB compressed), Compose,
Room and AndroidX.

## Personalisation architecture (no per-contact models)

- One shared model weights file for every contact.
- Per-contact personalisation = a bounded encrypted statistics profile
  (`LearningProfile`) rendered into the system prompt by `PromptBuilder`:
  language, length, tone/formality, emoji rate and favourites, capitalisation,
  punctuation habits, greetings, acknowledgements, sign-offs, laughter, common
  phrases/words, and a context-dependent intent style.
- Personal facts (user-saved) are added as grounding context; grounded personal
  questions ("Kaha hai?") are answered deterministically without the model and
  ask the user when no fact exists.
- This is lightweight, on-device and privacy-preserving: no fine-tuning, no
  adapters, no gradient steps on the phone.
