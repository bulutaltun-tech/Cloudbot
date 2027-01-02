# Reflex-only architecture (after Build 45)

Parallel OpenCV, OCR and RF-DETR provide bounded candidate observations; the world tracker retains observations and fresh inventory, not bitmaps. GOAP chooses a learned transition, an approved ripe crop with a compatible taught picker example, or WAIT. The behavior tree executes only independently confirmed proposals. Foreground, geometry, overlay, task-scope, resource, fresh-frame and result gates remain mandatory.

- All 27 selectable tasks have a teaching workflow; non-harvest tasks need matching demonstrations of each transition. Harvest needs the three-frame teaching sequence, approved crop reference and matching tool/crop result.
- Untaught or changed scenes wait rather than guessing. A picker or result that does not match memory stops the session without repeat input.
- Old model weights/partials in the known app-private directory are removed at startup. Old performance counters migrate; visual references, harvest/behavior stores, inventory, update credentials and catalog are untouched.
- RF-DETR candidates never authorize gestures alone. Device tests are needed for scene matching, OCR, thermal behavior, timing and full task completion.

The obsolete two-image rule editor and disconnected DecisionEngine were removed. Existing visual references and taught task/harvest memories remain; the only automated task runner is the reflex runner.
