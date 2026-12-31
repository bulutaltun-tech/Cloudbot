"""Extend immutable v3 catalog with independently attributed observations."""
import argparse, re, shutil, sqlite3
from build_catalog_v3 import DB as V3, BASE, ROOT, facts, rows, num
from build_farm_catalog import label
DB = V3.with_name("farm_catalog_v4.sqlite")
JP = "https://w.atwiki.jp/hayday_wiki/pages/"
DIRECT = { # id: (single price, ten price, mastery minutes, batch, servings, source title)
    "chicken_feed": (7,72,4,3,None,"Chicken_Feed"),
    "lamb_feed": (18,180,8,3,None,"Lamb_Feed"),
    "wheat_bundle": (50,504,76,1,3,"Wheat_Bundle"),
    "meat_bucket": (72,720,38,1,3,"Meat_Bucket"),
    "bean_paste": (126,1260,34,1,None,"Bean_Dip"),
    "lobster_soup": (612,6120,127,1,None,"Lobster_Soup"),
    "tea_pot": (219,2196,187,1,None,"Tea_Pot"),
    "pomegranate_tea": (313,3132,29,1,None,"Pomegranate_Tea"),
    "winter_stew": (295,2952,119,1,None,"Winter_Stew"),
    "breakfast_bowl": (604,6048,42,1,None,"Breakfast_Bowl"),
    "sweet_porridge": (460,4608,38,1,None,"Sweet_Porridge"),
    "mocha_milkshake": (856,8568,25,1,None,"Mocha_Milkshake"),
}
MUSSEL_MASTERY={"steamed_mussels":12,"grilled_mussels":68,"mussel_chowder":153,"mussel_nigiri":76,"mussel_linguine":76}
SUPPLY_NONSOLD=["expansion_permit"]
def mastery():
    _,goods=facts()
    vals=(ROOT/"catalog"/"fandom_mastery.txt").read_text().split()
    assert len(vals)==418
    return dict(zip(list(goods)[:418],map(num,vals)))
def price_matches(db):
    out={}
    for _,machine,name,level,normal,mastered,price,ten,xp in rows("jp_product_prices.psv"):
        candidates=db.execute("SELECT id,unit_price FROM product WHERE machine_id=? AND level=? AND production_seconds=? AND xp_min=?",
            (machine,int(level),int(normal)*60,int(xp))).fetchall()
        candidates=[i for i,p in candidates if p is not None and abs(p-float(price))<=1]
        if len(candidates)==1:
            assert candidates[0] not in out
            out[candidates[0]]=int(ten)
    return out
