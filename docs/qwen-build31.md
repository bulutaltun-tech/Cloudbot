# Build 31 — Qwen3-VL local visual pilot

This is a read-only, manually invoked visual inference integration, not autonomous execution. No chat UI, server, voice, or new accessibility gestures. Existing catalog, screen capture, OpenCV/OCR, stock, signing and updater remain unchanged. Settings > Görsel yapay zekâ > download model > coordinate self-test or select an image. Scene/decision, OCR and visible-result review are fixed prompts; the visible-result review is not a before/after transaction verifier. The app does not yet fuse the existing vision, catalog and inventory engine with Qwen or issue actions from model output.

## Pinned sources and integrity
- https://huggingface.co/Qwen/Qwen3-VL-2B-Instruct-GGUF/tree/52d6c8ffea26cc873ac5ad116f8631268d7eb503 (Apache-2.0 model metadata)
- Qwen3VL-2B-Instruct-Q4_K_M.gguf: 1107409952 bytes, SHA256 089d75c52f4b7ffc56ba998ffc50aae89fcafc755f9e7208aacca281dca6c2ae
- mmproj-Qwen3VL-2B-Instruct-Q8_0.gguf: 445053216 bytes, SHA256 f9a68fabba69c3b81e153367b2c7521030b0fa8bb0de400c9599c8e6725f9c82
- https://github.com/ggml-org/llama.cpp/releases/tag/b13875 (MIT); generic Android ARM64 CPU archive SHA256 97b6b3a627514c4d4c10fa4c31c2b1c4d7ae527f659fa332e12cc063f892176e. Runtime license included in assets. Archive and weights verified against pinned SHA256. Total model storage 1552463168 bytes, external to APK.

## Actual host validation
Linux x86_64, CPU-only llama.cpp b13875, four threads, 2048 context, max image tokens 768, temperature 0, max 80 output tokens. Five synthetic 512x288 images (blue square in varying positions; 25px center threshold): 5/5, error range 12.05–15.67px. OCR four synthetic counters exactly correct; button relocation decisions both correct. All 8 cases passed; 7.69–12.92s wall time including process startup, peak RSS 2488.3 MiB observed via /proc. Raw outputs in qwen-build31-results.json. These are synthetic host tests, not Hay Day/device tests. Model APK prompt variants and 160 output-token cap are not independently benchmarked.

Android archive inspected: AArch64 ELF64 PIE, Android API 28, 16KiB load alignment. Runtime prepared successfully on host; no Android execution/phone RAM, speed, heat, Vulkan or actual game verification measured. CPU-only, single worker, 4 threads, memory/thermal safeguards, on-demand only, 180s timeout. Model weights are integrity checked before inference. No paid-currency or autonomous action is dispatched. Actual device validation is required before enabling autonomous execution.
