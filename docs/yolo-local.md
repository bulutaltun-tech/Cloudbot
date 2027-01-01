# CloudBot local YOLO detector

The private APK includes the user's verified ONNX model, not training images. The model is enabled by default on first use; existing user disable preferences are preserved. A private app-storage copy is created on the inference worker, verified by size and SHA-256 before opening. The optional existing importer checks the same immutable hash. Gradle verifies the embedded asset before packaging.

- Source: YOLO11n, Ultralytics 8.3.253, 717 classes, 640x640.
- Source best.pt: SHA-256 628ca10d79734ac2ebcdbb432e1d0ddcc6bd65708da42e415dfa823308de333d.
- best.pt and epoch55.pt identical, zero-based epoch 55 (56 completed); last.pt zero-based 56.
- Best recorded precision .54969, recall .24146, mAP50 .29293, mAP50-95 .23669.
- ONNX FP32 opset 17, 11599339 bytes, SHA-256 2a7b96d95f0a53ab4fd667293c747eb5c376f130de424a004505d7f4982e40bc.
- Host-side equivalence: six inputs, max bbox absolute difference under .004 pixels and max score absolute difference under .000005. Additional unfused PyTorch comparison and NMS comparison on five training-montage crops: all six retained detections matched.
- This is not an independent validation dataset or an Android benchmark.

The local model metadata declares AGPL-3.0. Ultralytics' published licensing guidance and the training-data licenses must be considered before distributing a combined application or weights. Dataset license records were not available during inspection. At the owner's explicit request, the verified model is included in the private repository and private APK for personal use only. No repository visibility or project license is changed. Do not make the repository or APK public or redistribute the weights until the relevant licenses and obligations are resolved.

Inference runs on a dedicated bounded worker, in parallel with existing OpenCV/OCR, with an optional NNAPI attempt and CPU fallback. NNAPI can partition to CPU and availability does not prove NPU execution. The existing frame token and gesture validation are preserved; YOLO detections are candidates only. Catalog-resolved candidates can corroborate and prioritize already-approved ripe-crop references, never authorize a tap or drag by themselves. Unmapped classes are counted but not treated as catalog items. The existing teaching mode and behavioral memory remain in place; unknown scenes wait for teaching. Device latency, thermal stability, and accelerator use must be tested on the actual phone.
