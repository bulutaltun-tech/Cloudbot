"""Catalog v5: apply individually cross-checked yields and factual domain additions.
Existing v4 asset, identifiers, recipes, inventory storage and previous source records
are immutable. No live network is needed to build or check this asset.
"""
import argparse
import csv
import shutil
import sqlite3
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent
ASSETS = ROOT.parent / "app/src/main/assets/knowledge"
V4 = ASSETS / "farm_catalog_v4.sqlite"
DB = ASSETS / "farm_catalog_v5.sqlite"
SEEDS = ROOT / "catalog"
MISSING_TACKLE = {"red_lure", "green_lure", "blue_lure", "purple_lure", "gold_lure",
                  "fishing_net", "mystery_net", "lobster_trap", "duck_trap"}

def rows(name):
    with (SEEDS / name).open(encoding="utf-8", newline="") as f:
        return list(csv.reader(f, delimiter="|"))

def build(out):
    shutil.copyfile(V4, out)
    with sqlite3.connect(out) as db:
        db.execute("PRAGMA foreign_keys=ON")
        db.execute("PRAGMA user_version=5")
        def source(key, url):
            assert url.startswith("https://")
            db.execute("INSERT OR IGNORE INTO source VALUES (?,?)", (key, url))
            assert db.execute("SELECT url FROM source WHERE id=?", (key,)).fetchone() == (url,)
            return key
        batch = rows("v5_batch_outputs.psv")
        assert len(batch) == len({r[0] for r in batch}) == 164
        assert len({r[4] for r in batch}) == 164
        for ident, qty, one, two, url, _ in batch:
            qty, one, two = map(int, (qty, one, two))
            assert qty == 1 and two == 2*one
            actual = db.execute("SELECT kind,production_seconds,batch_output FROM product WHERE id=?", (ident,)).fetchone()
            assert actual == ("manufactured", one*60, None), (ident, actual)
            key = source("v5_batch_"+ident, url)
            db.execute("UPDATE product SET batch_output=?,batch_source=? WHERE id=?", (qty,key,ident))
        for ident, category, name, lvl, url in rows("v5_domain_entries.psv"):
            key=source("v5_entry_"+ident, url)
            db.execute("INSERT INTO domain_entry VALUES (?,?,?,?,NULL,?)",
                       (ident, category, name, int(lvl) if lvl else None, key))
        for entry, field, value, unit, url in rows("v5_domain_facts.psv"):
            assert db.execute("SELECT 1 FROM domain_entry WHERE id=?", (entry,)).fetchone(), entry
            key=source("v5_fact_"+entry+"_"+field, url)
            db.execute("INSERT INTO domain_fact VALUES (?,?,?,?,?)", (entry,field,value,unit,key))

def records(db, table):
    return set(db.execute(f"SELECT * FROM {table}").fetchall())

def verify():
    with tempfile.TemporaryDirectory() as tmp:
        rebuilt = Path(tmp) / "v5.sqlite"
        build(rebuilt)
        with sqlite3.connect(DB) as db, sqlite3.connect(V4) as old, sqlite3.connect(rebuilt) as expected:
            assert db.execute("PRAGMA integrity_check").fetchone() == ("ok",)
            assert not db.execute("PRAGMA foreign_key_check").fetchall()
            assert db.execute("PRAGMA user_version").fetchone() == (5,)
            for t in ("machine","machine_instance","ingredient","acquisition_requirement","calibration","catalog_discrepancy"):
                assert records(db,t) == records(old,t), t
            for t in ("source","domain_fact","domain_entry","product"):
                assert records(db,t) == records(expected,t), t
            for t in ("source","domain_fact","domain_entry"):
                assert records(old,t) <= records(db,t), t
            cols=[r[1] for r in db.execute("PRAGMA table_info(product)") if r[1] not in ("batch_output","batch_source")]
            projection=",".join(cols)
            assert db.execute(f"SELECT {projection} FROM product ORDER BY id").fetchall() == old.execute(f"SELECT {projection} FROM product ORDER BY id").fetchall()
            missing={r[0] for r in db.execute("SELECT id FROM product WHERE kind='manufactured' AND batch_output IS NULL")}
            assert missing == MISSING_TACKLE, missing
            assert db.execute("SELECT count(*) FROM product WHERE kind='manufactured' AND batch_output IS NOT NULL").fetchone() == (341,)
            assert db.execute("SELECT count(*) FROM product WHERE origin IS NOT NULL AND price10 IS NOT NULL").fetchone() == (447,)
            print("Manufactured quantities: 341/350; newly attributed 164; unresolved:",sorted(missing))
            print("Domain entries:",len(records(db,"domain_entry")),"facts:",len(records(db,"domain_fact")),"new facts:",len(records(db,"domain_fact")-records(old,"domain_fact")))
            print("Product IDs, earlier facts, recipes and calibration: unchanged")

if __name__=="__main__":
    p=argparse.ArgumentParser()
    p.add_argument("--check",action="store_true")
    args=p.parse_args()
    if not args.check: build(DB)
    verify()
