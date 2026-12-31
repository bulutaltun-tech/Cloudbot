# Catalog v3 coverage audit (2026-12-31)

## Sources and scope
The fan-run Hay Day Wiki [Products](https://hayday.fandom.com/wiki/Products) explicitly lists 355 permanent products as of October 2026. The 350 names in that list present in [Goods List](https://hayday.fandom.com/wiki/Goods_List) were matched by case-insensitive names. Exactly five were missing from Goods List: [Steamed Mussels](https://hayday.fandom.com/wiki/Steamed_Mussels), [Grilled Mussels](https://hayday.fandom.com/wiki/Grilled_Mussels), [Mussel Chowder](https://hayday.fandom.com/wiki/Mussel_Chowder), [Mussel Nigiri](https://hayday.fandom.com/wiki/Mussel_Nigiri), [Mussel Linguine](https://hayday.fandom.com/wiki/Mussel_Linguine). Their individual pages and [Mussel Meat](https://hayday.fandom.com/wiki/Mussel_Meat) supply additional facts. The 418 Goods List rows were normalized to IDs, numeric values, durations in minutes and quantities. Independent browser-derived FNV-1a row-stream checksum d75e0b8b matches the seed. The [Production Buildings List](https://hayday.fandom.com/wiki/Production_Buildings_List) has 55 facility families; the normalized first-instance rows match c1f3e66a. Repeated feed/sugar mills and smelters are stored separately (61 total instances). Temporary buildings and time-limited products are explicitly outside the permanent Products list; no claim is made about them.

| Metric | v2 | v3 |
|---|---:|---:|
| Production facility families | 50 | 55 |
| Product/material rows | 244 | 431 |
| Source Goods List and supplements | — | 424 |
| Permanent Products index coverage | — | 355/355 |
| Manufactured products incl. lure/net | 168 | 350 |
| Recipe ingredient links | 427 | 977 |
| Acquisition option/requirement links | — | 54 |
| Unit price / XP / normal duration / level rows | — | 424 |
| Exact ten-item prices retained or supplied (incl. zero/non-sale) | 210 | 218 |

355 includes 350 manufactured goods and five ores. The 431 total includes seven referenced resources outside Goods List: diamond, four vouchers, lobster and duck. The 424 factual rows have a unit maximum price (zero for non-sale goods), XP or XP interval, normal duration (zero for instantaneous collection), level and origin. No inferred ten-item price is generated from rounded unit prices. 206 Goods List/supplement rows lack an independently sourced ten-item amount. 183 manufactured rows do not have a confirmed output batch size in the retained sources. The Lure Workbench source lists price, construction time, XP and size as N/A. No claim of comprehensive seasonal products, supplies, event recipes, building upgrades, or mastered durations. Raw acquisition (seed self-edges, animal feeding, fishing alternatives) is deliberately separate from manufactured dependency DAG. Generic lobster/duck and vouchers are resource references, not verified standalone goods with prices or XP. Source values are factual community reports, not official game API data.

## Migration and conflicts
v1/v2 assets and prior IDs retained. v3 is separately checksummed and installed read-only. Inventory database/storage is unchanged; old stock and visual IDs remain addressable. The table catalog_discrepancy captures previous values that differ from the Wiki: unlock levels for bakery/feed mill and bread/chicken feed, broccoli duration, bean dip price disagreement, five recipe quantity disagreements. The Wiki values are stored, conflicting ten-unit price is cleared, not guessed. Some community values may be inaccurate (e.g. winter stew XP); device tests are required before any automation relies on them. The old IDs are aliases of source IDs, not duplicate goods.
 
## Attribution
Sources: Hay Day Wiki community contributors, links above, accessed 2026-12-31. The site's footer identifies community content as CC-BY-SA unless otherwise noted ([licensing](https://www.fandom.com/licensing)). The normalized numeric facts, identifiers and recipe quantities are independently structured and attributed in this repository; use of community-derived data remains subject to any applicable CC-BY-SA terms. No article prose, image, game artwork, APK, music or executable code was copied. Existing original diagnostic images are retained. The Wiki is not Supercell's official API.
