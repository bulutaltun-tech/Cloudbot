"""Offline factual catalog, original test fixtures; no game artwork."""
import argparse
import pathlib
import sqlite3
import struct
import zlib

DB = pathlib.Path(__file__).resolve().parents[1] / "app/src/main/assets/knowledge/farm_catalog_v1.sqlite"
SOURCES = {
    "crops": "https://w.atwiki.jp/hayday_wiki/pages/25.html",
    "machines": "https://w.atwiki.jp/hayday_wiki/pages/47.html",
    "products": "https://w.atwiki.jp/hayday_wiki/pages/70.html",
    "bakery": "https://w.atwiki.jp/hayday_wiki/pages/249.html",
    "feed_mill": "https://w.atwiki.jp/hayday_wiki/pages/250.html",
    "sugar_mill": "https://w.atwiki.jp/hayday_wiki/pages/252.html",
    "popcorn_pot": "https://w.atwiki.jp/hayday_wiki/pages/253.html",
    "bbq_grill": "https://w.atwiki.jp/hayday_wiki/pages/254.html",
    "dairy": "https://w.atwiki.jp/hayday_wiki/pages/251.html",
}
# Public factual values; normal unboosted duration in minutes, minimum farm level.
CROPS = """
wheat 1 2
corn 2 5
soybean 5 20
sugarcane 7 30
carrot 9 10
indigo 13 120
pumpkin 15 180
cotton 18 150
chili_pepper 25 240
black_bean 25 10
tomato 30 360
strawberry 34 480
potato 35 220
chamomile 45 20
asparagus 49 360
sesame 50 60
pineapple 52 30
lily 53 90
rice 56 45
lettuce 58 210
garlic 60 30
sunflower 63 90
cabbage 65 45
onion 68 300
cucumber 70 35
beetroot 72 40
bell_pepper 74 270
ginger 78 150
tea_leaf 80 390
peony 82 240
broccoli 83 80
grape 84 180
mint 85 180
passion_fruit 88 60
mushroom 89 20
eggplant 90 40
watermelon 92 300
chickpea 95 60
oats 119 7
"""
MACHINES = """
bakery 2
feed_mill 3
dairy 6
sugar_mill 7
popcorn_pot 8
bbq_grill 9
pie_oven 14
loom 17
sewing_machine 19
cake_oven 21
smelter 24
juice_press 26
ice_cream_maker 29
jam_maker 35
jeweler 38
honey_extractor 39
coffee_kiosk 42
soup_kitchen 46
candle_maker 48
flower_shop 49
candy_machine 51
sauce_maker 54
sushi_bar 56
salad_bar 58
sandwich_bar 61
smoothie_mixer 64
pasta_maker 67
essential_oils_lab 68
wok_kitchen 69
hat_maker 70
pasta_kitchen 72
hot_dog_stand 75
donut_maker 76
omelet_station 77
taco_kitchen 77
tea_stand 80
fondue_pot 81
bath_kiosk 84
deep_fryer 87
preservation_station 91
pottery_studio 94
fudge_shop 99
yogurt_maker 103
stew_pot 106
cupcake_maker 109
perfumery 110
waffle_maker 114
porridge_bar 119
milkshake_bar 124
"""
# Product ID, machine, level, duration, researched ingredients. Blank means recipe not verified.
PRODUCTS = """
bread bakery 2 5 wheat:3
corn_bread bakery 7 30 corn:2 egg:2
cookie bakery 10 60 wheat:2 egg:2 brown_sugar:1
raspberry_muffin bakery 19 45 wheat:2 raspberry:2 egg:1
blackberry_muffin bakery 26 45 wheat:1 blackberry:2 egg:2
pizza bakery 33 15 wheat:2 tomato:1 cheese:1
blueberry_muffin bakery 33 45 wheat:1 blueberry:2 egg:2
spicy_pizza bakery 37 15 wheat:2 chili_pepper:1 tomato:1 cheese:1
potato_bread bakery 39 45 potato:2 egg:3 butter:1 white_sugar:1
seafood_pizza bakery 45 15 wheat:2 cheese:1 fish_fillet:1 lobster_tail:1
gingerbread_cookie bakery 86 30 wheat:5 ginger:2 butter:1 syrup:1
banana_bread bakery 91 30 wheat:3 grape:2 banana:3 egg:1
macaroon bakery 101 30 cacao:1 coconut:2 white_sugar:2
pineapple_coconut_bar bakery 120 40 pineapple:2 oats:3 coconut:1 white_sugar:2
chicken_feed feed_mill 3 5 wheat:2 corn:1
cow_feed feed_mill 6 10 corn:1 soybean:2
pig_feed feed_mill 10 20 carrot:2 soybean:1
sheep_feed feed_mill 16 30 wheat:3 soybean:1
goat_feed feed_mill 32 40 wheat:1 corn:1 carrot:2
cream dairy 6 20 milk:1
butter dairy 9 30 milk:2
cheese dairy 12 60 milk:3
goat_cheese dairy 33 90 goat_milk:2
brown_sugar sugar_mill 7 20 sugarcane:1
white_sugar sugar_mill 13 40 sugarcane:2
syrup sugar_mill 18 90 sugarcane:4
popcorn popcorn_pot 8 30 corn:2
buttered_popcorn popcorn_pot 16 60 corn:2 butter:1
chili_popcorn popcorn_pot 25 120 corn:2 chili_pepper:2
honey_popcorn popcorn_pot 40 90 corn:2 honey:2
chocolate_popcorn popcorn_pot 44 150 corn:2 cacao:2
snack_mix popcorn_pot 64 45 corn:2 sesame:1 peanut:1
pancake bbq_grill 9 30 egg:3 brown_sugar:1
bacon_and_eggs bbq_grill 11 60 egg:4 bacon:2
hamburger bbq_grill 18 120 bacon:2 bread:2
lamb_skewer bbq_grill 25 20 lamb_chop:2
fish_burger bbq_grill 27 120 chili_pepper:1 fish_fillet:2 bread:2
roasted_tomatoes bbq_grill 30 90 tomato:2
baked_potato bbq_grill 35 35 chili_pepper:1 potato:2 cream:1 cheese:1
fish_and_chips bbq_grill 41 90 potato:3 fish_fillet:2
lobster_skewer bbq_grill 48 40 chili_pepper:1 honey:1 lobster_tail:1
garlic_bread bbq_grill 60 15 garlic:4 butter:1 bread:2
grilled_asparagus bbq_grill 67 75 asparagus:5 lemon:1 bacon:3
grilled_onion bbq_grill 68 60 onion:2 butter:1
grilled_winter_veggies bbq_grill 72 25 carrot:2 pumpkin:2 potato:2 beetroot:2
stuffed_peppers bbq_grill 80 20 rice:3 bell_pepper:3 bacon:1 cheese:1
grilled_eggplant bbq_grill 90 40 eggplant:3 salsa:1
banana_pancakes bbq_grill 94 60 wheat:3 blackberry:2 banana:1 cream:1
fish_skewer bbq_grill 96 30 sesame:2 ginger:1 mushroom:3 fish_fillet:1
"""
TR = {
"wheat":"Buğday","corn":"Mısır","soybean":"Soya fasulyesi","sugarcane":"Şeker kamışı","carrot":"Havuç","indigo":"Çivit otu","pumpkin":"Balkabağı","cotton":"Pamuk","chili_pepper":"Acı biber","tomato":"Domates","strawberry":"Çilek","potato":"Patates","rice":"Pirinç","garlic":"Sarımsak","onion":"Soğan","grape":"Üzüm","oats":"Yulaf","bakery":"Fırın","feed_mill":"Yem değirmeni","dairy":"Süt fabrikası","sugar_mill":"Şeker değirmeni","popcorn_pot":"Patlamış mısır makinesi","bbq_grill":"Mangal","bread":"Ekmek","corn_bread":"Mısır ekmeği","cookie":"Kurabiye","cream":"Krema","butter":"Tereyağı","cheese":"Peynir","brown_sugar":"Esmer şeker","white_sugar":"Beyaz şeker","syrup":"Şurup","egg":"Yumurta","milk":"Süt","chicken_feed":"Tavuk yemi","cow_feed":"İnek yemi","pig_feed":"Domuz yemi","sheep_feed":"Koyun yemi","goat_feed":"Keçi yemi"}
def label(key): return TR.get(key, key.replace("_", " ").title())
def rows(data): return [line.split() for line in data.strip().splitlines()]
def png(w,h,pixels):
    def chunk(t,d): return struct.pack(">I",len(d))+t+d+struct.pack(">I",zlib.crc32(t+d)&0xffffffff)
    raw=b"".join(b"\0"+bytes(pixels[y*w:(y+1)*w]) for y in range(h))
    return b"\x89PNG\r\n\x1a\n"+chunk(b"IHDR",struct.pack(">IIBBBBB",w,h,8,0,0,0,0))+chunk(b"IDAT",zlib.compress(raw,9))+chunk(b"IEND",b"")
