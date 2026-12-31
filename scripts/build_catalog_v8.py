"""Last source-backed pet gaps; preserve v7 and every historical fact."""
import argparse,shutil,sqlite3,tempfile
from pathlib import Path
ROOT=Path(__file__).resolve().parent
ASSETS=ROOT.parent/'app/src/main/assets/knowledge'
BASE=ASSETS/'farm_catalog_v7.sqlite'
DB=ASSETS/'farm_catalog_v8.sqlite'
DUTCH='https://www.hooidag.nl/'
def records(db,t):return set(db.execute(f'SELECT * FROM {t}'))
def apply(out):
    shutil.copyfile(BASE,out)
    with sqlite3.connect(out) as db:
        db.execute('PRAGMA foreign_keys=ON')
        db.execute('PRAGMA user_version=8')
        def source(key,url):
            assert url.startswith('https://')
            db.execute('INSERT OR IGNORE INTO source VALUES (?,?)',(key,url))
            assert db.execute('SELECT url FROM source WHERE id=?',(key,)).fetchone()==(url,)
            return key
        def put(id,field,v,unit,url):
            key=source('v8_'+id+'_'+field,url)
            db.execute('INSERT INTO domain_fact VALUES (?,?,?,?,?)',(id,field,str(v),unit,key))
        def replace(id,field,v,unit,url):
            old=db.execute('SELECT value,unit,source_id FROM domain_fact WHERE entry_id=? AND field=?',(id,field)).fetchone()
            if old:
                db.execute('INSERT INTO domain_fact VALUES (?,?,?,?,?)',(id,'v7_prior_'+field,*old))
                db.execute('DELETE FROM domain_fact WHERE entry_id=? AND field=?',(id,field))
            put(id,field,v,unit,url)
        def detail(id,food,hours,xp,price,levels,url):
            for f,v,u in [('purchase_currency','vouchers',''),('food_options_observed',food,'product_ids'),('wake_interval_reported',hours*3600,'seconds'),('wake_xp_reported',xp,'xp'),('voucher_cost_reported',price,'green,blue,purple,gold,chick'),('unlock_levels_reported',levels,'farm level')]:
                put(id,f,v,u,url)
        # Dutch species-specific records. All exact observations, not an assertion about live balance.
        for id,price in [('pet_hyacinth_macaw','0,0,8,0,9'),('pet_blue_and_gold_macaw','0,14,0,0,9')]:
            for f,v,u in [('wake_interval_reported',21600,'seconds'),('wake_xp_reported',40,'xp'),('voucher_cost_reported',price,'green,blue,purple,gold,chick')]:
                put(id,f,v,u,DUTCH+'ara')
            replace(id,'unverified_fields','none among five tracked fields; community observation','',DUTCH+'ara')
        for id in ('pet_huacaya_alpaca','pet_suri_alpaca'):
            put(id,'wake_interval_reported',21600,'seconds',DUTCH+'alpaca')
            replace(id,'unverified_fields','none among five tracked fields; community observation','',DUTCH+'alpaca')
            replace(id,'interval_evidence_status','adult species explicitly covered by source','',DUTCH+'alpaca')
        for id in ('pet_huacaya_cria','pet_suri_cria'):
            put(id,'wake_xp_second_source_report',60,'xp',DUTCH+'alpaca')
            put(id,'voucher_cost_second_source_report','25,15,15,5,0','green,blue,purple,gold,chick',DUTCH+'alpaca')
            put(id,'care_source_conflict','Dutch source disagrees with earlier young-alpaca XP and voucher observations; live shop test required','',DUTCH+'alpaca')
        put('pet_fjord_pony','food_options_observed','carrot','product_ids',DUTCH+'pony')
        put('pet_fjord_pony','wake_xp_reported',25,'xp',DUTCH+'pony')
        put('pet_fjord_pony','voucher_cost_second_source_report','10,15,20,5,0','green,blue,purple,gold,chick',DUTCH+'pony')
        replace('pet_fjord_pony','unverified_fields','interval','',DUTCH+'pony')
        # Three named hoglets: independently re-read the source and compare all stored fields.
        for id,name,lvl,price,levels in [
            ('pet_brown_hoglet','Brown Hoglet',55,'15,10,20,10,0','55,58'),
            ('pet_blue_hoglet','Blue Hoglet',90,'25,20,30,20,0','90,98'),
            ('pet_apricot_hoglet','Apricot Hoglet',130,'25,0,40,20,0','130,135')]:
            assert db.execute('SELECT name,level FROM domain_entry WHERE id=?',(id,)).fetchone()==(name,lvl)
            for field,value in [('food_options_observed','egg'),('wake_interval_reported','21600'),('wake_xp_reported','80'),('voucher_cost_reported',price),('unlock_levels_reported',levels)]:
                assert db.execute('SELECT value FROM domain_fact WHERE entry_id=? AND field=?',(id,field)).fetchone()==(value,)
            put(id,'five_field_source_recheck','all five existing fields match the cited individual family source','',DUTCH+'egels')
        put('pet_apricot_hoglet','purchase_cost_independent_player_report','25,0,40,20,0','green,blue,purple,gold,chick','https://www.reddit.com/r/HayDay/comments/1yjsxuq/new_hedgehogs/')
        put('pet_blue_hoglet','december_release_named','creator December 7 update','','https://www.youtube.com/watch?v=0arKxJ_3uHs')
        for id,levels,price in [
            ('pet_brown_hedgehog','40,42','15,15,25,5,0'),
            ('pet_blue_hedgehog','84,94','25,25,35,10,0'),
            ('pet_apricot_hedgehog','120,125','0,30,45,15,0')]:
            for f,v,u in [('unlock_levels_second_source_report',levels,'farm level'),('voucher_cost_second_source_report',price,'green,blue,purple,gold,chick'),('wake_xp_second_source_report',80,'xp'),('wake_interval_second_source_report',21600,'seconds')]:
                put(id,f,v,u,DUTCH+'egels')
        # Rhino listing not specific enough for food, time, XP. Add release facts and sanctuary prerequisites.
        for id in ('sanctuary_black_rhino','sanctuary_indian_rhino','sanctuary_black_rhino_calf','sanctuary_indian_rhino_calf'):
            put(id,'sanctuary_named_in_current_list','yes','',DUTCH+'reservaat')
        for f,v,u in [('book_repair_cost_reported',10000,'coins'),('book_repair_duration_reported',14400,'seconds'),('book_repair_instant_cost_reported',21,'diamonds'),('adjacent_land_required',1,'plot')]:
            put('area_sanctuary',f,v,u,DUTCH+'reservaat')
