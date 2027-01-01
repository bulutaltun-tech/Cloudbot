#!/usr/bin/env python3
"""Read-only inventory of catalog IDs and existing visual reference slots.

No artwork is downloaded or distributed. File presence is never evidence of
rights, correct labeling, visual accuracy or authorization to automate.
"""
import argparse
import collections
import hashlib
import json
import sqlite3
import struct
from pathlib import Path

DOMAIN_SUPPORTED = {"farm_animal", "pet", "sanctuary", "tree_crop", "town_building"}
SCOPE_GAPS = {
    "decorations": ["flowers", "flowerbeds", "fences", "statues", "hay_bales", "seasonal_decorations"],
    "terrain": ["empty_field", "grass", "wild_trees", "bushes", "rocks", "paths", "water"],
    "interaction": ["sickle", "tool_picker", "seed_picker", "inventory", "menus", "currency_hud", "confirmation_dialogs"],
}
# The states below are desired coverage labels, not a claim that every state
# exists for every item in every version or has been observed on a device.
TARGET_STATES = {
    "crop": ["seed_icon", "growing_scene", "ripe_scene", "product_icon"],
    "machine": ["idle_scene", "working_scene", "output_ready_scene"],
    "tree_crop": ["growing_scene", "ripe_scene", "harvested_scene", "depleted_scene"],
    "farm_animal": ["idle_scene", "feeding_scene", "ready_scene"],
    "pet": ["idle_scene", "feeding_scene", "sleeping_scene"],
    "sanctuary": ["animal_scene"],
    "town_building": ["building_scene"],
    "town_visitor": ["visitor_scene"],
    "fish_species": ["fish_icon"],
    "ingredient": ["inventory_icon"],
    "manufactured": ["inventory_icon"],
    "area": ["area_view"],
    "event": ["event_ui"],
    "upcoming_feature": ["unverified_preview"],
}


def ref_key(module, topic):
    return hashlib.sha256((module + "\0" + topic).encode()).hexdigest()


def inspect_catalog(db_path, refs_dir=None):
    db_path = Path(db_path).resolve()
    with sqlite3.connect(db_path.as_uri() + "?mode=ro", uri=True) as conn:
        if conn.execute("PRAGMA integrity_check").fetchone() != ("ok",):
            raise ValueError("catalog integrity check failed")
        if conn.execute("PRAGMA user_version").fetchone() != (12,):
            raise ValueError("expected catalog v12")
        if conn.execute("PRAGMA foreign_key_check").fetchone() is not None:
            raise ValueError("catalog foreign key check failed")
        rows = conn.execute("""
            SELECT id,name,kind,'product' FROM product
            UNION ALL SELECT id,name,'machine','machine' FROM machine
            UNION ALL SELECT id,name,category,'domain_entry' FROM domain_entry
            ORDER BY 1
        """).fetchall()
    if len({row[0] for row in rows}) != len(rows):
        raise ValueError("duplicate catalog IDs")
    refs = collections.defaultdict(list)
    entries = []
    for ident, name, category, table in rows:
        if table != "domain_entry":
            module = "catalog_machines" if table == "machine" else "catalog_products"
            topics = [(module, ident + ":" + state) for state in ("before", "after")]
        elif category in DOMAIN_SUPPORTED:
            topics = [("scene_domain", f"{ident}:visual:{i}") for i in range(1, 4)]
        else:
            topics = []
        slots = []
        for module, topic in topics:
            key = ref_key(module, topic)
            entry = {"reference_id": key, "module": module, "topic": topic,
                     "status": "not_inspected" if refs_dir is None else "missing"}
            if refs_dir is not None:
                path = Path(refs_dir) / (key + ".png")
                if path.is_file() and not path.is_symlink():
                    size = path.stat().st_size
                    if size <= 8 * 1024 * 1024:
                        data = path.read_bytes()
                        if (len(data) >= 33 and data.startswith(b"\x89PNG\r\n\x1a\n")
                                and data[8:16] == b"\x00\x00\x00\x0dIHDR"):
                            w, h = struct.unpack(">II", data[16:24])
                            if not (16 <= w <= 1024 and 16 <= h <= 1024 and w * h <= 256_000):
                                entry["status"] = "invalid_dimensions"
                                slots.append(entry)
                                continue
                            digest = hashlib.sha256(data).hexdigest()
                            refs[digest].append(key)
                            entry.update(status="file_present_unverified", sha256=digest)
                        else:
                            entry["status"] = "invalid_file_header"
                    else:
                        entry["status"] = "oversize_unverified"
            slots.append(entry)
        entries.append({"id": ident, "name": name, "category": category, "table": table,
                        "desired_states": TARGET_STATES.get(category, ["unclassified"]),
                        "existing_slots": slots, "rights_verified": False,
                        "recognition_verified": False})
    all_slots = [s for entry in entries for s in entry["existing_slots"]]
    if len({s["reference_id"] for s in all_slots}) != len(all_slots):
        raise ValueError("duplicate reference keys")
    return {
        "catalog_sha256": hashlib.sha256(db_path.read_bytes()).hexdigest(),
        "catalog_id_count": len(entries),
        "category_counts": dict(sorted(collections.Counter(e["category"] for e in entries).items())),
        "ids_with_existing_slots": sum(bool(e["existing_slots"]) for e in entries),
        "ids_without_existing_slots": sum(not e["existing_slots"] for e in entries),
        "existing_slot_count": len(all_slots),
        "local_slot_status": dict(sorted(collections.Counter(s["status"] for s in all_slots).items())),
        "duplicate_file_hashes": {h: keys for h, keys in sorted(refs.items()) if len(keys) > 1},
        "verified_rights_count": 0,
        "verified_recognition_count": 0,
        "scope_gaps": SCOPE_GAPS,
        "entries": entries,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--db", type=Path, default=Path(__file__).resolve().parents[1] /
                        "app/src/main/assets/knowledge/farm_catalog_v12.sqlite")
    parser.add_argument("--references", type=Path, help="optional existing private PNG folder (read-only)")
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    if args.references is not None and not args.references.is_dir():
        parser.error("reference folder does not exist")
    if args.output.resolve() == args.db.resolve():
        parser.error("output must not overwrite the catalog")
    if args.references is not None and args.output.resolve().is_relative_to(args.references.resolve()):
        parser.error("output must be outside the reference folder")
    report = inspect_catalog(args.db, args.references)
    # Never overwrite any prior file, including an input or audit.
    with args.output.open("x", encoding="utf-8") as output:
        json.dump(report, output, ensure_ascii=False, indent=2)
        output.write("\n")
    print(json.dumps({k: v for k, v in report.items() if k != "entries"}, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
