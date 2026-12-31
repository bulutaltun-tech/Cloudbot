"""Build normalized factual catalog from individually attributed Wiki observations.
Keep v2 immutable for reproducibility and stable inventory/visual keys.
No game media or article prose is included.
"""
import argparse, pathlib, sqlite3, shutil, re, json
from build_farm_catalog import DB as LEGACY, label, fixtures
ROOT = pathlib.Path(__file__).resolve().parent
DB = LEGACY.with_name("farm_catalog_v3.sqlite")
BASE = "https://hayday.fandom.com/wiki/"
ALIASES = dict(raspberries="raspberry", cherries="cherry", blackberries="blackberry",
 blueberries="blueberry", strawberries="strawberry", cacaos="cacao", coffee_beans="coffee_bean",
 grapes="grape", peanuts="peanut", wooly_chaps="woolly_chaps", grilled_lamb_skewer="lamb_skewer",
 shepherd_s_pie="shepherds_pie", frutti_di_mare_pizza="seafood_pizza", soothing_pad="relaxing_pillow",
 bean_dip="bean_paste", winter_veggies="grilled_winter_veggies", tart_dressing="passion_fruit_sauce",
 pineapple_coconut_bars="pineapple_coconut_bar", perfumerie="perfumery")
def key(x): return ALIASES.get(x,x)
def num(x): return None if x=="-" else int(x)
def rows(filename):
    return [line.split("|") for line in (ROOT/"catalog"/filename).read_text().splitlines() if line]
def fnv32(text):
    h=2166136261
    for ch in text:
        h=((h^ord(ch))*16777619)&0xffffffff
    return f"{h:08x}"

def facts():
    # Checksums obtained independently from normalized visible Wiki table cells.
    goods_lines=(ROOT/"catalog"/"fandom_goods.psv").read_text().splitlines()
    machine_lines=(ROOT/"catalog"/"fandom_machines.psv").read_text().splitlines()
    assert fnv32("\n".join(goods_lines[:418]))=="d75e0b8b"
    assert fnv32("\n".join(machine_lines))=="c1f3e66a"
    machines = {key(i):(int(l),num(p),num(t),num(x),None if s=="-" else s) for i,l,p,t,x,s in rows("fandom_machines.psv")}
    goods={}
    for name,source,level,price,minutes,xp,needs in rows("fandom_goods.psv"):
        ident=key(name)
        assert ident not in goods
        rep=re.search(r"Rep\. (\d+)",level)
        xs=[int(n) for n in xp.split("-")]
        deps={} if needs=="-" else {key(k):int(v) for k,v in (p.split(":") for p in needs.split())}
        goods[ident]=(name,key(source),int(level.split()[0]),int(price),int(minutes),xs[0],xs[-1],int(rep[1]) if rep else None,deps)
    assert len(goods)==424 and len(machines)==55
    return machines,goods
