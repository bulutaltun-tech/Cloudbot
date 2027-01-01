# Visual catalog scope audit — Build 37 / v12, 2027-01-01

This is an audit, not a visual asset release, app update or recognition test.
The SQLite asset was retrieved at commit a4bd53414f65b556df401b80e403a0a91ae2ab8e.
Git blob SHA: 0705d61dddac919d0936e5cb8fb15212bbd117c9.
SHA-256: 6d9fa3f37daed8a0ea886cfa08a5a46a6492a8e6859267a2a7ca9067baa0d18d.
SQLite integrity and foreign key checks pass.

| Table/category | IDs |
|---|---:|
| Crops | 40 |
| Ingredients/materials | 64 |
| Manufactured products | 350 |
| Machines | 55 |
| Farm animals | 12 |
| Pets | 67 |
| Sanctuary | 60 |
| Fish species (5 previews included) | 48 |
| Tree crops | 17 |
| Town buildings | 7 |
| Town visitors | 10 |
| Areas | 3 |
| Events | 28 |
| Upcoming feature | 1 |
| **Total unique catalog IDs** | **762** |

There are 454 product IDs, 55 machine IDs, and 253 domain IDs. No ID is duplicated across these tables. Some names refer to different visual forms (e.g., apples as products vs orchard trees). Areas, events and preview entries are not physical objects; this is not a count of all unique objects in the live game. No individual decoration inventory is present in these tables.

## Current visual support

Build 37 FarmCatalog declares two before/after slots per product or machine
and three generic slots per supported domain (farm_animal, pet, sanctuary,
tree_crop, town_building). This yields 1,507 stable reference keys for 672 IDs;
90 IDs lack item-specific reference keys. Module-topic reference slots are
separate and excluded from these counts. The source code's clean-install
reference count is zero. The two calibration BLOBs are diagnostic-only.
No private phone reference files were inspected.

The existing SceneCatalog reads local references, and the OpenCV scene pipeline
exposes bounded candidates to the reflex planner. SceneModels limits each reference
page to four; scaling this to thousands of references needs real performance
testing, not a higher cap by default.

## Reproducible coverage

From the repository root:
```sh
python3 scripts/audit_visual_catalog.py --output /tmp/cloudbot-coverage.json
python3 -m unittest discover -s scripts -p test_audit_visual_catalog.py -v
```

Optionally pass --references /path/to/permitted/copied/visual_references
for read-only inspection of a local reference directory. A PNG header and
dimensions check is not a full image decode. Equal SHA-256 values flag exact
byte duplicates only; similar-looking images still require review. File presence
never proves rights, object identity, state correctness or detection accuracy.

The report lists every ID, desired state labels, existing reference IDs and
status. Missing scope groups (decorations, terrain, UI/tools) are examples
requiring a complete independently verified inventory, not an exhaustive list.
Target state labels are coverage goals, not confirmed game mechanics.

## Research and distribution limits

- Supercell official Fan Content Policy:
  https://supercell.com/en/fan-content-policy/
  The policy explicitly excludes use of its assets with automation software,
  bots and other unauthorized software. The official fair-play article
  https://support.supercell.com/hay-day/en/articles/fair-play-dont-be-a-cheat.html
  also identifies gameplay automation as against the terms and warns of penalties.
- Japanese wiki visually indexes crops and orchard plants:
  https://w.atwiki.jp/hayday_wiki/pages/1535.html and
  https://w.atwiki.jp/hayday_wiki/pages/1693.html
- German wiki includes flower and plant decorations:
  https://hayday-forum.de/lexicon/entry-list/253-blumen-und-pflanzen/
- GitHub project with images: https://github.com/PoperieDev/haydaybot
- Roboflow datasets declare CC BY 4.0 (178 and 162 images respectively):
  https://universe.roboflow.com/hay-day-mrt32/wheat-land-shop and
  https://universe.roboflow.com/hayy-tyzgk/hay-day-segment-vlwti

None of these third-party sources supplies verified authorization from the
underlying game artwork rights holder for this intended distribution. No
game images were copied, generated, packaged, or published. A project license
or dataset label is not proof of the rights in underlying game artwork.

## Outstanding

A comprehensive actual image catalog, an exhaustive decoration list, image
rights, visual accuracy, Android integration of a bulk downloadable catalog,
catalog delta application, device testing and Build 38 are not complete.
An empty manifest is not a completed reference pack. The existing Android
runtime, catalog, signing and update machinery are unchanged; this audit does
not warrant publishing a new APK.
