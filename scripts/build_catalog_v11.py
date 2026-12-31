"""Offline, attributable v11 audit; immutable v10 base and replay checks."""
import argparse
import shutil
import sqlite3
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent
ASSETS = ROOT.parent / 'app/src/main/assets/knowledge'
BASE = ASSETS / 'farm_catalog_v10.sqlite'
DB = ASSETS / 'farm_catalog_v11.sqlite'
JP = 'https://w.atwiki.jp/hayday_wiki/pages/'
# Independent comparison of existing facts with Japanese reference; no source prose copied.
# id, max price per ten, XP per fruit, plant cost, clearing XP
ORCHARDS = [
    ('apple',396,7,160,5), ('raspberry',468,9,220,4), ('cherry',684,13,410,5),
    ('blackberry',828,16,530,4), ('blueberry',828,16,550,4), ('cacao',864,16,550,5),
    ('coffee_bean',648,12,375,4), ('olive',828,17,620,4), ('lemon',936,18,670,4),
    ('orange',972,19,720,4), ('peach',1008,20,750,4), ('banana',1044,20,800,4),
    ('plum',828,16,600,4), ('mango',1008,20,770,4), ('coconut',1080,21,810,4),
    ('guava',1116,22,860,4), ('pomegranate',1116,22,910,4),
]
RHINOS = ('black_rhino','indian_rhino','black_rhino_calf','indian_rhino_calf')
FISH_REPORT = 'https://www.reddit.com/r/HayDay/comments/1ywh0jd/40_fishing_booster_is_a_scam/'
FISH_BOOK = 'https://support.supercell.com/hay-day/en/articles/fishing-book-2.html'
JAN = 'https://www.youtube.com/watch?v=TTz9VIanoWs'
def records(db, table):
    return set(db.execute(f'SELECT * FROM {table}'))

def apply(out):
    shutil.copyfile(BASE, out)
    with sqlite3.connect(out) as db:
        db.execute('PRAGMA foreign_keys=ON')
        db.execute('PRAGMA user_version=11')
        def put(id, field, value, unit, url):
            key = 'v11_' + id + '_' + field
            assert url.startswith('https://')
            db.execute('INSERT INTO source VALUES (?,?)',(key,url))
            db.execute('INSERT INTO domain_fact VALUES (?,?,?,?,?)',(id,field,str(value),unit,key))
        def get(id,field):
            return db.execute('SELECT value FROM domain_fact WHERE entry_id=? AND field=?',(id,field)).fetchone()[0]
        # 17 x 5 comparisons. Add full-lifecycle XP as a distinct value, not harvest XP.
        for item,price,xp,cost,clear in ORCHARDS:
            id = 'orchard_' + item
            assert db.execute('SELECT price10,xp_min,xp_max FROM product WHERE id=?',(item,)).fetchone() == (price,xp,xp)
            assert tuple(int(get(id,f)) for f in ('plant_cost','xp_per_fruit','total_harvest_xp','clearing_xp')) == (cost,xp,xp*13,clear)
            put(id,'max_sale_price10_jp_recheck',price,'coins per 10',JP+'34.html')
            put(id,'lifetime_xp_including_clearing',xp*13+clear,'xp',JP+'1789.html')
        put('area_town','orchard_price_xp_audit','85/85 checks match: 17 sale prices per ten, plant prices, harvest XP per fruit, lifetime harvest XP and clearing XP; source table dated 2025-08-11, not a live test','',JP+'34.html')
        # Confirmed species existence is not confirmation of feeding data.
        for name in RHINOS:
            id = 'sanctuary_' + name
            assert get(id,'unverified_fields') == 'food,interval,xp'
            put(id,'species_release_jp_recheck','adult forms reported for November; calves for December; care statistics unavailable','',JP+'1.html')
        put('pet_fjord_pony','voucher_level_independent_recheck','level 52; 10 green, 15 blue, 20 purple, 5 gold vouchers; no individual timing stated','','https://hayday-forum.de/thread/151167-sommer-update-juni-2025/?postID=1078153')
        put('pet_fjord_pony','individual_interval_audit','no individual measured interval in release video; retain family-level 6h report','','https://www.youtube.com/watch?v=qzRglgpQKsY')
        for id in ('pet_huacaya_cria','pet_suri_cria'):
            put(id,'care_conflict_recheck','creator report supports existing lower XP and voucher counts; conflicting Dutch report retained pending current game test','','https://vortexgaming.io/en/postdetail/1204006')
        put('pet_husky_puppy','care_conflict_recheck','current Dutch listing still reports 35 XP; launch video summary reports 50 XP; current measured value unresolved','','https://www.hooidag.nl/puppy')
        # Recheck current fish only. Keep prior 10 separately reported bronze values.
        for name,value in [('green_sunfish',57),('sockeye_salmon',62)]:
            id='fish_'+name
            assert int(get(id,'skill_unlock_platinum_reported')) == value
            put(id,'platinum_unlock_additional_player_report',value,'fishing level (player reported)',FISH_REPORT)
        assert int(get('fish_white_catfish','skill_unlock_bronze_reported')) == 66
        put('fish_white_catfish','bronze_unlock_additional_player_report',66,'fishing level (player reported)','https://www.reddit.com/r/HayDay/comments/1ylakkr/fishing_is_often_impossible/')
        put('area_fishing_lake','current_species_official_recheck',43,'species',FISH_BOOK)
        put('area_fishing_lake','medal_first_catch_diamonds','1,2,3,4','bronze,silver,gold,platinum',FISH_BOOK)
        put('area_fishing_lake','current_skill_threshold_audit','172/172 current reported thresholds; 12 matching additional observations overall (10 bronze, 2 platinum); no full official individual thresholds','',FISH_BOOK)
        # Economy discrepancies: preserve prior source fields instead of treating alternate tutorial/balance values as universal.
        for id,field,value,page in [
            ('bread','level',2,'1442'),('chicken_feed','level',3,'409'),
            ('silver_bar','xp',18,'485'),('gold_bar','xp',21,'486'),('platinum_bar','xp',24,'487'),
            ('chili_pepper','xp',7,'1464'),('winter_stew','normal_seconds',8400,'697'),
            ('chili_fudge','mastered_seconds',8640,'688')]:
            put('area_town',f'jp_recheck_{id}_{field}',value,field,JP+page+'.html')
        for id,v in [('silver_bar',14),('gold_bar',18),('platinum_bar',21)]:
            put('area_town',f'alternate_{id}_xp',v,'xp','https://haydayencyclopedia.weebly.com/smelter.html')
        put('area_town','bread_chicken_feed_unlock_conflict','Japanese reference and second building index report bread 2 and feed 3, v10 4 and 2; tutorial versions differ; keep defaults pending observed farm','', 'https://ogdashboard.com/hayday/buildings')
        put('area_town','onion_melt_alternate_price',471,'coins per single item','https://www.shootingspeed.com/goodsList/onion-melt/')
        put('area_town','pbj_price_recheck',601,'coins per single item','https://www.shootingspeed.com/goodsList/peanut-butter-and-jelly-sandwich/')
        # Preview observations are stamped and never converted to active event values.
        put('event_tiny_scale_preview','january_announcement_recheck','January 2027 preview; not a current event on 2026-12-31','',JP+'1950.html')
        for id,value in [
            ('event_tiny_scale_preview','late January planned; fishing medals earn points'),
            ('event_county_fair','two fairs planned; winter tree collection'),
            ('event_design_festival','two festivals planned'),
            ('event_neighborhood_nurture','igloo themed group event planned'),
            ('event_valley','Slovak hut decoration planned')]:
            put(id,'january_2027_preview',value,'announcement only',JAN)
        put('area_town','event_snapshot_status','January notices reviewed 2026-12-31; exact schedule, reward thresholds and per-farm availability are dynamic','',JP+'1950.html')

