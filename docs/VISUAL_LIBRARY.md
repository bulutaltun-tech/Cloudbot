# Visual reference library

The user supplies their own already-cropped reference images through Android's document picker.
Settings > Görsel kütüphane maps each of the catalog's topics to an optional reference.
There is one local reference slot per topic; importing replaces the selected topic's previous image.
The user can explicitly select, replace or delete a reference. No game artwork is bundled.

- References are stored in private no-backup storage with a stable SHA-256 key based on the module and topic.
- Import accepts a bounded stream (8 MiB), verifies decoded dimensions (16–1024 pixels per edge, at most 256,000 pixels) and writes normalized PNG atomically. Original metadata and the document URI are not retained.
- The overlay has a manual selected-reference comparison button. A user-started valid session and the existing window capture restrictions remain required. A single selected reference is checked via OpenCV's bounded matcher, using both shape (.90) and HSV (.92) thresholds.
- A candidate is not proof of object identity; failure or no sufficiently strong match stays unavailable/unknown. No touch, drag, automated action, background polling, spending, or protected-screen bypass is added.
- No screenshots are stored by the matcher; only explicitly supplied reference images persist. Native image resources are recycled/released using existing engine ownership conventions.
- Matching has a 4 million search-pixel budget. Larger frames fail rather than silently searching a partial screen.
- This is a single-reference comparison system, not a trained detector or a multi-object recognizer. Actual recognition accuracy requires user-supplied references and a device test. No build or runtime validation yet.
