"""Offline, attributed reference catalog. Preserve v5 and earlier source records."""
import argparse, csv, shutil, sqlite3, tempfile
from pathlib import Path

ROOT=Path(__file__).resolve().parent
ASSETS=ROOT.parent/"app/src/main/assets/knowledge"
BASE=ASSETS/"farm_catalog_v5.sqlite"
DB=ASSETS/"farm_catalog_v6.sqlite"
SEEDS=ROOT/"catalog"
OFF="https://support.supercell.com/hay-day/en/articles/"
FISH=OFF+"fishing-book-2.html"
DEC=OFF+"hd-whats-new-dec-26.html"
PET=OFF+"farm-animals.html"
SAN="https://www.hooidag.nl/reservaat"
REG=OFF+"regular-events.html"
TASK=OFF+"task-events.html"
FAIR=OFF+"county-fair.html"
DESIGN=OFF+"design-festival-2.html"
TOWN=OFF+"upgrade-service-building-2.html"
VOUCHER=OFF+"vouchers.html"
COHORT="https://hayday-forum.de/lexicon/entry/1122-reservat/"
TACKLE=OFF+"catching-trapping.html"
PRODUCTION=OFF+"products.html"

def rows(name):
    with (SEEDS/name).open(encoding="utf-8",newline="") as f:
        return [r for r in csv.reader(f,delimiter="|") if r and not r[0].startswith("#")]

