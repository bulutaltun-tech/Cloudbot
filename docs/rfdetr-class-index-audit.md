# RF-DETR v2 class index correction
The weights and ONNX asset are unchanged. The original export-equivalence test compared numerical tensors but did not validate the semantic class index against labeled data.

On 17 held-out Roboflow v2 test images (COCO image IDs 47, 101, 154, 156, 167, 206, 361, 0, 1, 2, 20, 40, 100, 180, 250, 320, 381), run the existing embedded ONNX on resized 384×384 RGB images with ImageNet normalization. Take each prediction with sigmoid score >= 0.55, find the annotated box of maximum IoU and keep matches with IoU >= 0.5. This is a class-index audit, not an accuracy or recall claim.

| Tested hypothesis | Matching category IDs out of 238 spatial matches |
|---|---:|
| Raw logit index equals COCO category ID | 238 |
| Raw logit index + 1 equals COCO category ID | 0 |
| Raw logit index - 1 equals COCO category ID | 0 |

Examples: raw 32 = barn, 293 = empty tile, 294 = selected empty tile, 297 = harvest picker, 298 = seed picker, 366 = harvest tool, 684 = wheat. External dense IDs are one less. The previous decoder incorrectly included raw 0 and excluded raw 712. Corrected decoder skips raw 0 and maps each raw index 1..712 to dense index 0..711.

The supplied original inference JSON uses dense IDs. This explains why relying on those IDs alone did not identify the shift. The 17-image test confirms the layout of the checkpoint's raw logits, not real-device task completion.
