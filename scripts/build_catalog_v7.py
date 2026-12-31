"""Additional source-attributed research; no automation or inventory changes."""
import argparse,csv,shutil,sqlite3,tempfile
from pathlib import Path

ROOT=Path(__file__).resolve().parent
ASSETS=ROOT.parent/'app/src/main/assets/knowledge'
BASE=ASSETS/'farm_catalog_v6.sqlite'
DB=ASSETS/'farm_catalog_v7.sqlite'
OFF='https://support.supercell.com/hay-day/en/articles/'
FISH=OFF+'fishing-book-2.html'
SHEET='https://docs.google.com/spreadsheets/d/1mQs39uk-WHs36tKlGQnLHtXKsQ4hZqwBzKe0ltw7ldY/edit?usp=sharing'
LEVELS='https://www.reddit.com/r/HayDay/comments/1ygeue2/locked_fish/'
JAN='https://www.reddit.com/r/HayDayCentral/comments/1ywiamw/news_updates_freebies_january_2027/'
VIS=OFF+'town-visitors-2.html'
HUN='https://www.haydaymagyarul.hu/latogatok/'
RUS='https://fermopedia.su/data/%D0%96%D0%B8%D0%B2%D0%BE%D1%82%D0%BD%D1%8B%D0%B5'
TREES='https://haydaycalculator.shootingspeed.com/treesAndBushesList/'
ALP='https://vortexgaming.io/en/postdetail/1204006'
def records(db,t):return set(db.execute(f'SELECT * FROM {t}'))
def rows():
    with (ROOT/'catalog/v7_fishing.psv').open(encoding='utf-8') as f:
        return [r for r in csv.reader(f,delimiter='|') if r and not r[0].startswith('#')]