def apply(out):
    shutil.copyfile(BASE,out)
    with sqlite3.connect(out) as db:
        db.execute("PRAGMA foreign_keys=ON")
        db.execute("PRAGMA user_version=6")
        def source(key,url):
            assert url.startswith("https://")
            db.execute("INSERT OR IGNORE INTO source VALUES (?,?)",(key,url))
            assert db.execute("SELECT url FROM source WHERE id=?",(key,)).fetchone()==(url,)
            return key
        def add(entry,field,value,unit,url):
            assert db.execute("SELECT 1 FROM domain_entry WHERE id=?",(entry,)).fetchone(),entry
            key=source("v6_"+entry+"_"+field,url)
            db.execute("INSERT INTO domain_fact VALUES (?,?,?,?,?)",(entry,field,str(value),unit,key))
        def facts(entry,fields,url):
            for f,v,u in fields: add(entry,f,v,u,url)
        def entry(id,category,name,lvl,url):
            sid=source("v6_entry_"+id,url)
            db.execute("INSERT INTO domain_entry VALUES (?,?,?,?,NULL,?)",(id,category,name,lvl,sid))
        # Each named tackle is a standard individual manufactured item, corroborated
        # by the official per-item production rule plus per-item legacy timings and XP.
        tackle=rows("v6_tackle.psv")
        unknown={r[0] for r in db.execute("SELECT id FROM product WHERE kind='manufactured' AND batch_output IS NULL")}
        assert {r[0] for r in tackle}==unknown and len(tackle)==9
        for id,n,m,xp,url in tackle:
            expect=(int(n)*60,int(m)*60,int(xp),None)
            assert db.execute("SELECT production_seconds,mastered_seconds,xp_min,batch_output FROM product WHERE id=?",(id,)).fetchone()==expect
            sid=source("v6_batch_"+id,url)
            db.execute("UPDATE product SET batch_output=1,batch_source=? WHERE id=?",(sid,id))
        source("v6_standard_production_rule",PRODUCTION)
        source("v6_tackle_current_mechanics",TACKLE)
        # Observations, not an unqualified claim about live values. Missing fields
        # stay missing. Do not confuse voucher purchase prices with coins or XP.
        pets=rows("v6_pets.psv")
        assert len(pets)==67 and {"pet_"+r[0] for r in pets}=={r[0] for r in db.execute("SELECT id FROM domain_entry WHERE category='pet'")}
        for id,food,hours,xp,price,levels,url in pets:
            e="pet_"+id
            add(e,"purchase_currency","vouchers","",VOUCHER)
            if food: 
                for item in food.split(","):
                    assert db.execute("SELECT 1 FROM product WHERE id=?",(item,)).fetchone(),(e,item)
                add(e,"food_options_observed",food,"product_ids",url)
            if hours:add(e,"wake_interval_reported",int(hours)*3600,"seconds",url)
            if xp:add(e,"wake_xp_reported",int(xp),"xp",url)
            if price:
                colors=price.split(",")
                assert len(colors)==5 and all(int(n)>=0 for n in colors)
                add(e,"voucher_cost_reported",price,"green,blue,purple,gold,chick",url)
            if levels:
                add(e,"unlock_levels_reported",levels,"farm_level",url)
                previous=db.execute("SELECT level FROM domain_entry WHERE id=?",(e,)).fetchone()[0]
                if previous is not None and previous!=int(levels.split(",")[0]):
                    add(e,"unlock_source_conflict",f"catalog={previous}; source={levels}","",url)
            missing=[f for f,v in [("food",food),("interval",hours),("xp",xp),("price",price),("levels",levels)] if not v]
            if missing:add(e,"unverified_fields",",".join(missing),"",url)
            if id.endswith(("macaw","swan","flamingo","heron","pelican","peacock","toucan","cockatoo")):
                add(e,"bird_food_options_official","carrot,soybean,fish_fillet,strawberry,sesame,rice,cabbage,sunflower,bell_pepper,broccoli,watermelon","product_ids",PET)
        entry("sanctuary_black_rhino_calf","sanctuary","Black rhino calf",None,SAN)
        entry("sanctuary_indian_rhino_calf","sanctuary","Indian rhino calf",None,SAN)
        groups=rows("v6_sanctuary.psv")
        for (e,) in db.execute("SELECT id FROM domain_entry WHERE category='sanctuary' ORDER BY id"):
            matches=[r for r in groups if r[0] in e]
            assert len(matches)==1,e
            _,food,hours,xp,url=matches[0]
            facts(e,[("puzzle_pieces_to_unlock",36,"count"),("access_reputation_level",3,"level")],SAN)
            add(e,"unlock_purchase_cost","no additional animal purchase after puzzle","",COHORT)
            if food:add(e,"food_item_reported",food,"product_id",url)
            if hours:add(e,"wake_interval_reported",int(hours)*3600,"seconds",url)
            if xp:add(e,"wake_xp_reported",int(xp),"xp",url)
            if food:
                add(e,"food_servings_per_feed",1,"serving",COHORT)
            else:
                add(e,"unverified_fields","food,interval,xp","",url)
        # Source timestamps differ; preserve each exact observation instead of
        # silently overwriting the old runtime production_seconds.
        for id,jp,nl,tr in rows("v6_tree_times.psv"):
            e="orchard_"+id
            for label,v,url in [
                ("growth_minutes_jp",jp,"https://w.atwiki.jp/hayday_wiki/pages/34.html"),
                ("growth_minutes_nl",nl,"https://www.hooidag.nl/bomenenstruiken"),
                ("growth_minutes_tr",tr,"https://pekka.tr/hay-day/hayvanlar/")]:
                add(e,label,v,"minutes",url)
            previous=db.execute("SELECT production_seconds FROM product WHERE id=?",(id,)).fetchone()[0]
            assert previous%60==0
            if len({jp,nl,tr,str(previous//60)})>1:
                add(e,"growth_time_conflict",f"v5={previous//60}; JP={jp}; NL={nl}; TR={tr}","minutes","https://w.atwiki.jp/hayday_wiki/pages/34.html")
            else:add(e,"growth_sources_agree",jp,"minutes","https://pekka.tr/hay-day/hayvanlar/")
        # Seven service buildings use equal counts for each of three material
        # types. Community rule, target level L -> L-1 of each material.
        for id,url,total in rows("v6_town.psv"):
            e="town_building_"+id
            add(e,"upgrade_track_cap","6 slots; +60% coins; +60% XP/reputation; -40% time","",TOWN)
            add(e,"reported_max_building_level",38,"level",url)
            for target in range(2,39):
                add(e,f"materials_to_level_{target:02d}",target-1,"each of 3 materials",url)
            add(e,"derived_total_per_material",sum(range(1,38)),"each",url)
            if int(total)!=sum(range(1,38)):
                add(e,"source_total_conflict",f"source total={total}; tier formula total=703","each",url)
        # The fishing revamp invalidates any assumption that old farm level 27
        # and old availability flags establish current species access.
        for (e,) in db.execute("SELECT id FROM domain_entry WHERE category='fish_species'"):
            add(e,"legacy_fishing_observation","pre December 2026; check current Fishing Book","",FISH)
            add(e,"current_fishing_skill_requirement","not independently verified","",FISH)
        add("fish_red_tailed_catfish","community_skill_requirement_reported",95,"fishing_level","https://www.reddit.com/r/HayDay/comments/1ywh0jd/40_fishing_booster_is_a_scam/")
        add("fish_white_catfish","community_skill_requirement_reported",66,"fishing_level","https://www.reddit.com/r/HayDay/comments/1yvemcw/which_fish_shadow/")
        add("area_fishing_lake","new_species_list_status","official update confirms new species, individual current names and skill tiers not published in checked sources","",DEC)
        # Event-specific reward tracks are temporal; store structural rules only.
        for e in ("crop_yield_bonus","riverboat_bonus","spin_the_wheel_bonus","truck_bonus","town_visitor_bonus","farm_visitor_bonus"):
            add("event_"+e,"event_reward_condition","bonus rewards during active event; amount varies by event","",REG)
        for e in ("crop_growth_boost","tree_and_bush_growth_boost","farm_production_boost","fishing_production_boost"):
            add("event_"+e,"event_reward_condition","temporary boost; eligible items and multiplier vary","",REG)
        for e in ("yard_sale","mystery_box_bonanza","feeding_pets","animal_feed_event","caretaker_event","tiny_trail"):
            add("event_"+e,"event_reward_condition_status","version/event-specific; inspect active event board","",REG)
        facts("event_riverboat_bonus",[("puzzle_boat_event_max_pieces",5,"count")],REG)
        facts("event_task_event",[("participation_min_level",11,"level"),("task_board_slots",6,"count"),("queued_tasks",14,"count"),("daily_task_limit",20,"count"),("concurrent_tasks",1,"count"),("diamond_reset_cost",10,"diamonds"),("diamond_cost_reset_interval",86400,"seconds")],TASK)
        facts("event_county_fair",[("participation_min_level",11,"level"),("duration_min",3,"days"),("duration_max",10,"days"),("daily_stamp_condition","reach daily ribbon requirement",""),("reward_types","coins,xp,ribbons,lucky_bonus_tickets","")],FAIR)
        facts("event_design_festival",[("participation_min_level",23,"level"),("phase_count",2,"count"),("minimum_decorations",5,"count"),("vote_pair_count",10,"count"),("vote_interval",7200,"seconds"),("skip_cooldown_cost",2,"diamonds")],DESIGN)
        farm=OFF+"goals-and-rewards.html"
        facts("event_farm_pass_point_event",[("daily_goal_count",3,"count"),("initial_daily_points",3,"points"),("day_15_daily_points",4,"points"),("season_goal_points_by_week","50,60,75,85","points")],farm)
        entry("event_farm_together","event","Farm Together",None,DEC)
        facts("event_farm_together",[("team_max",4,"count"),("base_donation_points",1,"points/item"),("multipliers","2,3","factor"),("multiplier_reset","daily","")],DEC)
        entry("event_community_referral","event","Community Referral",None,DEC)
        add("event_community_referral","reward_condition","returning invited player's truck orders contribute to global milestone","",DEC)
        ge=OFF+"global-events.html"
        entry("event_global","event","Global Events",9,ge)
        facts("event_global",[("personal_goal_required",1,"boolean"),("global_goal_required",1,"boolean"),("goal_types","boat,truck,town,fishing,help","")],ge)
        nu=OFF+"neighborhood-nurture.html"
        entry("event_neighborhood_nurture","event","Neighborhood Nurture",None,nu)
        facts("event_neighborhood_nurture",[("task_cycle","weekly",""),("reward_scope","individual and neighborhood","")],nu)
        sc=OFF+"seasonal-creatures.html"
        entry("event_seasonal_creatures","event","Seasonal Creatures",6,sc)
        facts("event_seasonal_creatures",[("unlock_level",6,"level"),("reward_scope","seasonal; may include coins,xp,stickers","")],sc)
        valley=OFF+"about-valley-2.html"
        entry("event_valley","event","Valley",25,valley)
        facts("event_valley",[("season_duration",21,"days"),("break_duration",7,"days")],valley)
        add("event_valley","new_fuel_per_full_bar",8,"fuel",DEC)
        daily=OFF+"valley-daily-quests.html"
        facts("event_valley",[("daily_quest_count",4,"count"),("reset_utc","08:00","")],daily)
        # Correct proven event thresholds, preserve old value as attributed fact.
        for id,new,url in [("event_task_event",11,TASK),("event_county_fair",11,FAIR),("event_design_festival",23,DESIGN)]:
            old=db.execute("SELECT level FROM domain_entry WHERE id=?",(id,)).fetchone()[0]
            add(id,"prior_catalog_level",old,"level",url)
            sid=source("v6_corrected_"+id,url)
            db.execute("UPDATE domain_entry SET level=?,source_id=? WHERE id=?",(new,sid,id))
        # Explicitly record limitation of source coverage for an offline reference.
        add("area_sanctuary","reference_coverage","all 60 named sanctuary entries in current source list; rhino feeding details unconfirmed","",SAN)

def records(db,t):
    return set(db.execute(f"SELECT * FROM {t}"))

def check():
    with tempfile.TemporaryDirectory() as tmp:
        replay=Path(tmp)/"replay.sqlite"
        apply(replay)
        with sqlite3.connect(DB) as db,sqlite3.connect(BASE) as old,sqlite3.connect(replay) as exp:
            assert db.execute("PRAGMA integrity_check").fetchone()==("ok",)
            assert not db.execute("PRAGMA foreign_key_check").fetchall()
            assert db.execute("PRAGMA user_version").fetchone()==(6,)
            for t in ("machine","machine_instance","ingredient","acquisition_requirement","calibration","catalog_discrepancy"):
                assert records(db,t)==records(old,t),t
            for t in ("product","source","domain_entry","domain_fact"):
                assert records(db,t)==records(exp,t),t
            for t in ("source","domain_fact"):
                assert records(old,t)<=records(db,t),t
            oldids={r[0] for r in old.execute("SELECT id FROM domain_entry")}
            assert oldids<={r[0] for r in db.execute("SELECT id FROM domain_entry")}
            cols=",".join(r[1] for r in db.execute("PRAGMA table_info(product)") if r[1] not in ("batch_output","batch_source"))
            assert db.execute(f"SELECT {cols} FROM product ORDER BY id").fetchall()==old.execute(f"SELECT {cols} FROM product ORDER BY id").fetchall()
            assert db.execute("SELECT count(*) FROM product WHERE kind='manufactured' AND batch_output IS NOT NULL").fetchone()==(350,)
            assert db.execute("SELECT count(*) FROM product WHERE origin IS NOT NULL AND price10 IS NOT NULL").fetchone()==(447,)
            assert db.execute("SELECT count(*) FROM domain_entry WHERE category='sanctuary'").fetchone()==(60,)
            assert db.execute("SELECT count(*) FROM domain_entry WHERE category='pet'").fetchone()==(67,)
            for category in ("pet","sanctuary","town_building","fish_species","event","tree_crop"):
                x=db.execute("SELECT count(*) FROM domain_entry WHERE category=?",(category,)).fetchone()[0]
                covered=db.execute("SELECT count(DISTINCT e.id) FROM domain_entry e JOIN domain_fact f ON e.id=f.entry_id WHERE e.category=?",(category,)).fetchone()[0]
                assert covered==x,(category,covered,x)
                print(category,covered,"/",x,"records with facts")
            print("Manufacturing batch values: 350/350 (9 scope-qualified standard tackle outputs).")
            print("Domain entries:",len(records(db,"domain_entry")),"domain facts:",len(records(db,"domain_fact")),"new facts:",len(records(db,"domain_fact")-records(old,"domain_fact")))
            print("Unknown pet field rows:",db.execute("SELECT entry_id,value FROM domain_fact WHERE field='unverified_fields' AND entry_id LIKE 'pet_%'").fetchall())
            print("Existing IDs, stock namespace, recipes and calibration unchanged.")
if __name__=="__main__":
    p=argparse.ArgumentParser()
    p.add_argument("--check",action="store_true")
    args=p.parse_args()
    if not args.check: apply(DB)
    check()
