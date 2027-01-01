# CloudBot behavior memory — first increment

## Source audit
At main b63e1b9, OpenCV has a bounded worker; scene analysis starts OCR and OpenCV separately and joins their callbacks. Qwen uses a separate worker, visual reference loading another worker. Gesture dispatch and session ownership remain on Android main. Serial gesture gating is intentional. This increment does not remove those gates or assume the whole application is single-threaded.

## Teaching
In Hay Day, with automation stopped, open the wheat panel and select **Öğretme modu • Hasat**. Capture an unselected ripe wheat crop; return to the game and tap the crop; capture the open sickle picker; return to the game and drag the sickle onto the same crop; capture the completed result. Mark tight tool/crop rectangles on the frozen picker picture and explicitly confirm successful harvest. Capture only the supported game window. No motion interception, no synthetic input in teaching, no background recording. Cancel on target loss, orientation changes, closure or invalid evidence.

## Reflex
Approved crop detection remains the first step. For the picker, consult up to 16 local verified transition signatures, requiring matching geometry, whole-scene appearance, crop and tool appearance, a newly appeared distinct icon and unambiguous tool location. Apply existing task policy, review, latest frame, overlay path and accessibility gates. Compare the result with the known successful transition; fall back to Qwen if uncertain. Do not reinforce an example based solely on its own memory verification. A model-rejected matching example is retired. No new model, third-party dependencies, signing or catalog changes. This is conservative example matching, not a trained policy network or generalized imitation learning.

## Validation still required
Device test: session stop when leaving Hay Day, overlay remains recoverable, no touches in teaching, three snapshots and annotations save, restart preserves example, known-scene path bypasses Qwen when evidence matches, changed scenes fall back, failed result stops. Measure latency and memory on the target phone. Full gesture capture, broader teaching tasks, generalized GOAP, YOLO, NPU and model distillation are separate future work. Android raw touch observation is not guaranteed to be transparent: AccessibilityService.onMotionEvent documentation states requested sources are not delivered to the rest of the system.
