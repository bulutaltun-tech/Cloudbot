"""Source-attributed catalog corrections, replayed from the immutable v11."""
import argparse
import shutil
import sqlite3
import tempfile
from pathlib import Path

ASSETS = Path(__file__).resolve().parents[1] / 'app/src/main/assets/knowledge'
BASE = ASSETS / 'farm_catalog_v11.sqlite'
DB = ASSETS / 'farm_catalog_v12.sqlite'
FISH = 'https://www.reddit.com/r/HayDay/comments/1ylakkr/fishing_is_often_impossible/'
CATFISH = 'https://www.reddit.com/r/HayDay/comments/1wz2ek2/redtailed_catfish_change/'
FISH2 = 'https://www.reddit.com/r/HayDay/comments/1x7wkyd/fishing/'
OG = 'https://ogdashboard.com/hayday/buildings'
GIGA = 'https://www.giga.de/entertainment/hay-day-alle-gebaeude-level-und-kosten--01J4SAVQ629DHTV04KV5NT9Z17'
GIFT = 'https://www.nighthawkfarms.nl/temporary-machines.php'
HELPERS = 'https://hayday-forum.de/thread/154381-sammelbuch-dekorationssammlungen-dezember-2026/'
EVENT_TIMES = 'https://www.reddit.com/r/HayDay/comments/1ynayri/changes_to_production_times_for_gift_wrapping/'
SPOTS = [('bitterling','Spot 6',4),('coho_salmon','Spot 2',1),('golden_trout','Spot 3',7),('quillback','Spot 12',5),('salmon','Spot 8',15),('red_tailed_catfish','Spots 9/13/14',14)]
LEVELS = [('product','bread',4,2),('product','chicken_feed',2,3),('machine','bakery',4,2),('machine','feed_mill',2,3)]
RECIPES = {
    'round':'seasonal_train_gift:1,brown_sugar:1,indigo:6',
    'pinecone':'seasonal_snow_gift:1,brown_sugar:1,corn_bread:1',
    'red':'seasonal_gloves:1,brown_sugar:1,bacon:1',
    'yellow':'seasonal_outdoor_decorations:1,white_sugar:1,mussel_meat:2',
    'frost':'seasonal_festive_bells:1,white_sugar:1,blue_sweater:1',
    'bag':'seasonal_toy_soldiers:1,white_sugar:1,fish_fillet:3',
}
def apply(out):
    shutil.copyfile(BASE,out)
    with sqlite3.connect(out) as db:
        db.execute('PRAGMA foreign_keys=ON')
        db.execute('PRAGMA user_version=12')
        def put(id,field,value,unit,url):
            key='v12_'+id+'_'+field
            db.execute('INSERT INTO source VALUES (?,?)',(key,url))
            db.execute('INSERT INTO domain_fact VALUES (?,?,?,?,?)',(id,field,str(value),unit,key))
        def replace(id,field,old,new,url):
            row=db.execute('SELECT value,unit,source_id FROM domain_fact WHERE entry_id=? AND field=?',(id,field)).fetchone()
            assert row[0]==old,(id,field,row)
            db.execute('UPDATE domain_fact SET field=? WHERE entry_id=? AND field=?',('v12_prior_'+field,id,field))
            put(id,field,new,row[1],url)
        for name,old,new in SPOTS:
            replace('fish_'+name,'community_spot_observation',old,'Spot '+str(new),FISH)
        id='fish_red_tailed_catfish'
        replace(id,'event_only','1','0',CATFISH)
        replace(id,'other_lure','Red Lure','-',CATFISH)
        put(id,'october_2026_change_confirmation','year-round, green lure only; spot 14; event-sized circle retained','',FISH2)
        # Multiple standard unlock references agree; retain historical variants in provenance.
        for table,id,old,new in LEVELS:
            assert db.execute(f'SELECT level FROM {table} WHERE id=?',(id,)).fetchone()==(old,)
            db.execute(f'UPDATE {table} SET level=? WHERE id=?',(new,id))
            put('area_town',id+'_standard_unlock_level',new,'farm level',OG)
            put('area_town',id+'_prior_unlock_level',old,'farm level','https://hayday.fandom.com/wiki/Production_Buildings_List' if table=='machine' else 'https://hayday.fandom.com/wiki/Goods_List')
            if table=='machine':
                assert db.execute('SELECT level FROM machine_instance WHERE machine_id=? AND ordinal=1',(id,)).fetchone()==(old,)
                db.execute('UPDATE machine_instance SET level=? WHERE machine_id=? AND ordinal=1',(new,id))
        put('area_town','standard_machine_unlock_crosscheck','bakery 2; first feed mill 3; second feed mill 12; standard reported unlocks, tutorial cohort not tested','',GIGA)
        # Event snapshot data only; no changes to permanent products or inventory.
        id='event_seasonal_creatures'
        put(id,'dec_2026_gift_station_window_reported','2026-12-09/2027-01-01','reported schedule; check in game',GIFT)
        put(id,'dec_2026_gift_station_normal_time',1800,'seconds',EVENT_TIMES)
        put(id,'dec_2026_gift_station_one_star_time_reported',1440,'seconds',EVENT_TIMES)
        put(id,'dec_2026_gift_station_three_star_preview',360,'seconds; preview only',GIFT)
        put(id,'dec_2026_gift_station_slot_costs','20,32,44,56,68,80,92','diamonds slots 3-9',GIFT)
        for name,recipe in RECIPES.items():
            put(id,'dec_2026_gift_recipe_'+name,recipe,'ingredient_id:quantity; community snapshot',GIFT)
        for name,task in [
            ('donkey','harvest field crops'),('retriever_puppy','complete truck orders'),
            ('rabbit','serve farm visitors'),('rudolph_donkey','feed farm animals'),
            ('sleepy_owl','fill boat crates'),('pinscher_puppy','mine explosives'),
            ('squirrel','feed pets'),('malamute','harvest sugarcane'),
            ('snowman_husky','collect sugar mill products'),('elf_husky','collect gift station gifts')]:
            put(id,'dec_2026_helper_'+name,task,'reported spawn task',HELPERS)