def fixtures():
    # An original asymmetric geometric test pattern, not a Hay Day object.
    w,h=32,24
    tile=[230 if (3<=x<11 and 3<=y<20) or (11<=x<28 and 14<=y<20) else 120 if (17<=x<26 and 3<=y<10) else 25 for y in range(h) for x in range(w)]
    scene=[8]* (96*72)
    for y in range(h):
        scene[(y+17)*96+41:(y+17)*96+41+w]=tile[y*w:(y+1)*w]
    return [("synthetic_template",w,h,png(w,h,tile)),("synthetic_scene",96,72,png(96,72,scene))]
def create(path):
    path.parent.mkdir(parents=True,exist_ok=True)
    path.unlink(missing_ok=True)
    with sqlite3.connect(path) as db:
        db.executescript("""
        PRAGMA foreign_keys=ON;
        PRAGMA user_version=1;
        CREATE TABLE source(id TEXT PRIMARY KEY,url TEXT NOT NULL);
        CREATE TABLE machine(id TEXT PRIMARY KEY,name TEXT NOT NULL,level INTEGER NOT NULL CHECK(level>0),source_id TEXT NOT NULL REFERENCES source(id));
        CREATE TABLE product(id TEXT PRIMARY KEY,name TEXT NOT NULL,kind TEXT NOT NULL CHECK(kind IN ('crop','manufactured','ingredient')),machine_id TEXT REFERENCES machine(id),level INTEGER CHECK(level>0),minutes INTEGER CHECK(minutes>0),recipe_complete INTEGER NOT NULL CHECK(recipe_complete IN (0,1)),source_id TEXT NOT NULL REFERENCES source(id));
        CREATE TABLE ingredient(product_id TEXT NOT NULL REFERENCES product(id),ingredient_id TEXT NOT NULL REFERENCES product(id),quantity INTEGER NOT NULL CHECK(quantity>0),source_id TEXT NOT NULL REFERENCES source(id),PRIMARY KEY(product_id,ingredient_id));
        CREATE TABLE calibration(id TEXT PRIMARY KEY,width INTEGER NOT NULL,height INTEGER NOT NULL,png BLOB NOT NULL,usage TEXT NOT NULL CHECK(usage='calibration_only'));
        CREATE INDEX product_machine ON product(machine_id);
        """)
        db.executemany("INSERT INTO source VALUES (?,?)",SOURCES.items())
        db.executemany("INSERT INTO machine VALUES (?,?,?,?)",[(i,label(i),int(l),"machines") for i,l in rows(MACHINES)])
        db.executemany("INSERT INTO product VALUES (?,?,?,?,?,?,?,?)",[(i,label(i),"crop",None,int(l),int(m),0,"crops") for i,l,m in rows(CROPS)])
        ids={r[0] for r in rows(CROPS)}|{r[0] for r in rows(PRODUCTS)}
        for i,m,l,t,*ingredients in rows(PRODUCTS):
            db.execute("INSERT INTO product VALUES (?,?,?,?,?,?,?,?)",(i,label(i),"manufactured",m,int(l),int(t),int(bool(ingredients)),"products"))
        for i,m,l,t,*ingredients in rows(PRODUCTS):
            source=m if m in SOURCES else "products"
            for item in ingredients:
                key,q=item.split(":")
                if key not in ids:
                    db.execute("INSERT INTO product VALUES (?,?,?,?,?,?,?,?)",(key,label(key),"ingredient",None,None,None,0,source))
                    ids.add(key)
                db.execute("INSERT INTO ingredient VALUES (?,?,?,?)",(i,key,int(q),source))
        db.executemany("INSERT INTO calibration VALUES (?,?,?,?,'calibration_only')",fixtures())
    verify(path)