def build():
    shutil.copyfile(V3,DB)
    with sqlite3.connect(DB) as db:
        db.execute("PRAGMA foreign_keys=ON")
        db.executescript("""
        PRAGMA user_version=4;
        ALTER TABLE product ADD COLUMN mastered_seconds INTEGER CHECK(mastered_seconds>=0);
        ALTER TABLE product ADD COLUMN mastery_source TEXT REFERENCES source(id);
        ALTER TABLE product ADD COLUMN batch_source TEXT REFERENCES source(id);
        ALTER TABLE product ADD COLUMN feed_servings INTEGER CHECK(feed_servings>0);
        CREATE TABLE domain_entry(id TEXT PRIMARY KEY, category TEXT NOT NULL, name TEXT NOT NULL,
          level INTEGER, reputation_level INTEGER, source_id TEXT NOT NULL REFERENCES source(id));
        CREATE TABLE domain_fact(entry_id TEXT NOT NULL REFERENCES domain_entry(id), field TEXT NOT NULL,
          value TEXT NOT NULL, unit TEXT NOT NULL, source_id TEXT NOT NULL REFERENCES source(id), PRIMARY KEY(entry_id,field));
        """)
        def source(i,url):
            db.execute("INSERT OR IGNORE INTO source VALUES (?,?)",(i,url))
            assert db.execute("SELECT url FROM source WHERE id=?",(i,)).fetchone()==(url,)
        for i,u in {"jp_products":JP+"70.html","jp_raw":JP+"238.html","wiki_crops":BASE+"Crops","wiki_supplies":BASE+"Supplies"}.items(): source(i,u)
        for i,n in mastery().items():
            if n is not None:
                db.execute("UPDATE product SET mastered_seconds=?,mastery_source='wiki_goods' WHERE id=?",(n*60,i))
        for i,n in MUSSEL_MASTERY.items():
            db.execute("UPDATE product SET mastered_seconds=?,mastery_source=source_id,batch_output=1,batch_source=source_id WHERE id=?",(n*60,i))
        def discrepancy(i,f,old,new):
            if old is not None and old!=new:
                db.execute("INSERT OR REPLACE INTO catalog_discrepancy VALUES (?,?,?,?)",(i,f,str(old),str(new)))
        matches=price_matches(db)
        assert len(matches)==322,len(matches)
        for i,ten in matches.items():
            old=db.execute("SELECT price10 FROM product WHERE id=?",(i,)).fetchone()[0]
            discrepancy(i,"v4_price10",old,ten)
            db.execute("UPDATE product SET price10=?,price10_source='jp_products' WHERE id=?",(ten,i))
        for i,l,p in rows("jp_raw_prices.psv"):
            l,p=int(l),int(p)
            old=db.execute("SELECT price10 FROM product WHERE id=?",(i,)).fetchone()
            if old is None:
                db.execute("""INSERT INTO product(id,name,kind,level,recipe_complete,source_id,price10,unit_price,origin,wiki_name,price10_source)
                  VALUES (?,?,'ingredient',?,0,'wiki_supplies',?,?,'supply',?,'jp_raw')""",(i,label(i),l,p,p//10,i))
            else:
                discrepancy(i,"v4_price10",old[0],p)
                db.execute("UPDATE product SET price10=?,price10_source='jp_raw' WHERE id=?",(p,i))
        db.execute("""INSERT INTO product(id,name,kind,recipe_complete,source_id,price10,unit_price,origin,wiki_name,price10_source)
                    VALUES ('expansion_permit','Expansion Permit','ingredient',0,'wiki_supplies',0,0,'supply','expansion_permit','wiki_supplies')""")
        for i,(unit,ten,mins,batch,servings,title) in DIRECT.items():
            sid="individual_"+i
            source(sid,BASE+title)
            old=db.execute("SELECT unit_price,price10,mastered_seconds,batch_output FROM product WHERE id=?",(i,)).fetchone()
            if old is None: raise ValueError(i)
            for f,a,b in zip(("v4_unit_price","v4_price10","v4_mastered_seconds","v4_batch"),old,(unit,ten,mins*60,batch)):
                discrepancy(i,f,a,b)
            db.execute("UPDATE product SET unit_price=?,price10=?,price10_source=?,mastered_seconds=?,mastery_source=?,batch_output=?,batch_source=?,feed_servings=? WHERE id=?",
                       (unit,ten,sid,mins*60,sid,batch,sid,servings,i))
        for i,xp in {"winter_stew":35,"breakfast_bowl":72,"mocha_milkshake":102}.items():
            old_xp=db.execute("SELECT xp_min FROM product WHERE id=?",(i,)).fetchone()[0]
            discrepancy(i,"v4_xp",old_xp,xp)
            db.execute("UPDATE product SET xp_min=?,xp_max=? WHERE id=?",(xp,xp,i))
        db.execute("UPDATE product SET reputation_level=3 WHERE id='map_piece'")
        db.execute("UPDATE product SET batch_output=2,batch_source='wiki_crops' WHERE origin='field'")
        # Historical values retained, not newly individually verified.
        for cat,name,l,rep,page in rows("fandom_domains.psv"):
            sid="domain_"+page.lower()
            source(sid,BASE+page)
            ident=cat+"_"+re.sub(r"[^a-z0-9]+","_",name.lower()).strip("_")
            db.execute("INSERT INTO domain_entry VALUES (?,?,?,?,?,?)",(ident,cat,name,num(l),num(rep),sid))
        fs=[("area_fishing_lake","repair_cost",10000,"coins","domain_fishing_lake"),("area_fishing_lake","repair_time",300,"seconds","domain_fishing_lake"),
            ("area_fishing_lake","repair_xp",47,"xp","domain_fishing_lake"),("area_fishing_lake","fishing_spots",15,"count","domain_fishing_lake"),
            ("area_town","repair_cost",20000,"coins","domain_town"),("area_town","repair_time",300,"seconds","domain_town"),
            ("area_town","repair_xp",39,"xp","domain_town"),("area_town","visitor_types",10,"count","domain_town")]
        for (i,) in db.execute("SELECT id FROM domain_entry WHERE category='town_building'"):
            fs.extend((i,f,v,u,"domain_service_buildings") for f,v,u in [("max_slots",6,"count"),("max_coins_bonus",60,"percent"),("max_xp_bonus",60,"percent"),("max_time_reduction",40,"percent")])
        source("domain_fish",BASE+"Fish")
        for name,lure,other,circle,spot,weight,xp in rows("fandom_fish.psv"):
            i="fish_"+re.sub(r"[^a-z0-9]+","_",name.lower())
            db.execute("INSERT INTO domain_entry VALUES (?,?,?,27,NULL,'domain_fish')",(i,"fish_species",name))
            fs.extend((i,k,v,u,"domain_fish") for k,v,u in [
                ("main_lure",lure,""),("other_lure",other,""),("circle_size",circle,""),
                ("community_spot_observation",spot,""),("weight_class",weight,""),
                ("catch_xp",xp,"xp"),("event_only",int(circle=="Event"),"boolean"),("fillets_per_lure_catch",1,"count")])
        for key,page,cost,seconds,normal,minimum,rep,maxrep,supplies in rows("fandom_town.psv"):
            i="town_building_"+key
            sid="town_"+key
            source(sid,BASE+page)
            assert db.execute("SELECT id FROM domain_entry WHERE id=?",(i,)).fetchone()==(i,)
            fs.extend((i,k,v,u,sid) for k,v,u in [
                ("build_cost",cost,"coins"),("build_time",seconds,"seconds"),("service_time",normal,"minutes"),
                ("minimum_service_time",minimum,"minutes"),("base_reputation",rep,"points"),("max_reputation",maxrep,"points"),
                ("upgrade_supply_ids",supplies,"")])
        db.executemany("INSERT INTO domain_fact VALUES (?,?,?,?,?)",fs)
    verify()
def verify():
    with sqlite3.connect(DB) as db, sqlite3.connect(V3) as old:
        assert db.execute("PRAGMA integrity_check").fetchone()==("ok",)
        assert not db.execute("PRAGMA foreign_key_check").fetchall()
        assert db.execute("PRAGMA user_version").fetchone()==(4,)
        for t in ("machine","machine_instance","ingredient","acquisition_requirement","calibration"):
            assert db.execute(f"SELECT * FROM {t} ORDER BY 1,2").fetchall()==old.execute(f"SELECT * FROM {t} ORDER BY 1,2").fetchall(),t
        assert {r[0] for r in old.execute("SELECT id FROM product")} <= {r[0] for r in db.execute("SELECT id FROM product")}
        assert db.execute("SELECT count(*) FROM product WHERE origin='supply'").fetchone()==(23,)
        assert db.execute("SELECT count(*) FROM product WHERE origin IS NOT NULL AND price10 IS NOT NULL").fetchone()==(447,)
        assert db.execute("SELECT count(*) FROM product WHERE kind='manufactured' AND mastered_seconds IS NOT NULL").fetchone()==(350,)
        for i,n in mastery().items():
            if n is not None and i not in DIRECT:
                assert db.execute("SELECT mastered_seconds FROM product WHERE id=?",(i,)).fetchone()==(n*60,),i
        for i,(unit,ten,mins,batch,servings,title) in DIRECT.items():
            assert db.execute("SELECT unit_price,price10,mastered_seconds,batch_output,feed_servings FROM product WHERE id=?",(i,)).fetchone()==(unit,ten,mins*60,batch,servings),i
        for i,_,p in rows("jp_raw_prices.psv"):
            assert db.execute("SELECT price10 FROM product WHERE id=?",(i,)).fetchone()==(int(p),),i
        expected={(cat,name,num(l),num(rep),BASE+page) for cat,name,l,rep,page in rows("fandom_domains.psv")}
        actual=set(db.execute("SELECT category,name,level,reputation_level,url FROM domain_entry JOIN source ON source_id=source.id"))
        expected.update(("fish_species",r[0],27,None,BASE+"Fish") for r in rows("fandom_fish.psv"))
        assert actual==expected
        assert len(expected)==220
        assert db.execute("SELECT count(*) FROM domain_entry WHERE category='fish_species'").fetchone()==(43,)
        assert db.execute("SELECT count(*) FROM domain_fact WHERE field='event_only' AND value='1'").fetchone()==(6,)
        # No changes to core source goods levels, normal times, or recipe flags.
        for i,l,t,r in old.execute("SELECT id,level,production_seconds,recipe_complete FROM product"):
            assert db.execute("SELECT level,production_seconds,recipe_complete FROM product WHERE id=?",(i,)).fetchone()==(l,t,r),i
        assert not db.execute("SELECT id FROM product WHERE mastered_seconds>production_seconds").fetchall()
        assert db.execute("SELECT count(*) FROM product WHERE origin='field' AND batch_output=2").fetchone()==(40,)
        print("Catalog domains:",db.execute("SELECT category,count(*) FROM domain_entry GROUP BY category").fetchall())
        print("Source goods missing exact prices:",db.execute("SELECT id FROM product WHERE origin IS NOT NULL AND price10 IS NULL").fetchall())
        for k,q in {"products":"SELECT count(*) FROM product","source goods including supplies":"SELECT count(*) FROM product WHERE origin IS NOT NULL","exact prices":"SELECT count(*) FROM product WHERE origin IS NOT NULL AND price10 IS NOT NULL","known mastery":"SELECT count(*) FROM product WHERE kind='manufactured' AND mastered_seconds IS NOT NULL","unknown manufactured batch":"SELECT count(*) FROM product WHERE kind='manufactured' AND batch_output IS NULL","newly attributed manufactured batch":"SELECT count(*) FROM product WHERE kind='manufactured' AND batch_source IS NOT NULL","complete manufactured recipes":"SELECT count(*) FROM product WHERE kind='manufactured' AND recipe_complete=1"}.items():
            print(k,db.execute(q).fetchone()[0])
if __name__=="__main__":
    p=argparse.ArgumentParser();p.add_argument("--check",action="store_true")
    verify() if p.parse_args().check else build()
