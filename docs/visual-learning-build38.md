# User-reviewed local visual learning

The automation runner requests review for a bounded harvest target (including
the crop destination of a harvest drag), or another TAP target with an
explicitly resolved catalog identity. It does not pretend that a recipe
product is necessarily the machine being tapped. Unresolved targets continue
through the original gates. Oversized/unusable crops cannot become examples.

Review freezes one screenshot and invalidates the old runner generation.
The overlay draws the marked selection and magnified crop from the same
bitmap; correction is performed on that frozen image, not the live game.
The overlay refuses gesture paths while visible. A positive, corrected or
negative choice is an explicit save decision; closing the review saves
nothing. The previous plan is discarded and a new scene is captured after
saving. Approval never substitutes for original geometry, wheat evidence,
sickle, freshness, resource or result-verification checks.

Examples contain a bounded crop, identity, state, polarity and exact pixel
SHA-256. Files remain in existing private no-backup reference storage; metadata
in private preferences. Multiple crops per label are supported (512 example
limit). Duplicate exact pixel/label/state/polarity records are not added.
An explicit correction supersedes conflicting positive labels for identical
pixels. The existing OpenCV reference size and multiscale scan bounds still
apply. Recent learned examples are prioritized, older files rotate through
the existing four-reference page. Strong local matches or exact same crop
pixels suppress a duplicate review; a negative or conflicting learned identity
rejects the proposed target rather than granting action permissions. No model
weight changes or external game art downloads. No claim of 100% recognition.

The four-reference scan limit remains for performance; a larger library may
not be searched in a given frame, so a repeated review is possible.
The initial feature supports catalog-resolved TAPs and harvest destinations,
not every unresolved UI target or arbitrary drag. The review labels include
three local non-actionable decoration/terrain examples to distinguish flowers
and grass. A full decoration inventory is not included.

Tests: VisualLearningTest checks normalized crop mapping, invalid geometry,
confidence/state/location, exact-match dedup evidence, negative precedence
and conflict handling. Android overlay interaction, actual save/restart,
real-device OpenCV matching and touchscreen action must be tested on device.