RAW_MACHINE={"mine","lobster_pool","duck_salon"}
NO_INPUT={"red_lure","fishing_net","lobster_trap","duck_trap"}
SPECIAL={"green_voucher","blue_voucher","purple_voucher","gold_voucher","diamond","lobster","duck"}
MUSSELS={"steamed_mussels":2844,"grilled_mussels":3708,"mussel_chowder":6264,"mussel_nigiri":5436,"mussel_linguine":5832,"mussel_meat":288}
def source_id(ident): return "wiki_"+ident if ident in MUSSELS else "wiki_goods"
def build():
    machines,goods=facts()
    shutil.copyfile(LEGACY,DB)
    changes=[]
    with sqlite3.connect(DB) as db:
        db.execute("PRAGMA foreign_keys=ON")
        db.executescript("""
        PRAGMA user_version=3;
        ALTER TABLE machine ADD COLUMN build_seconds INTEGER;
        ALTER TABLE machine ADD COLUMN xp INTEGER;
        ALTER TABLE machine ADD COLUMN footprint TEXT;
        ALTER TABLE product ADD COLUMN unit_price INTEGER;
        ALTER TABLE product ADD COLUMN xp_min INTEGER;
        ALTER TABLE product ADD COLUMN xp_max INTEGER;
        ALTER TABLE product ADD COLUMN production_seconds INTEGER;
        ALTER TABLE product ADD COLUMN origin TEXT;
        ALTER TABLE product ADD COLUMN reputation_level INTEGER;
        ALTER TABLE product ADD COLUMN wiki_name TEXT;
        ALTER TABLE product ADD COLUMN price10_source TEXT REFERENCES source(id);
        CREATE TABLE machine_instance(machine_id TEXT NOT NULL REFERENCES machine(id), ordinal INTEGER NOT NULL,
          level INTEGER NOT NULL, cost INTEGER, PRIMARY KEY(machine_id,ordinal));
        CREATE TABLE acquisition_requirement(product_id TEXT NOT NULL REFERENCES product(id),
          option_group INTEGER NOT NULL, item_id TEXT NOT NULL REFERENCES product(id),
          quantity INTEGER NOT NULL CHECK(quantity>0), PRIMARY KEY(product_id,option_group,item_id));
        CREATE TABLE catalog_discrepancy(item_id TEXT NOT NULL,field TEXT NOT NULL,old_value TEXT,wiki_value TEXT,
          PRIMARY KEY(item_id,field));
        """)
        sources={"wiki_goods":BASE+"Goods_List","wiki_machines":BASE+"Production_Buildings_List",
            "wiki_products":BASE+"Products"}
        sources.update({"wiki_"+i:BASE+i.title().replace("_","_") for i in MUSSELS})
        db.executemany("INSERT INTO source VALUES (?,?)",sources.items())
        def diff(i,f,a,b):
            if a is not None and a!=b: changes.append((i,f,str(a),str(b)))
        for i,(l,p,t,x,s) in machines.items():
            old=db.execute("SELECT level,build_coins FROM machine WHERE id=?",(i,)).fetchone()
            if old:
                diff(i,"machine_level",old[0],l); diff(i,"machine_cost",old[1],p)
            db.execute("""INSERT INTO machine(id,name,level,source_id,build_coins,build_seconds,xp,footprint)
              VALUES (?,?,?,?,?,?,?,?) ON CONFLICT(id) DO UPDATE SET level=excluded.level,source_id=excluded.source_id,
              build_coins=excluded.build_coins,build_seconds=excluded.build_seconds,xp=excluded.xp,footprint=excluded.footprint""",
              (i,label(i),l,"wiki_machines",p,t,x,s))
            db.execute("INSERT INTO machine_instance VALUES (?,?,?,?)",(i,1,l,p))
        db.executemany("INSERT INTO machine_instance VALUES (?,?,?,?)",[
            ("feed_mill",2,12,3200),("sugar_mill",2,76,200000),
            *[("smelter",n,24,c) for n,c in enumerate([22000,31500,41000,50500],2)]])
        known=set(r[0] for r in db.execute("SELECT id FROM product"))
        for i in sorted(SPECIAL-known):
            db.execute("INSERT INTO product(id,name,kind,recipe_complete,source_id) VALUES (?,?,'ingredient',0,'wiki_goods')",(i,label(i)))
        for i,(name,origin,l,p,t,x,y,rep,deps) in goods.items():
            kind="crop" if origin=="field" else "manufactured" if origin in machines and origin not in RAW_MACHINE else "ingredient"
            machine=origin if origin in machines else None
            complete=int(kind=="manufactured" and (bool(deps) or i in NO_INPUT))
            old=db.execute("SELECT level,minutes,price10,batch_output,source_id FROM product WHERE id=?",(i,)).fetchone()
            old10=old[2] if old else None
            if old:
                diff(i,"level",old[0],l); diff(i,"minutes",old[1],t)
                # Ten-item price is NOT generally ten times the truncated single-unit maximum.
                if old10 is not None and abs(old10/10-p)>1:
                    diff(i,"price10_vs_unit",old10,p); old10=None
            price10=MUSSELS.get(i,old10 if p else 0)
            price10_source=source_id(i) if i in MUSSELS or p==0 else old[4] if old10 is not None else None
            batch=old[3] if old else None
            if kind=="manufactured" and origin=="feed_mill" and i.endswith("_feed") and i!="lamb_feed": batch=3
            db.execute("""INSERT INTO product(id,name,kind,machine_id,level,minutes,recipe_complete,source_id,
              price10,batch_output,unit_price,xp_min,xp_max,production_seconds,origin,reputation_level,wiki_name,price10_source)
              VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
              ON CONFLICT(id) DO UPDATE SET kind=excluded.kind,machine_id=excluded.machine_id,level=excluded.level,
              minutes=excluded.minutes,recipe_complete=excluded.recipe_complete,source_id=excluded.source_id,
              price10=excluded.price10,batch_output=excluded.batch_output,unit_price=excluded.unit_price,
              xp_min=excluded.xp_min,xp_max=excluded.xp_max,production_seconds=excluded.production_seconds,
              origin=excluded.origin,reputation_level=excluded.reputation_level,wiki_name=excluded.wiki_name,price10_source=excluded.price10_source""",
              (i,label(i),kind,machine,l,t or None,complete,source_id(i),price10,batch,p,x,y,t*60,origin,rep,name,price10_source))
        ids={r[0] for r in db.execute("SELECT id FROM product")}
        for i,(name,origin,l,p,t,x,y,rep,deps) in goods.items():
            kind=db.execute("SELECT kind FROM product WHERE id=?",(i,)).fetchone()[0]
            if kind=="manufactured":
                old=dict(db.execute("SELECT ingredient_id,quantity FROM ingredient WHERE product_id=?",(i,)))
                if old and old!=deps:
                    diff(i,"recipe",json.dumps(old,sort_keys=True),json.dumps(deps,sort_keys=True))
                db.execute("DELETE FROM ingredient WHERE product_id=?",(i,))
                for d,q in sorted(deps.items()):
                    assert d in ids,(i,d)
                    db.execute("INSERT INTO ingredient VALUES (?,?,?,?)",(i,d,q,source_id(i)))
            else:
                if i=="fish_fillet":
                    # Any lure OR fishing net; alternatives, not two required inputs.
                    for n,d in enumerate(("red_lure","green_lure","blue_lure","purple_lure","gold_lure","fishing_net"),1):
                        db.execute("INSERT INTO acquisition_requirement VALUES (?,?,?,1)",(i,n,d))
                else:
                    for d,q in deps.items():
                        assert d in ids,(i,d)
                        db.execute("INSERT INTO acquisition_requirement VALUES (?,?,?,?)",(i,1,d,q))
        db.executemany("INSERT INTO catalog_discrepancy VALUES (?,?,?,?)",changes)
    verify()