def check():
    with tempfile.TemporaryDirectory() as tmp:
        replay=Path(tmp)/'replay.sqlite';apply(replay)
        with sqlite3.connect(BASE) as old,sqlite3.connect(DB) as db,sqlite3.connect(replay) as exp:
            assert db.execute('PRAGMA integrity_check').fetchone()==('ok',)
            assert not db.execute('PRAGMA foreign_key_check').fetchall()
            assert db.execute('PRAGMA user_version').fetchone()==(8,)
            for t in ('product','machine','machine_instance','ingredient','acquisition_requirement','calibration','catalog_discrepancy'):
                assert records(db,t)==records(old,t),t
            for t in ('source','domain_entry','domain_fact'):assert records(db,t)==records(exp,t),t
            assert records(old,'source')<=records(db,'source')
            assert records(old,'domain_entry')<=records(db,'domain_entry')
            now=records(db,'domain_fact')
            for id,field,v,u,src in records(old,'domain_fact'):
                assert (id,field,v,u,src) in now or (id,'v7_prior_'+field,v,u,src) in now
            assert db.execute("SELECT count(*) FROM domain_entry WHERE category='pet'").fetchone()==(67,)
            assert db.execute("SELECT count(*) FROM domain_entry WHERE id NOT IN (SELECT entry_id FROM domain_fact)").fetchone()==(0,)
            required=('food_options_observed','wake_interval_reported','wake_xp_reported','voucher_cost_reported','unlock_levels_reported')
            missing=[(id,[f for f in required if not db.execute('SELECT 1 FROM domain_fact WHERE entry_id=? AND field=?',(id,f)).fetchone()]) for id, in db.execute("SELECT id FROM domain_entry WHERE category='pet'")]
            missing=[r for r in missing if r[1]]
            assert dict(missing)=={'pet_fjord_pony':['wake_interval_reported'],'pet_malamute_puppy':['wake_xp_reported','voucher_cost_reported']},missing
            assert db.execute("SELECT count(*) FROM domain_fact WHERE field='unverified_fields' AND entry_id LIKE 'sanctuary_%'").fetchone()==(4,)
            print('Pet fields present: 332/335; remaining explicit missing fields:',missing)
            print('Domain entries:',len(records(db,'domain_entry')),'facts:',len(now),'new rows:',len(now-records(old,'domain_fact')))
            print('All 253 domain entries have facts; 350 products and stock/calibration unchanged. Prior observations retained.')
if __name__=='__main__':
    parser=argparse.ArgumentParser();parser.add_argument('--check',action='store_true');args=parser.parse_args()
    if not args.check:apply(DB)
    check()