def apply(out):
    shutil.copyfile(BASE,out)
    with sqlite3.connect(out) as db:
        db.execute('PRAGMA foreign_keys=ON')
        db.execute('PRAGMA user_version=7')
        def source(key,url):
            assert url.startswith('https://')
            db.execute('INSERT OR IGNORE INTO source VALUES (?,?)',(key,url))
            assert db.execute('SELECT url FROM source WHERE id=?',(key,)).fetchone()==(url,)
            return key
        def put(id,field,value,unit,url):
            key=source('v7_'+id+'_'+field,url)
            db.execute('INSERT INTO domain_fact VALUES (?,?,?,?,?)',(id,field,str(value),unit,key))
        def facts(id,rows,url):
            for f,v,u in rows:put(id,f,v,u,url)
        def supersede(id,field,value,unit,url):
            old=db.execute('SELECT value,unit,source_id FROM domain_fact WHERE entry_id=? AND field=?',(id,field)).fetchone()
            if old:
                db.execute('INSERT INTO domain_fact VALUES (?,?,?,?,?)',(id,'v6_prior_'+field,*old))
                db.execute('DELETE FROM domain_fact WHERE entry_id=? AND field=?',(id,field))
            put(id,field,value,unit,url)
        # Community spreadsheet distinguishes the numbered December book from five January preview rows.
        oldids={r[0] for r in db.execute("SELECT id FROM domain_entry WHERE category='fish_species'")}
        fish=rows()
        assert len(fish)==48 and len({r[0] for r in fish})==48
        assert {r[0] for r in fish if r[2]=='december_list'}==oldids
        secondary={'fish_bitterling':41,'fish_quillback':48,'fish_speckled_dace':54,'fish_goldfish':60,'fish_white_catfish':66,'fish_perch':72,'fish_lake_whitefish':78,'fish_salmon':84,'fish_black_bullhead':90,'fish_red_tailed_catfish':95}
        for id,name,status,b,s,g,p,rarity,xp,fxp,wmin,wmax in fish:
            levels=[int(x) for x in (b,s,g,p)]
            assert levels==sorted(levels) and all(1<=x<=100 for x in levels)
            assert rarity in {'Common','Uncommon','Rare','Epic','Legendary'}
            assert 0<int(wmin)<=int(wmax)
            if status=='january_preview':
                sid=source('v7_entry_'+id,JAN)
                db.execute('INSERT INTO domain_entry VALUES (?,?,?,?,NULL,?)',(id,'fish_species',name+' (January preview)',None,sid))
                put(id,'availability_status','announced for January 2027; not verified live on 31 December', '',JAN)
            else:
                put(id,'availability_status','numbered in December 2026 community Fishing Book list','',SHEET)
                supersede(id,'current_fishing_skill_requirement',b,'fishing level (community reported)',SHEET)
            facts(id,[
                ('skill_unlock_bronze_reported',b,'fishing level'),('skill_unlock_silver_reported',s,'fishing level'),
                ('skill_unlock_gold_reported',g,'fishing level'),('skill_unlock_platinum_reported',p,'fishing level'),
                ('rarity_reported',rarity,''),('current_farm_xp_reported',xp,'xp'),
                ('fishing_skill_xp_reported',fxp,'xp'),('weight_min_reported',wmin,'source weight units'),('weight_max_reported',wmax,'source weight units')],SHEET)
            if id in secondary:
                assert levels[0]==secondary[id]
                put(id,'bronze_unlock_independent_player_report',b,'fishing level',LEVELS)
        supersede('area_fishing_lake','new_species_list_status','43 numbered December species plus 5 announced January 2027 previews; community thresholds recorded separately from official mechanics','',SHEET)
        facts('area_fishing_lake',[('official_published_species_count',43,'species'),
                  ('weight_reward_bronze',1,'diamonds'),('weight_reward_silver',2,'diamonds'),
                  ('weight_reward_gold',3,'diamonds'),('weight_reward_platinum',4,'diamonds')],FISH)
        put('area_fishing_lake','new_fish_announced_for_january',5,'species',JAN)
        # All ten named townspeople share the core official service rules; not a fixed per-character order list.
        visitors=list(db.execute("SELECT id FROM domain_entry WHERE category='town_visitor' ORDER BY id"))
        assert len(visitors)==10
        for id, in visitors:
            facts(id,[('service_buildings_min',1,'count'),('service_buildings_max',3,'count'),
                      ('requested_product_types_max',4,'count'),('request_basis','farm level and unlocked production buildings',''),
                      ('all_requested_items_required',1,'boolean'),('completion_reward_types','tools,upgrade materials,expansion materials',''),
                      ('service_request_selection','variable; observe current request','')],VIS)
            facts(id,[('character_in_town_list',1,'boolean'),('personal_train_service_buildings',1,'count'),
                      ('sanctuary_extra_gift_condition','visitor wants an available sanctuary animal','')],HUN)
        # Three previously detail-free animal records.
        facts('farm_animal_fish',[('product_item','fish_fillet','product_id'),('standard_net_yield',3,'fillets'),('mystery_net_yield_min',4,'fillets'),('mystery_net_yield_max',6,'fillets')],OFF+'catching-trapping.html')
        put('farm_animal_fish','catching_xp_type','farm XP and fishing skill XP','','https://support.supercell.com/hay-day/tr/articles/about-fishing-area-2.html')
        put('farm_animal_fish','lure_catch_yield_reported',1,'fillet',RUS)
        facts('farm_animal_honey_bee',[('product_item','honeycomb','product_id'),('hive_collect_yield',1,'honeycomb'),('max_hives_reported',4,'hives')],'https://filmot.com/sidebyside/ZhwV1LHMIl4/en/fr/English/French/Hay%2BDay%3A%2BIntroducing%2Bthe%2BBees')
        facts('farm_animal_honey_bee',[('nectar_per_bee_per_minute_reported',1,'nectar'),('hive_capacity_reported',100,'nectar'),('harvest_duration_depends_on_bees',1,'boolean')],RUS)
        facts('farm_animal_squirrel',[('product_item','peanut','product_id'),('harvest_yield_reported',1,'peanut'),('harvest_interval_reported',18000,'seconds')],RUS)
        facts('farm_animal_squirrel',[('squirrel_purchase_cost_reported',4000,'coins'),('distance_affects_online_harvest',1,'boolean')],'https://progameguides.com/hay-day/how-to-harvest-peanuts-in-hay-day')
        put('farm_animal_squirrel','first_house_cost_reported',45000,'coins','https://hayday-forum.de/lexicon/entry/1449-update-2020-06-29/')
        # Resolved pet unlocks: independent community lists; retain contrary older source.
        put('pet_calico_kitten','unlock_levels_reported','56','farm level','https://haydayencyclopedia.weebly.com/cats--kittens.html')
        put('pet_calico_kitten','unlock_level_independent_report',56,'farm level',RUS)
        supersede('pet_calico_kitten','unverified_fields','none among five tracked fields; verify live shop','',RUS)
        put('pet_malamute_puppy','unlock_levels_reported','50','farm level',RUS)
        put('pet_malamute_puppy','unlock_level_second_report',50,'farm level','https://cocmap.com/de/hay-day/unit/MalamutePuppy')
        supersede('pet_malamute_puppy','unverified_fields','xp,price','',RUS)
        for id in ('pet_huacaya_alpaca','pet_suri_alpaca'):
            put(id,'wake_interval_indirect_report',21600,'seconds (family observation)',ALP)
            put(id,'interval_evidence_status','article about baby alpacas also describes alpaca feeding; adult-specific timing needs observation','',ALP)
        for id in ('pet_hyacinth_macaw','pet_blue_and_gold_macaw'):
            put(id,'purchase_currency_specific','chick vouchers and other vouchers','','https://vortexgaming.io/en/postdetail/549394')
        # Additional independent source for all orchard entries; conflicting reports remain visible.
        tree_times={'apple':960,'banana':1620,'blackberry':1800,'blueberry':2040,'cacao':2190,
                    'cherry':1620,'coconut':2160,'coffee_bean':1440,'guava':2080,'lemon':1740,
                    'mango':2040,'olive':1440,'orange':1860,'peach':1800,'plum':1500,'pomegranate':1620,'raspberry':1080}
        assert len(tree_times)==17
        for id,value in tree_times.items():
            put('orchard_'+id,'growth_minutes_calculator_index',value,'minutes',TREES)
        put('orchard_cacao','growth_minutes_calculator_detail',2040,'minutes','https://haydaycalculator.shootingspeed.com/treesAndBushesList/cacao-tree/')
        for id in ('gift_shop','beach_caf'):
            put('town_building_'+id,'tier_total_interpretation','1+2+...+37=703; 741 corresponds to 1+...+38; source total contradicts level cap, cannot verify live pricing','', 'https://hayday-forum.de/lexicon/entry/689-geb%C3%A4ude/')
        # Preview not live. Avoid inventing precise release dates, costs or recipes.
        for id,name,description in [('event_tiny_scale_preview','Tiny Scale (January preview)','points based on fishing medals; availability not verified'),('feature_supply_shed_preview','Supply Shed (limited future test)','fertilizer for crops and batteries for production; exact recipes and timing unverified')]:
            sid=source('v7_entry_'+id,JAN)
            db.execute('INSERT INTO domain_entry VALUES (?,?,?,?,NULL,?)',(id,'event' if id.startswith('event_') else 'upcoming_feature',name,None,sid))
            put(id,'availability_status','upcoming preview, not live verified','',JAN)
            put(id,'reported_feature',description,'',JAN)
