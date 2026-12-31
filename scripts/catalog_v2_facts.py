"""Independently keyed factual game parameters; no game artwork or copied prose.
Each group points to its specific community source. Values are normal minutes
and maximum ten-item roadside-shop coin totals, not rounded unit prices.
"""
MACHINE_PAGES = {
    "pie_oven":255,"loom":256,"sewing_machine":257,"cake_oven":258,
    "smelter":259,"juice_press":260,"ice_cream_maker":261,"jam_maker":262,
    "jeweler":263,"honey_extractor":264,"coffee_kiosk":265,"sauce_maker":270,
    "doner_kebab_stand":1946,
}
# id machine level minutes price_per_10 ingredients
EXTRA = """
carrot_pie pie_oven 14 60 828 wheat:2 carrot:3 egg:1
pumpkin_pie pie_oven 15 120 1584 wheat:2 pumpkin:3 egg:1
bacon_pie pie_oven 18 180 2196 wheat:2 egg:1 bacon:3
apple_pie pie_oven 28 150 2700 wheat:2 apple:3 egg:1 syrup:1
fish_pie pie_oven 28 120 2268 wheat:2 egg:1 fish_fillet:3
feta_pie pie_oven 34 90 2232 wheat:2 egg:1 goat_cheese:1
casserole pie_oven 36 120 3672 potato:2 egg:2 bacon:2 cheese:1
shepherds_pie pie_oven 39 100 2808 carrot:2 pumpkin:2 potato:2 bacon:2
asparagus_quiche pie_oven 49 120 3024 wheat:4 asparagus:2 egg:2 cheese:1
chocolate_pie pie_oven 65 75 5148 wheat:3 cacao:2 egg:1 peanut:1
lemon_pie pie_oven 67 135 4464 wheat:2 egg:1 lemon_curd:1
peach_tart pie_oven 76 150 4356 wheat:2 peach:3 egg:2 cream:1
passion_fruit_pie pie_oven 92 50 1116 wheat:2 passion_fruit:3 egg:1
mushroom_pot_pie pie_oven 97 60 1620 wheat:3 cabbage:3 mushroom:3 egg:2
eggplant_parmesan pie_oven 99 45 4428 eggplant:4 cheese:1 tomato_sauce:1
sweater loom 17 120 1512 wool:2
cotton_fabric loom 18 30 1080 cotton:3
blue_woolly_hat loom 19 60 1116 indigo:1 wool:1
blue_sweater loom 20 180 2088 indigo:2 wool:2
red_scarf loom 48 150 2880 strawberry:2 wool:2
flower_shawl loom 71 90 2952 sunflower:3 blackberry:1 wool:2
cotton_shirt sewing_machine 19 45 2412 cotton_fabric:2
woolly_chaps sewing_machine 21 90 3096 wool:3 cotton_fabric:1
violet_dress sewing_machine 25 135 3276 indigo:1 raspberry:1 cotton_fabric:2
relaxing_pillow sewing_machine 45 60 3240 wheat:5 chamomile:5 cotton_fabric:2
pillow sewing_machine 51 180 6768 duck_feather:3 cotton_fabric:2
blanket sewing_machine 59 210 10980 pumpkin:1 duck_feather:5 cotton_fabric:3
carrot_cake cake_oven 21 90 1656 carrot:2 butter:1 brown_sugar:1
cream_cake cake_oven 23 180 2196 wheat:5 cream:1 white_sugar:1
red_berry_cake cake_oven 23 60 2556 raspberry:1 cherry:2 egg:1 milk:1
cheesecake cake_oven 24 240 2844 cheese:1 cookie:1
blueberry_cheesecake cake_oven 31 240 5004 blueberry:2 cheesecake:1
strawberry_cake cake_oven 35 180 3168 wheat:3 strawberry:2 cream:1 white_sugar:1
chocolate_cake cake_oven 36 120 3204 cacao:2 butter:1 brown_sugar:1
potato_feta_cake cake_oven 38 120 3096 potato:1 egg:4 goat_cheese:1
honey_apple_cake cake_oven 42 200 4824 wheat:2 apple:2 egg:2 honey:2
fancy_cake cake_oven 54 15 4500 lily:3 raspberry:3 cream_cake:1 gold_ore:1
pineapple_cake cake_oven 65 75 2592 wheat:4 pineapple:3 cherry:2 egg:2
lemon_cake cake_oven 68 150 8964 wheat:3 egg:2 cream:1 lemon_curd:2
fruit_cake cake_oven 89 180 4500 wheat:3 grape:2 cherry:2 orange:2
chocolate_roll cake_oven 95 90 6048 wheat:3 mint:3 cacao:5 cream:1
pomegranate_cake cake_oven 108 160 3168 wheat:6 pomegranate:1 egg:2 cream:2
silver_bar smelter 24 480 1476 silver_ore:3
gold_bar smelter 25 720 1800 gold_ore:3
platinum_bar smelter 25 960 2052 platinum_ore:3
refined_coal smelter 33 360 1080 coal:3
iron_bar smelter 34 420 1296 iron_ore:3
carrot_juice juice_press 26 30 468 carrot:3
apple_juice juice_press 28 120 1296 apple:2
cherry_juice juice_press 30 150 2160 cherry:2
tomato_juice juice_press 31 90 1620 tomato:3
berry_juice juice_press 31 180 2052 raspberry:1 blackberry:1
pineapple_juice juice_press 52 45 684 pineapple:3
orange_juice juice_press 71 120 2340 orange:2
grape_juice juice_press 84 150 1044 grape:2
passion_fruit_juice juice_press 88 45 648 passion_fruit:2
watermelon_juice juice_press 92 60 1080 watermelon:2
mango_juice juice_press 97 50 2304 mango:2
guava_juice juice_press 104 55 2520 guava:2
vanilla_ice_cream ice_cream_maker 29 120 1728 milk:1 cream:1 white_sugar:1
cherry_popsicle ice_cream_maker 33 180 3528 syrup:1 cherry_juice:1
strawberry_ice_cream ice_cream_maker 34 240 3312 strawberry:3 milk:1 cream:1 white_sugar:1
chocolate_ice_cream ice_cream_maker 39 150 3420 cacao:2 milk:1 cream:1 white_sugar:1
sesame_ice_cream ice_cream_maker 50 120 1764 sesame:3 cream:1 brown_sugar:1
peanut_butter_milkshake ice_cream_maker 68 100 6192 cacao:3 milk:1 cream:1 peanut:1
orange_sorbet ice_cream_maker 78 210 3996 orange:2 honey:1
affogato ice_cream_maker 78 20 4356 vanilla_ice_cream:1 espresso:1
peach_ice_cream ice_cream_maker 83 180 4500 peach:2 cream:1 honey:1
mint_ice_cream ice_cream_maker 85 135 2880 mint:2 cacao:1 cream:1 white_sugar:1
banana_split ice_cream_maker 96 210 4032 cherry:3 banana:1 cream:1
coconut_ice_cream ice_cream_maker 102 15 3204 coconut:2 syrup:1
fruit_sorbet ice_cream_maker 106 60 5184 passion_fruit:1 mango:2 guava:1 white_sugar:1
apple_jam jam_maker 35 360 2196 apple:3
raspberry_jam jam_maker 36 420 2520 raspberry:3
blackberry_jam jam_maker 37 480 3888 blackberry:3
cherry_jam jam_maker 38 420 3348 cherry:3
strawberry_jam jam_maker 50 450 2700 strawberry:3
blueberry_chutney jam_maker 70 240 5796 onion:1 blueberry:3 lemon:1 brown_sugar:1
marmalade jam_maker 74 510 4572 orange:3
peach_jam jam_maker 79 480 4644 peach:3
grape_jam jam_maker 85 390 1620 grape:3
plum_jam jam_maker 94 300 3852 plum:3
passion_fruit_jam jam_maker 96 320 1188 passion_fruit:3
bracelet jeweler 38 120 5148 silver_bar:2 gold_bar:1
necklace jeweler 39 180 7272 silver_bar:2 gold_bar:1 platinum_bar:1
diamond_ring jeweler 40 240 8244 gold_bar:2 platinum_bar:2 diamond:1
iron_bracelet jeweler 41 90 6588 silver_bar:1 refined_coal:2 iron_bar:2
flower_pendant jeweler 98 60 6984 peony:3 gold_bar:2 platinum_bar:1
honey honey_extractor 39 20 1548 honeycomb:2
beeswax honey_extractor 48 45 2340 honeycomb:3
espresso coffee_kiosk 42 5 2484 coffee_bean:3 white_sugar:1
caffe_latte coffee_kiosk 43 10 2196 coffee_bean:2 milk:1 white_sugar:1
caffe_mocha coffee_kiosk 45 15 2916 cacao:2 coffee_bean:1 cream:1
raspberry_mocha coffee_kiosk 46 30 2592 raspberry:1 cacao:1 coffee_bean:1 cream:1
hot_chocolate coffee_kiosk 47 25 3168 cacao:2 milk:1 cream:1 white_sugar:1
caramel_latte coffee_kiosk 62 15 3456 coffee_bean:2 milk:1 toffee:1
iced_banana_latte coffee_kiosk 88 20 2772 coffee_bean:2 banana:1 milk:1
soy_sauce sauce_maker 54 180 1548 wheat:1 soybean:9
bean_paste sauce_maker 54 40 1260 chili_pepper:1 black_bean:3 tomato:1
olive_oil sauce_maker 60 45 2772 olive:3
mayonnaise sauce_maker 62 15 3672 egg:4 olive_oil:1
lemon_curd sauce_maker 66 25 3780 lemon:2 egg:2 butter:1 white_sugar:1
olive_dip sauce_maker 66 45 4680 olive:3 lemon:1 fish_fillet:1 bread:2
tomato_sauce sauce_maker 69 30 2304 tomato:2 lemon:1 brown_sugar:1
salsa sauce_maker 77 20 2520 chili_pepper:2 tomato:2 onion:2
hummus sauce_maker 95 30 2772 garlic:1 chickpea:3 lemon:2
passion_fruit_sauce sauce_maker 100 30 2880 chili_pepper:2 passion_fruit:2 honey:1
lamb_doner_wrap doner_kebab_stand 32 20 1728 lamb_skewer:1 tomato:1 bread:1
spicy_bean_doner doner_kebab_stand 32 30 4716 corn_bread:1 black_bean:3 chili_pepper:3 cheese:2
tower_doner_supreme doner_kebab_stand 58 40 3564 lamb_chop:3 corn_bread:1 goat_cheese:1 lettuce:3
lamb_feed feed_mill 25 10 180 soybean:2 black_bean:4
"""
# Maps in existing seed order (IDs checked against seed counts).
OLD_PRODUCT_PRICES = """
216 720 1044 1404 2268 1908 2304 2268 2844 4032 2736 4248 4212 2844
72 144 144 144 144
504 828 1224 1620
324 504 900
324 1260 1224 3600 2484 3096
1080 2016 1800 900 2268 1188 2988 2448 4176 1980 4860 1908 1980 3528 3240 3528 1764
"""
CROP_PRICES = """
36 72 108 144 72 252 324 288 360 72 432 504 360 108 432 180
144 216 180 324 144 216 180 396 144 144 360 288 432 360 216 324
324 180 108 144 396 180 72
"""
# First machine instance price; multiple instance prices are not conflated.
MACHINE_COSTS = """
20 5 50 350 650 730 2200 3200 4500 12100 12500 31000 38000
59000 68000 35000 75000 115000 118000 120000 120000 135000 150000 165000
180000 220000 400000 85000 350000 260000 550000 650000 680000 600000
700000 750000 800000 850000 900000 950000 1000000 1050000 1100000
1150000 1200000 1000000 1250000 1300000 1350000
"""
MACHINE_PAGES["pasta_maker"] = 275
EXTRA += """
fresh_pasta pasta_maker 67 15 432 wheat:2 egg:1
lamb_soup soup_kitchen 46 120 1800 lamb_skewer:1 potato:1 carrot:2
lamb_stir_fry wok_kitchen 69 120 2700 rice:3 lamb_skewer:1 chili_pepper:2 sesame:1
steamed_mussels bbq_grill 27 15 2844 mussel_meat:4 butter:2
grilled_mussels bbq_grill 32 80 3708 mussel_meat:3 butter:1 chili_pepper:3 corn_bread:1
mussel_chowder soup_kitchen 47 180 6264 mussel_meat:4 bacon:3 milk:1 baked_potato:1
mussel_nigiri sushi_bar 56 90 5436 mussel_meat:4 rice:15 soy_sauce:1
mussel_linguine pasta_kitchen 73 90 5832 mussel_meat:4 fresh_pasta:3 garlic:3 olive_oil:1
"""
PRODUCT_SOURCES = {k:"oct2026" for k in ("steamed_mussels","grilled_mussels","mussel_chowder","mussel_nigiri","mussel_linguine")}
PRODUCT_SOURCES.update({k:"may2026" for k in ("lamb_feed","lamb_soup","lamb_stir_fry")})
RAW_FACTS = [
    ("lamb_chop",25,30,360,"may2026"),
    ("mussel_meat",27,360,288,"oct2026"),
]
