# Offline farm catalog v2 — Build 15

Reviewed 2026-12-31. Community reference facts, not an official game export.
Catalog: 50 machine types, 40 crops, 168 manufactured products with researched
direct ingredient lists, 36 raw/ingredient-only records, 427 links, 210 product
price references and 49 first-machine costs. Recipe-bearing products span 24
machine families. The missing machines' recipes, remaining raw material details,
town/reputation-only recipes, seasonal features, and region/balance differences
are not treated as known. This is an expansion, not exhaustive coverage.
The 2026 May lamb, June döner stand and October mussel additions are explicitly sourced.
The new January 2027 experimental feature is not included as live verified data.

Normal (not mastered or accelerated) times are in minutes. Price10 is the reported
maximum roadside-shop total for ten units, not a guaranteed realized price. Build
cost is the first machine instance, not later instances. Pasta maker cost is null
because the consulted community sources disagree. Raw ingredients may lack
price/time/level. Batch output is recorded separately from input quantities;
lamb feed batch output is unknown rather than guessed. English fallback names
are not official Turkish localization.

Source URLs are stored alongside the records in SQLite and in the independently
keyed seed facts. Sources are publicly reported factual values; no artwork, game
assets, proprietary code, screenshots or descriptive source prose is copied.
Sources include the older community tables and item-specific pages, plus 2026
update pages 1921, 1946, 1947. Official mechanics overview:
https://support.supercell.com/hay-day/en/articles/products.html

## Upgrade behavior
- v1 remains immutable as compatibility baseline; v2 uses a distinct asset and
  installed filename, checksum verification, atomic staging, read-only access
  and user_version=2. Old product/machine IDs (including previously raw honey
  and salsa) and recipe edge quantities survive; user visual reference keys
  continue to match. The existing v1 asset and copied v1 DB are not destructively
  changed. No user inventory existed in v1.
- Manual inventory uses a separate version-1 SQLiteOpenHelper database. It
  survives catalog upgrades; future unknown schema changes fail closed rather
  than dropping stock. Zero differs from no observation; direct recipe assessment
  treats observations older than five minutes or in the future as unknown.
  This is not confirmed game inventory or authorization to act.
- Settings > knowledge catalog > item > Stok adedini güncelle. Manual entries are
  stored locally and may be forgotten. Direct ingredients get advisory status;
  transitive dependency IDs are counted, not expanded into an automatic plan.

## Tests and regeneration
`python3 scripts/build_farm_catalog.py --check` checks integrity, foreign keys,
exact seed facts, acyclic recipe graph, old ID/edge compatibility and original
diagnostic fixtures. Generate with the script without --check, update SHA256 in
FarmCatalog.kt, and ensure CI verifies v2 asset bytes inside the APK.
The theme, signing, updater, seven motors and two original geometric calibration
fixtures remain intact. No automatic actions are generated from new inventory or
price data. Android runtime migration, DB UI and actual stock accuracy require
device verification.