def verify(path):
    with sqlite3.connect(f"file:{path}?mode=ro",uri=True) as db:
        assert db.execute("PRAGMA integrity_check").fetchone()==("ok",)
        assert db.execute("PRAGMA foreign_key_check").fetchall()==[]
        assert db.execute("PRAGMA user_version").fetchone()==(1,)
        assert db.execute("SELECT COUNT(*) FROM machine").fetchone()==(len(rows(MACHINES)),)
        assert db.execute("SELECT COUNT(*) FROM product WHERE kind='crop'").fetchone()==(len(rows(CROPS)),)
        assert db.execute("SELECT COUNT(*) FROM product WHERE kind='manufactured'").fetchone()==(len(rows(PRODUCTS)),)
        for i,l,m in rows(CROPS):
            assert db.execute("SELECT level,minutes FROM product WHERE id=?",(i,)).fetchone()==(int(l),int(m))
        for i,l in rows(MACHINES):
            assert db.execute("SELECT level FROM machine WHERE id=?",(i,)).fetchone()==(int(l),)
        for i,m,l,t,*ingredients in rows(PRODUCTS):
            assert db.execute("SELECT machine_id,level,minutes,recipe_complete FROM product WHERE id=?",(i,)).fetchone()==(m,int(l),int(t),int(bool(ingredients)))
            assert dict(db.execute("SELECT ingredient_id,quantity FROM ingredient WHERE product_id=?",(i,)))=={a.split(":")[0]:int(a.split(":")[1]) for a in ingredients}
        for id,w,h,b in fixtures():
            assert db.execute("SELECT width,height,png,usage FROM calibration WHERE id=?",(id,)).fetchone()==(w,h,b,"calibration_only")
        assert db.execute("SELECT count(*) FROM calibration").fetchone()==(2,)
        for tbl in ("machine","product","ingredient","calibration"):
            print(tbl,db.execute(f"SELECT COUNT(*) FROM {tbl}").fetchone()[0])
        print("Complete manufactured recipes:",db.execute("SELECT COUNT(*) FROM product WHERE recipe_complete=1").fetchone()[0])
if __name__=="__main__":
    parser=argparse.ArgumentParser()
    parser.add_argument("--check",action="store_true")
    args=parser.parse_args()
    verify(DB) if args.check else create(DB)