def check():
    with tempfile.TemporaryDirectory() as tmp:
        replay=Path(tmp)/'replay.sqlite'
        apply(replay)
        with sqlite3.connect(BASE) as old, sqlite3.connect(DB) as db, sqlite3.connect(replay) as expected:
            assert db.execute('PRAGMA integrity_check').fetchone()==('ok',)
            assert not db.execute('PRAGMA foreign_key_check').fetchall()
            assert db.execute('PRAGMA user_version').fetchone()==(11,)
            for table in ('product','machine','machine_instance','ingredient','acquisition_requirement','calibration','catalog_discrepancy','domain_entry'):
                assert records(db,table)==records(old,table),table
            for table in ('source','domain_fact'):
                assert records(old,table)<=records(db,table)
                assert records(db,table)==records(expected,table)
            fish=list(db.execute("SELECT id FROM domain_entry WHERE category='fish_species'"))
            live=[]; preview=[]
            for id, in fish:
                facts=dict(db.execute('SELECT field,value FROM domain_fact WHERE entry_id=?',(id,)))
                target=preview if 'January 2027' in facts['availability_status'] else live
                target.append(facts)
                assert all(1<=int(facts[f'skill_unlock_{tier}_reported'])<=100 for tier in ('bronze','silver','gold','platinum'))
            assert (len(live),len(preview))==(43,5)
            assert sum('bronze_unlock_independent_player_report' in f for f in live)==10
            assert sum('platinum_unlock_additional_player_report' in f for f in live)==2
            assert not any('platinum_unlock_additional_player_report' in f for f in preview)
            assert db.execute("SELECT count(*) FROM domain_fact WHERE field='lifetime_xp_including_clearing'").fetchone()==(17,)
            assert db.execute("SELECT count(*) FROM domain_fact WHERE entry_id LIKE 'sanctuary_%rhino%' AND field='unverified_fields' AND value='food,interval,xp'").fetchone()==(4,)
            print('Catalog v11: 85/85 orchard comparisons; 17 lifetime XP fields; 43 current fish, 5 previews; 12/172 skill thresholds with additional matching reports; 12 rhino fields still unknown.')
            print('Domain entries:',len(records(db,'domain_entry')),'facts:',len(records(db,'domain_fact')),'added:',len(records(db,'domain_fact')-records(old,'domain_fact')))
if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('--check',action='store_true')
    if not parser.parse_args().check:
        apply(DB)
    check()
