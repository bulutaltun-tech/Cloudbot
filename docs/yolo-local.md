# CloudBot local YOLO detector

The APK contains the runtime and detector code, not trained weights or training images.
The user selects their own verified ONNX file in Settings > Görsel yapay zekâ.
The importer checks exact size and SHA-256; model files stay in private app storage.

- Source: YOLO11n, Ultralytics 8.3.253, 717 classes, 640x640.
- Source best.pt: SHA-256 628ca10d79734ac2ebcdbb432e1d0ddcc6bd65708da42e415dfa823308de333d.
- best.pt and epoch55.pt identical, zero-based epoch 55 (56 completed); last.pt zero-based 56.
- Best recorded precision .54969, recall .24146, mAP50 .29293, mAP50-95 .23669.
- ONNX FP32 opset 17, 11599339 bytes, SHA-256 2a7b96d95f0a53ab4fd667293c747eb5c376f130de424a004505d7f4982e40bc.
- Host-side equivalence: six inputs, max bbox absolute difference under .004 pixels and max score absolute difference under .000005. Additional unfused PyTorch comparison and NMS comparison on five training-montage crops: all six retained detections matched.
- This is not an independent validation dataset or an Android benchmark.

The local model metadata declares AGPL-3.0. Ultralytics' published licensing guidance and the training-data licenses must be considered before distributing a combined application or weights. Dataset license records were not available during inspection. No repository visibility or project license is changed, and no model weights are committed or distributed with the APK.

Inference runs on a dedicated bounded worker, in parallel with existing OpenCV/OCR, with an optional NNAPI attempt and CPU fallback. NNAPI can partition to CPU and availability does not prove NPU execution. The existing frame token and gesture validation are preserved; YOLO detections are candidates only. Catalog-resolved candidates can corroborate and prioritize already-approved ripe-crop references, never authorize a tap or drag by themselves. Unmapped classes are counted but not treated as catalog items. The existing teaching mode, behavioral memory and Qwen fallback remain in place. Device latency, thermal stability, and accelerator use must be tested on the actual phone.
