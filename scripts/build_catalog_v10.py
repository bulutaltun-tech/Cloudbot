"""Cross-source economy and building audit; preserve v9."""
import argparse,shutil,sqlite3,tempfile
from pathlib import Path
ROOT=Path(__file__).resolve().parent
ASSETS=ROOT.parent/'app/src/main/assets/knowledge'
BASE=ASSETS/'farm_catalog_v9.sqlite'
DB=ASSETS/'farm_catalog_v10.sqlite'
DUTCH='https://www.hooidag.nl/'
def records(db,t):return set(db.execute(f'SELECT * FROM {t}'))
def apply(out):
    shutil.copyfile(BASE,out)
    with sqlite3.connect(out) as db:
        db.execute('PRAGMA foreign_keys=ON')
        db.execute('PRAGMA user_version=10')
        def source(key,url):
            assert url.startswith('https://')
            db.execute('INSERT OR IGNORE INTO source VALUES (?,?)',(key,url))
            assert db.execute('SELECT url FROM source WHERE id=?',(key,)).fetchone()==(url,)
            return key
        def put(id,field,v,unit,url):
            key=source('v10_'+id+'_'+field,url)
            db.execute('INSERT INTO domain_fact VALUES (?,?,?,?,?)',(id,field,str(v),unit,key))
        def replace(id,field,v,unit,url):
            old=db.execute('SELECT value,unit,source_id FROM domain_fact WHERE entry_id=? AND field=?',(id,field)).fetchone()
            if old:
                db.execute('INSERT INTO domain_fact VALUES (?,?,?,?,?)',(id,'v9_prior_'+field,*old))
                db.execute('DELETE FROM domain_fact WHERE entry_id=? AND field=?',(id,field))
            put(id,field,v,unit,url)
        def detail(id,food,hours,xp,price,levels,url):
            for f,v,u in [('purchase_currency','vouchers',''),('food_options_observed',food,'product_ids'),('wake_interval_reported',hours*3600,'seconds'),('wake_xp_reported',xp,'xp'),('voucher_cost_reported',price,'green,blue,purple,gold,chick'),('unlock_levels_reported',levels,'farm level')]:
                put(id,f,v,u,url)
        official='https://support.supercell.com/hay-day/de/articles/lures-nets-traps.html'
        machine_url='https://www.shootingspeed.com/productionBuildingsList/'
        s=source('v10_lure_workbench_build',machine_url)
        assert db.execute("SELECT build_coins,build_seconds,xp FROM machine WHERE id='lure_workbench'").fetchone()==(None,None,None)
        db.execute("UPDATE machine SET build_coins=0,build_seconds=0,xp=0,source_id=? WHERE id='lure_workbench'",(s,))
        db.execute("UPDATE machine_instance SET cost=0 WHERE machine_id='lure_workbench' AND ordinal=1")
        put('area_fishing_lake','lure_workbench_free',1,'boolean',official)
        put('area_fishing_lake','lure_workbench_no_repair',1,'boolean','https://www.hooidag.nl/visgebied/werkbank')
        put('area_fishing_lake','lure_workbench_build_seconds',0,'seconds',machine_url)
        put('area_fishing_lake','lure_workbench_build_xp',0,'xp',machine_url)
        # General dimensions do not apply to fixed-site buildings.
        put('area_fishing_lake','fixed_building_footprint_status','lure workbench, net maker, lobster pool and duck salon are fixed sites; no movable grid footprint','',machine_url)
        community='https://hayday.info/api/production-data'
        # Source snapshot fetched 2026-12-31. Store derived comparison evidence only, not the full source dataset.
        for f,v in [('audited_goods',348),('matching_level',346),('matching_unit_price',344),('matching_xp',344),('matching_normal_or_mastered_minutes',344)]:
            put('area_town','economy_crosscheck_'+f,v,'count',community)
        put('area_town','economy_snapshot_sha256','8bb215ecd5b690fc533f08c23d4fec86e85bbdd56401a6352dea65e241564b45','sha256',community)
        put('area_town','economy_crosscheck_scope','348/348 named matches, including Coffee alias; 1,378/1,392 field comparisons match; different versions and test cohorts possible','',community)
        for id,f,old,new in [
            ('onion_melt','unit_price','417','471'),
            ('plum','time_seconds','86400/None','97200'),
            ('peanut_butter_and_jelly_sandwich','unit_price','601','673'),
            ('bread','level','4','2'),
            ('silver_bar','xp','18','14'),('gold_bar','xp','21','18'),('platinum_bar','xp','24','21'),
            ('honey_peanuts','unit_price','468','540'),('peanut_noodles','unit_price','597','669'),
            ('winter_stew','time_seconds','8400/7140','14400'),('chili_pepper','xp','7','4'),
            ('chili_fudge','time_seconds','10200/8700','8640'),('honeycomb','time_seconds','0/None','2100'),
            ('chicken_feed','level','2','3')]:
            db.execute('INSERT INTO catalog_discrepancy VALUES (?,?,?,?)',(id,'hayday_info_'+f,old,new))
        # Individual source matches for historical test cohort; preserve normal default prices.
        beta='https://www.reddit.com/r/HayDay/comments/1o7ad2k/i_am_hallucinating_more_than_one_beta_testing_arm/'
        for id,old,new in [('honey_peanuts',4680,5400),('peanut_butter_and_jelly_sandwich',6012,6732),('peanut_noodles',5976,6696),('snack_mix',3096,7776),('chocolate_pie',5148,5868),('peanut_butter_milkshake',6192,6228),('fried_candy_bar',6588,7308)]:
            if db.execute('SELECT 1 FROM product WHERE id=?',(id,)).fetchone():
                db.execute('INSERT INTO catalog_discrepancy VALUES (?,?,?,?)',(id,'reported_2025_beta_price10',str(old),str(new)))
                put('area_town','reported_2025_beta_price10_'+id,f'{old}/{new}','coins per 10 (baseline/test cohort)',beta)
        put('area_town','price_cohort_warning','Reported 2025 test cohort had different shop prices. Do not assume the test price applies to every farm today.','',beta)
        for id,m in [('plum',1620),('cherry',1620),('raspberry',1080),('mango',1920),('olive',1440),('orange',1860),('coconut',2160),('apple',960),('peach',1800),('banana',1620),('coffee_bean',1500),('lemon',1740),('blackberry',1920),('guava',2040),('cacao',2040)]:
            put('orchard_'+id,'growth_minutes_hayday_info',m,'minutes',community)
        put('farm_animal_honey_bee','honeycomb_collection_time_report',2100,'seconds (approximate)','https://w.atwiki.jp/hayday_wiki/pages/1815.html')
        put('farm_animal_honey_bee','collection_time_distance_dependency','community reports ~30–35 min; nectar bush distance may affect timing','','https://hayday-forum.de/lexicon/entry/733-honigwabe/')
        # Independent source confirms the tier progression, its 703 total, and the level cap.
        town='https://www.reddit.com/r/HayDay/comments/1nhz5y2/'
        for id, in db.execute("SELECT id FROM domain_entry WHERE category='town_building'"):
            put(id,'total_per_material_corroborated',703,'count',town)
            if id in ('town_building_gift_shop','town_building_beach_caf'):
                put(id,'earlier_741_report_assessment','703 is corroborated by 37 consecutive paid levels and independent town-wide totals; retain 741 as contradictory historical source','',town)
        for f,v,u in [('handcar_repair_cost_recheck',20000,'coins'),('handcar_repair_time_recheck',300,'seconds')]:
            put('area_town',f,v,u,'https://w.atwiki.jp/hayday_wiki/pages/1828.html')
        video='https://www.youtube.com/watch?v=0k4wFj6VuQM'
        for id in ('pet_blue_hoglet','pet_apricot_hoglet'):
            put(id,'hoglet_family_video_corroboration','creator reports egg, 80 XP and six-hour wake cycle at 6:23–6:34; family-level evidence','',video)
        for id in ('sanctuary_black_rhino','sanctuary_indian_rhino','sanctuary_black_rhino_calf','sanctuary_indian_rhino_calf'):
            put(id,'release_confirmed_in_game_book','creator reports both adult and both calf entries at 11:13–11:32','',video)
            # Speculation is not a confirmed food value and is never used to drive a decision.
            put(id,'food_candidate_unverified','wheat bundle suggested by player; no measured species-specific feeding evidence','',
                'https://hayday-forum.de/thread/154278-neues-im-november-2026/?postID=1128242')