def verify():
    machines,goods=facts()
    with sqlite3.connect(DB) as db,sqlite3.connect(LEGACY) as old:
        assert db.execute("PRAGMA integrity_check").fetchone()==("ok",)
        assert not db.execute("PRAGMA foreign_key_check").fetchall()
        assert db.execute("PRAGMA user_version").fetchone()==(3,)
        for t in ("machine","product"):
            assert {r[0] for r in old.execute(f"SELECT id FROM {t}")} <= {r[0] for r in db.execute(f"SELECT id FROM {t}")}
        assert set(machines)=={r[0] for r in db.execute("SELECT id FROM machine")}
        assert db.execute("SELECT count(*) FROM machine_instance").fetchone()==(61,)
        for i,(name,origin,l,p,t,x,y,rep,deps) in goods.items():
            actual=db.execute("SELECT wiki_name,origin,level,unit_price,production_seconds,xp_min,xp_max,reputation_level,kind FROM product WHERE id=?",(i,)).fetchone()
            assert actual[:8]==(name,origin,l,p,t*60,x,y,rep),(i,actual)
            if actual[-1]=="manufactured":
                assert dict(db.execute("SELECT ingredient_id,quantity FROM ingredient WHERE product_id=?",(i,)))==deps
        assert db.execute("SELECT COUNT(*) FROM product WHERE origin IS NOT NULL").fetchone()==(424,)
        # Wiki Products: manufactured goods including lures/nets, plus mined ore.
        assert db.execute("SELECT count(*) FROM product WHERE kind='manufactured' OR origin='mine'").fetchone()==(355,)
        graph={}
        for p,i in db.execute("SELECT product_id,ingredient_id FROM ingredient"): graph.setdefault(p,[]).append(i)
        visiting=set(); visited=set()
        def visit(i):
            assert i not in visiting, f"Recipe cycle: {i}"
            if i in visited:return
            visiting.add(i)
            for d in graph.get(i,[]):visit(d)
            visiting.remove(i);visited.add(i)
        for i in graph:visit(i)
        for i,w,h,b in fixtures():assert db.execute("SELECT width,height,png FROM calibration WHERE id=?",(i,)).fetchone()==(w,h,b)
        print("Verified Wiki products:",355,"; goods:",424,"; machine types:",55)
        for t in ("machine","product","ingredient","acquisition_requirement","catalog_discrepancy"):
            print(t,db.execute(f"SELECT count(*) FROM {t}").fetchone()[0])
        print("Product kinds",db.execute("SELECT kind,count(*) FROM product GROUP BY kind").fetchall())
        print("Known ten-unit prices",db.execute("SELECT count(*) FROM product WHERE price10 IS NOT NULL").fetchone()[0])
        print("Known unit prices",db.execute("SELECT count(*) FROM product WHERE unit_price IS NOT NULL").fetchone()[0])
        print("Unknown batch among manufactured",db.execute("SELECT count(*) FROM product WHERE kind='manufactured' AND batch_output IS NULL").fetchone()[0])
if __name__=="__main__":
    p=argparse.ArgumentParser();p.add_argument("--check",action="store_true");a=p.parse_args()
    verify() if a.check else build()
