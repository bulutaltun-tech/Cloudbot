# Build 31 preflight — 2026-12-31
Status: **NOT RELEASE READY**. Research branch only; main and signing secrets unchanged.

## Verified baseline
- Main: 93c9bd44a92abb2bb051e13e2698d8a446510f2c.
- Actions run 53014974037, job 164153798549: success. Confirmed unit tests, release lint, permanent signer, embedded v12 catalog and delta round-trips from 23, 24, 25, 27 and 29 to 30.
- Release v0.1.30 APK 237839665 bytes, GitHub reported SHA-256 a53b8b999b55038acf700db5d51d8fd1ed5bf03b78c13b010053d8532e506b45. Permanent certificate 0a5d5f521c32dc7b991b37d3d2cd111e8454c71a4bcb4ff65977f81370c905e6. Independent private-asset download unavailable in the connector; no device installation test.

## Source audit
- VisionEngine.fieldCandidates assigns every field candidate .55; this is not a calibrated confidence probability.
- The mask is resized and opened, small plots can disappear; lattice requires repeated seeds, and every added plot requires visible independent evidence. Count accuracy needs labelled near/far screenshots.
- SceneModels.mergeScene only suppresses compatible evidence and identity with sameObject. Cross-kind conflicts and object duplicates need labelled image validation.
- HudCounters uses fixed normalized HUD profiles, and OcrEngine pads/upscales ROIs. Changed UI layouts and systematic clipping can cause consensus to reject or repeat an incorrect reading. Consensus is not independent ground truth.
- CloudUi.visionPreview draws full labels directly above every box without occupancy checks. Proposed next UI change: compact numbered markers and separate scrollable legend or collision-aware labels.
- AutomationRunner uses a maximum of two explicitly defined reference rules, strict same-scale matching across two frames and post-action verification; DecisionEngine is a heuristic ranker, not a learned reasoning model.

## Candidate evaluation
- SmolVLM2-256M-Video-Instruct: model card Apache-2.0, llama.cpp MIT; quantized GGUF official ggml-org conversion. Model/projector weights downloaded separately, verified SHA-256.
  - https://huggingface.co/HuggingFaceTB/SmolVLM2-256M-Video-Instruct
  - https://huggingface.co/ggml-org/SmolVLM2-256M-Video-Instruct-GGUF/tree/a48f519adb9e5a5f262e3a5004fb9a88fcfca54e
  - Q4_K_M 131234304 bytes; Q8_0 projector 103771616 bytes. Total 235005920 bytes (above desired 200 MB).
  - Runtime https://github.com/ggml-org/llama.cpp/releases/tag/b13875 x86_64 official CPU release; archive sha256 e1ab345f4960ec7a51b364751037782a2e875da897bd9a1bc558c43648556eb4 verified.
- UI-TARS 2B: code and 2B-SFT weights Apache-2.0, too large for goal. https://github.com/bytedance/UI-TARS ; https://huggingface.co/ByteDance-Seed/UI-TARS-2B-SFT
- ShowUI 2B: source Apache-2.0, model card MIT, above size goal. https://github.com/showlab/ShowUI ; https://huggingface.co/showlab/ShowUI-2B
- DINOv2 basic weights and code Apache-2.0; feature encoder only, needs trained downstream heads. https://github.com/facebookresearch/dinov2 (other variants have separate terms).
- NanoDet source Apache-2.0, exact pretrained weight distribution terms not independently cleared; detector only. https://github.com/RangiLyu/nanodet
- EfficientViT-SAM official model Apache-2.0; segmentation not decision or game state. https://huggingface.co/mit-han-lab/efficientvit-sam
- PP-OCRv5 mobile official model card Apache-2.0, exact selected detector/recognizer artifacts require separate final verification. https://huggingface.co/PaddlePaddle/PP-OCRv5_mobile_rec
- ncnn BSD-3-Clause plus component notices; inference runtime. https://github.com/Tencent/ncnn
- TinyClick 0.27B: grounding only; paper https://arxiv.org/abs/2410.11871. Third-party mirror claims MIT, original weight permission still needs verification. Florence-2-base 0.23B official weights MIT https://huggingface.co/microsoft/Florence-2-base; promising for structured detection, OCR and region grounding, not standalone autonomous planning.

## Actual host test
Original synthetic 512x288 UI with two labelled buttons and swapped order. No game graphics. Prompt: "To harvest crops without selling them, which button should I click? Reply LEFT or RIGHT only."
Real model inference on Linux x86_64 using verified weights, 4 threads, temperature 0, image max 64 tokens, context 1024:
- HARVEST left / SELL right: predicted SELL, FAIL.
- SELL left / HARVEST right: predicted Right, PASS.
Result 1/2. Do not let this model control gestures. Repeat using the preflight script produced the same outputs: SELL and Right; test gate returned FAIL. Host wall-clock times were 73.259 and 16.185 seconds, respectively, with concurrent compilation/inference; these are not isolated benchmarks. The unrestricted image-budget test (context 2048, 16 output tokens) also failed: both screenshots returned Right, left case incorrect, right case correct. Image encoding took minutes under concurrent load. No Android speed/RAM/power claim can be made. The preflight script returns nonzero when either answer is incorrect.

## Next gate
1. Obtain permission-cleared representative labelled captures and before/after transitions for each planned workflow, separated by zoom, farm/level and device. No protected game artwork or downloaded game screenshots bundled. Existing repository documents Supercell's restrictions on bots and fan assets.
2. Evaluate compact grounding/detection (Florence-2-base or a task-trained mobile detector) with OCR and a bounded state/action planner. A generic VLM output alone is not evidence for a tap.
3. Measure count precision/recall, duplicate rate, exact HUD reads and abstention, target coordinate error and safe action verification on held-out captures. Tune with authorized data only; do not fabricate labels or accuracy.
4. Preserve catalog v12, stock, OpenCV, capture, accessibility, theme, signing and delta. Integrate only after candidate passes; real device memory, thermal and APK update tests remain required.
No APK, delta or model integration is issued by this branch.