def check():
    with tempfile.TemporaryDirectory() as tmp:
        replay=Path(tmp)/'replay.sqlite';apply(replay)
        with sqlite3.connect(BASE) as old,sqlite3.connect(DB) as db,sqlite3.connect(replay) as exp:
            assert db.execute('PRAGMA integrity_check').fetchone()==('ok',)
            assert not db.execute('PRAGMA foreign_key_check').fetchall()
            assert db.execute('PRAGMA user_version').fetchone()==(10,)
            for t in ('product','ingredient','acquisition_requirement','calibration'):
                assert records(db,t)==records(old,t),t
            for t in ('source','domain_entry','domain_fact','machine','machine_instance','catalog_discrepancy'):assert records(db,t)==records(exp,t),t
            assert records(old,'catalog_discrepancy')<=records(db,'catalog_discrepancy')
            assert db.execute("SELECT count(*) FROM catalog_discrepancy WHERE field LIKE 'hayday_info_%'").fetchone()==(14,)
            assert db.execute("SELECT build_coins,build_seconds,xp FROM machine WHERE id='lure_workbench'").fetchone()==(0,0,0)
            for t,filter_ in [('machine',"id <> 'lure_workbench'"),('machine_instance',"machine_id <> 'lure_workbench'")]:
                assert set(db.execute(f'SELECT * FROM {t} WHERE {filter_}'))==set(old.execute(f'SELECT * FROM {t} WHERE {filter_}'))
            assert db.execute("SELECT count(*) FROM machine WHERE build_coins IS NULL OR build_seconds IS NULL OR xp IS NULL").fetchone()==(0,)
            assert records(old,'source')<=records(db,'source')
            assert records(old,'domain_entry')<=records(db,'domain_entry')
            now=records(db,'domain_fact')
            for id,field,v,u,src in records(old,'domain_fact'):
                assert (id,field,v,u,src) in now or (id,'v9_prior_'+field,v,u,src) in now
            assert db.execute("SELECT count(*) FROM domain_entry WHERE category='pet'").fetchone()==(67,)
            assert db.execute("SELECT count(*) FROM domain_entry WHERE id NOT IN (SELECT entry_id FROM domain_fact)").fetchone()==(0,)
            required=('food_options_observed','wake_interval_reported','wake_xp_reported','voucher_cost_reported','unlock_levels_reported')
            missing=[(id,[f for f in required if not db.execute('SELECT 1 FROM domain_fact WHERE entry_id=? AND field=?',(id,f)).fetchone()]) for id, in db.execute("SELECT id FROM domain_entry WHERE category='pet'")]
            missing=[r for r in missing if r[1]]
            assert not missing,missing
            assert db.execute("SELECT count(*) FROM domain_fact WHERE field='unverified_fields' AND entry_id LIKE 'sanctuary_%'").fetchone()==(4,)
            print('Pet fields present: 335/335; missing tracked fields:',missing)
            print('Domain entries:',len(records(db,'domain_entry')),'facts:',len(now),'new rows:',len(now-records(old,'domain_fact')))
            print('All 253 domain entries have facts; 350 products and stock/calibration unchanged. Prior observations retained.')
if __name__=='__main__':
    parser=argparse.ArgumentParser();parser.add_argument('--check',action='store_true');args=parser.parse_args()
    if not args.check:apply(DB)
    check()