def check():
    with tempfile.TemporaryDirectory() as tmp:
        replay=Path(tmp)/'replay.sqlite'
        apply(replay)
        with sqlite3.connect(BASE) as old,sqlite3.connect(DB) as db,sqlite3.connect(replay) as expected:
            assert db.execute('PRAGMA integrity_check').fetchone()==('ok',)
            assert not db.execute('PRAGMA foreign_key_check').fetchall()
            assert db.execute('PRAGMA user_version').fetchone()==(12,)
            def rows(c,t): return set(c.execute(f'SELECT * FROM {t}'))
            for t, in old.execute("SELECT name FROM sqlite_master WHERE type='table'"):
                assert rows(db,t)==rows(expected,t),t
                if t not in ('product','machine','machine_instance','source','domain_fact'):
                    assert rows(old,t)==rows(db,t),t
            for table,num in [('product',2),('machine',2),('machine_instance',2)]:
                assert len(rows(old,table)-rows(db,table))==num
                assert len(rows(db,table)-rows(old,table))==num
            assert rows(old,'source')<=rows(db,'source')
            assert len(rows(old,'domain_fact')-rows(db,'domain_fact'))==8
            assert db.execute("SELECT count(*) FROM domain_fact WHERE field LIKE 'v12_prior_%'").fetchone()==(8,)
            for name,_,spot in SPOTS:
                assert db.execute("SELECT value FROM domain_fact WHERE entry_id=? AND field='community_spot_observation'",('fish_'+name,)).fetchone()==('Spot '+str(spot),)
            assert db.execute("SELECT count(*) FROM domain_fact WHERE field LIKE 'dec_2026_gift_recipe_%'").fetchone()==(6,)
            assert db.execute("SELECT count(*) FROM domain_fact WHERE field LIKE 'dec_2026_helper_%'").fetchone()==(10,)
            for table in ('product','machine','machine_instance','ingredient','domain_entry','domain_fact'):
                print(table,len(rows(db,table)))
            print('v12: 14 corrected existing values, 6 seasonal recipes, 10 helper tasks; v11 replay preserved.')
if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('--check',action='store_true')
    if not p.parse_args().check:
        apply(DB)
    check()
