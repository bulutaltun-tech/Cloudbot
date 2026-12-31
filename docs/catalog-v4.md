# Catalog v4 / Build 17 — source coverage (31 December 2026)

The immutable knowledge asset is separate from the writable inventory. Existing
item identifiers, visual reference IDs, machines, dependency and acquisition
edges, calibration patterns and the previous catalog snapshots are preserved.

Sources (human-readable factual observations, no wiki images or article prose):
- [Hay Day Wiki, Goods List](https://hayday.fandom.com/wiki/Goods_List),
  [Products](https://hayday.fandom.com/wiki/Products),
  [Production Buildings List](https://hayday.fandom.com/wiki/Production_Buildings_List).
- [Crops](https://hayday.fandom.com/wiki/Crops),
  [Animals](https://hayday.fandom.com/wiki/Animals),
  [Supplies](https://hayday.fandom.com/wiki/Supplies),
  [Fish](https://hayday.fandom.com/wiki/Fish),
  [Fishing Lake](https://hayday.fandom.com/wiki/Fishing_Lake),
  [Town](https://hayday.fandom.com/wiki/Town),
  [Town Visitors](https://hayday.fandom.com/wiki/Town_Visitors),
  [Service Buildings](https://hayday.fandom.com/wiki/Service_Buildings),
  [Events](https://hayday.fandom.com/wiki/Events).
- [Japanese community Wiki product prices](https://w.atwiki.jp/hayday_wiki/pages/70.html)
  and [raw goods and supplies prices](https://w.atwiki.jp/hayday_wiki/pages/238.html).
  322 production rows matched uniquely by machine ID, level, normal time, XP
  and a one-coin tolerance on the single-unit price. This is a numeric
  cross-match, not an independent individual page audit. Raw goods matched
  by item identity. Ten-unit prices are not extrapolated from rounded prices.
- Individual Fandom item and service-building sources are stored in the SQLite
  source table, with conflict records for corrections. Original wiki
  contributions are attributed via links; no expressive descriptions, source
  code, artwork, audio, or game assets are copied. Hay Day belongs to Supercell.
  Community values may be incomplete or change after updates.

Coverage against captured source lists: 55 machine types, 61 instances,
350 complete recipe entries, 977 ingredient links, 54 acquisition links,
424 goods plus 23 supplies. 447/447 goods/supplies have a ten-unit price/status
(0 means not sellable); 350/350 manufactured entries have mastery time.
There are 7 dependency placeholders outside source goods, not counted.
177/350 manufactured entries have stored batch output; 173 remain NULL.
17 batch quantities have new explicit per-field source attribution; retained
historical quantities are not newly verified. 40/40 field crops yield 2 per seed.
Wheat bundles and meat buckets have one inventory unit and three feed servings.
Individual-page XP corrections: winter stew, breakfast bowl, mocha milkshake.
Animals list: 12 farm, 67 pets, 58 sanctuary. Fish list: 43, including six
event-only; spot preferences are community observations and not guarantees.
Town: seven service buildings with individual base prices, build and service
times, reputation rewards and upgrade material types; ten visitor types.
20 selected event types are static references, not a full historical or live
schedule. Individual pet prices, feed and XP, tree harvest quantities,
all event subtypes, fishing expansion costs, town upgrade cost tiers and
173 batch yields still need independent verification. Do not claim 100%
coverage of the entire game or physical-device testing.

Offline verification: scripts/build_catalog_v4.py --check, prior checks,
theme gate, delta unit tests. Android CI checks the embedded database digest,
permanent certificate, tests, lint, signed APK, delta reconstruction and
release publishing. No changes to runtime automation logic.