def check():
    with tempfile.TemporaryDirectory() as tmp:
        replay=Path(tmp)/'replay.sqlite';apply(replay)
        with sqlite3.connect(BASE) as old,sqlite3.connect(DB) as db,sqlite3.connect(replay) as exp:
            assert db.execute('PRAGMA integrity_check').fetchone()==('ok',)
            assert not db.execute('PRAGMA foreign_key_check').fetchall()
            assert db.execute('PRAGMA user_version').fetchone()==(7,)
            for t in ('product','machine','machine_instance','ingredient','acquisition_requirement','calibration','catalog_discrepancy'):
                assert records(db,t)==records(old,t),t
            for t in ('source','domain_entry','domain_fact'):assert records(db,t)==records(exp,t),t
            assert records(old,'source')<=records(db,'source')
            assert records(old,'domain_entry')<=records(db,'domain_entry')
            now=records(db,'domain_fact')
            for id,field,val,unit,src in records(old,'domain_fact'):
                assert (id,field,val,unit,src) in now or (id,'v6_prior_'+field,val,unit,src) in now
            assert db.execute("SELECT count(*) FROM product WHERE kind='manufactured' AND batch_output IS NOT NULL").fetchone()==(350,)
            assert db.execute("SELECT count(*) FROM domain_entry WHERE category='fish_species'").fetchone()==(48,)
            for f in ('bronze','silver','gold','platinum'):
                assert db.execute("SELECT count(*) FROM domain_fact WHERE field=?",(f'skill_unlock_{f}_reported',)).fetchone()==(48,)
            assert db.execute("SELECT count(*) FROM domain_fact WHERE field='bronze_unlock_independent_player_report'").fetchone()==(10,)
            assert db.execute("SELECT count(*) FROM domain_entry WHERE id NOT IN (SELECT entry_id FROM domain_fact)").fetchone()==(0,)
            print('Domain entries:',len(records(db,'domain_entry')),'facts:',len(now),'new rows:',len(now-records(old,'domain_fact')))
            print('All domain entries contain reference facts. Fish: 43 December + 5 January previews; 192 reported skill thresholds; ten independently matched bronze thresholds.')
            print('Product IDs, prices, recipes, batch outputs, calibration and inventory namespace unchanged. Prior observations retained.')
if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('--check',action='store_true');args=p.parse_args()
    if not args.check:apply(DB)
    check()
