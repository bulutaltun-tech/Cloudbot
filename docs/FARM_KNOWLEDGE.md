# Farm mechanics knowledge catalog

Read-only, offline vocabulary for UI and future observation-based analysis. This is not a game implementation, action engine, visual recognition dataset, or executable gameplay workflow.

- 51 module families and 262 topic labels across 11 areas, including seasonal and newly introduced features.
- Sources: official Supercell support topics recorded in the JSON asset. The generic support index is a reference for broad categories; these are not exhaustive product records.
- Documented minimum farm-level thresholds are optional lower bounds. An unknown threshold is null. Building repair, ownership, reputation, season, inventory and other conditions can still prevent access.
- Access requires a validated observation; explicit lock and known lower levels take precedence. Seasonal features require an observed active season. Missing prerequisites remain unknown, rather than guessing.
- The application lazily reads the asset and exposes the catalog under Settings. Invalid schema or dependencies fail closed and report CB-KNOW-001.
- Topic/observation labels are original descriptive summaries. No protected artwork, screenshots, game data extraction, coordinates, gestures or automated spending.
- Next: user-supplied visual references and validated inventory/recipe observations; no claim of full per-item coverage. A device build and runtime verification are still required.
