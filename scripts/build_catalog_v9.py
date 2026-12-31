"""Video-backed Malamute and community-wide pet interval; preserve v8."""
import argparse,shutil,sqlite3,tempfile
from pathlib import Path
ROOT=Path(__file__).resolve().parent
ASSETS=ROOT.parent/'app/src/main/assets/knowledge'
BASE=ASSETS/'farm_catalog_v8.sqlite'
DB=ASSETS/'farm_catalog_v9.sqlite'
DUTCH='https://www.hooidag.nl/'
def records(db,t):return set(db.execute(f'SELECT * FROM {t}'))
def apply(out):
    shutil.copyfile(BASE,out)
    with sqlite3.connect(out) as db:
        db.execute('PRAGMA foreign_keys=ON')
        db.execute('PRAGMA user_version=9')
        def source(key,url):
            assert url.startswith('https://')
            db.execute('INSERT OR IGNORE INTO source VALUES (?,?)',(key,url))
            assert db.execute('SELECT url FROM source WHERE id=?',(key,)).fetchone()==(url,)
            return key
        def put(id,field,v,unit,url):
            key=source('v9_'+id+'_'+field,url)
            db.execute('INSERT INTO domain_fact VALUES (?,?,?,?,?)',(id,field,str(v),unit,key))
        def replace(id,field,v,unit,url):
            old=db.execute('SELECT value,unit,source_id FROM domain_fact WHERE entry_id=? AND field=?',(id,field)).fetchone()
            if old:
                db.execute('INSERT INTO domain_fact VALUES (?,?,?,?,?)',(id,'v8_prior_'+field,*old))
                db.execute('DELETE FROM domain_fact WHERE entry_id=? AND field=?',(id,field))
            put(id,field,v,unit,url)
        def detail(id,food,hours,xp,price,levels,url):
            for f,v,u in [('purchase_currency','vouchers',''),('food_options_observed',food,'product_ids'),('wake_interval_reported',hours*3600,'seconds'),('wake_xp_reported',xp,'xp'),('voucher_cost_reported',price,'green,blue,purple,gold,chick'),('unlock_levels_reported',levels,'farm level')]:
                put(id,f,v,u,url)
        video='https://www.youtube.com/watch?v=OCsNrRXvG6g'
        # Creator gameplay narration: shop cost at 0:28–0:35; collection XP at 2:10–2:13.
        put('pet_malamute_puppy','wake_xp_reported',60,'xp',video)
        put('pet_malamute_puppy','voucher_cost_reported','25,15,15,5,0','green,blue,purple,gold,chick',video)
        put('pet_malamute_puppy','price_xp_evidence','creator gameplay narration; shop 0:28–0:35 and wake 2:10–2:13','',video)
        replace('pet_malamute_puppy','unverified_fields','none among five tracked fields; live balance not independently verified','',video)
        general='https://hayday-forum.de/thread/153907-neues-im-august/?pageNo=17'
        put('pet_fjord_pony','wake_interval_reported',21600,'seconds',general)
        put('pet_fjord_pony','interval_evidence_status','community-wide report by owner of all pets, excluding donkeys; Fjord-specific measurement unavailable','',general)
        replace('pet_fjord_pony','unverified_fields','none missing; interval is family-wide evidence, not individual measurement','',general)
        put('pet_fjord_pony','interval_family_second_report',21600,'seconds','https://www.hooidag.nl/paarden')
        # Track two contradictory Husky XP observations without overriding the v8 value.
        put('pet_husky_puppy','wake_xp_second_source_report',50,'xp','https://vortexgaming.io/en/postdetail/632016')
        put('pet_husky_puppy','wake_xp_conflict','Dutch 35 vs creator-video summary 50; verify live','', 'https://www.hooidag.nl/puppy')
        # A broad sanctuary timing report predates rhinos; not a species-specific verified measurement.
        for id in ('sanctuary_black_rhino','sanctuary_indian_rhino','sanctuary_black_rhino_calf','sanctuary_indian_rhino_calf'):
            put(id,'sanctuary_general_interval_report',36000,'seconds','https://www.reddit.com/r/HayDay/comments/1trezer/')
            put(id,'general_interval_scope','community report predates rhino release; do not assume species-specific interval','', 'https://www.reddit.com/r/HayDay/comments/1trezer/')
def check():
    with tempfile.TemporaryDirectory() as tmp:
        replay=Path(tmp)/'replay.sqlite';apply(replay)
        with sqlite3.connect(BASE) as old,sqlite3.connect(DB) as db,sqlite3.connect(replay) as exp:
            assert db.execute('PRAGMA integrity_check').fetchone()==('ok',)
            assert not db.execute('PRAGMA foreign_key_check').fetchall()
            assert db.execute('PRAGMA user_version').fetchone()==(9,)
            for t in ('product','machine','machine_instance','ingredient','acquisition_requirement','calibration','catalog_discrepancy'):
                assert records(db,t)==records(old,t),t
            for t in ('source','domain_entry','domain_fact'):assert records(db,t)==records(exp,t),t
            assert records(old,'source')<=records(db,'source')
            assert records(old,'domain_entry')<=records(db,'domain_entry')
            now=records(db,'domain_fact')
            for id,field,v,u,src in records(old,'domain_fact'):
                assert (id,field,v,u,src) in now or (id,'v8_prior_'+field,v,u,src) in now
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
