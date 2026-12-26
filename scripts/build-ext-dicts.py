#!/usr/bin/env python3
"""把扩展词包整理成 Rime 词库（带拼音）：内置的放 Configs/ExtDicts/，在线的放服务器目录。

用法：
  python3 scripts/build-ext-dicts.py <万象 dicts 目录> <THUOCL data 目录> [--online server/dicts] [--blocklist <敏感词表>]
                                    [--baike <zhwiki-*.dict.yaml> [--baike-blocklist <百科补充屏蔽表>]]
                                    [--grammar <wanxiang-lts-zh-hans.gram> [--grammar-global-url <地址>]]
  python3 scripts/build-ext-dicts.py --catalog-only --online server/dicts [--grammar <…gram> [--grammar-global-url <地址>]]
      只按目录里现有的词库文件重写 catalog.json（不重新生成词库）。
  加 --online-catalog <线上 catalog.json>：整句模型一项以它为准（publish-dicts.sh 发布时给），不看本地 catalog.json 里的。
  python3 scripts/build-ext-dicts.py --only lvyou,renwu,osm --wikidata <目录> --online server/dicts --blocklist <敏感词表>
      只重新生成列出的词库，别的词库文件不动（builtin.json、catalog.json 里它们的条目按现有文件重算）。
      只有 Wikidata 词库时不用给万象、THUOCL 目录（拼音已经在 tsv 里）。

景点机场地标（lvyou，内置）、人物（renwu，在线）来自 Wikidata（CC0，T106）：scripts/fetch-wikidata-names.py
在 Mac 上拉数据、标好拼音，写出 lvyou.tsv、renwu.tsv（词、拼音、热度），--wikidata 指到那个目录。
海外餐厅（osm，在线）来自 OpenStreetMap（ODbL，单独成一个词库）：scripts/fetch-osm-names.py 写出 osm.tsv，放在同一个目录。
这些 tsv 不进仓库（同目录还有交 05 的人名待审文件）；没给 --wikidata 就沿用现有的词库文件。

在线词库和清单 catalog.json 写到 --online 目录，用 server/publish-dicts.sh 发到 enclavekb.cn/dicts/（见 server/README.md）。

版本号（第 99 条）：词库内容没变就沿用文件里原来的 version，文件一字不改（sha256 不变，App 不会误报「有更新」）；
变了才写当天日期，同一天第二次改写成「2026-11-26.2」。App 按 sha256 判断有没有更新，version 只用来显示「X 月 X 日版」。
清单 schema 2：url 带「?v=sha256 前 8 位」（缓存不会拿旧文件配新清单）；加 updated、grammar（整句模型）、
builtinUpdates（内置词库的服务器版，放在 builtin/ 下；不能放进 dicts，老版本 App 会把它当成可以下载的词库）。

拼音：整词在万象词库里有就用万象的读音（多音字词读得对），没有就逐字取单字表里最常用的读音。
有字查不到读音（英文、数字、生僻字）的词跳过。
词频压得很低（1–9），排在基础词库后面，不抢常用词的首选。
"""
import bisect
import functools
import hashlib
import importlib.util
import json
import math
import re
import shutil
import sys
import unicodedata
from datetime import date, datetime, timedelta, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / "scripts" / "ext-dicts"
OUT = ROOT / "Configs" / "ExtDicts"

# 内置：随 App 带。顺序就是 App 里「我的词库」的顺序。
BUILTIN = [
    ("lol", "self", "lol.txt"),
    ("wzry", "self", "wzry.txt"),
    ("genshin", "self", "genshin.txt"),
    ("dota2", "self", "dota2.txt"),
    ("hpjy", "self", "hpjy.txt"),
    ("meme", "self", "meme.txt"),
    ("chengyu", "thuocl", "THUOCL_chengyu.txt"),
    ("diming", "thuocl", "THUOCL_diming.txt"),
    ("it", "thuocl", "THUOCL_IT.txt"),
    ("caijing", "thuocl", "THUOCL_caijing.txt"),
    ("lvyou", "wikidata", "lvyou.tsv"),
]
# 在线：放 enclavekb.cn/dicts/，在 App 里点「下载」才下。
ONLINE = [
    ("medical", "thuocl", "THUOCL_medical.txt"),
    ("law", "thuocl", "THUOCL_law.txt"),
    ("poem", "thuocl", "THUOCL_poem.txt"),
    ("lishimingren", "thuocl", "THUOCL_lishimingren.txt"),
    # 专业领域词库（T108，research/词库扩展/给01的需求.md）。
    ("food", "thuocl", "THUOCL_food.txt"),
    ("car", "thuocl", "THUOCL_car.txt"),
    ("animal", "thuocl", "THUOCL_animal.txt"),
    ("renwu", "wikidata", "renwu.tsv"),
    # 公司和品牌、产品和应用（用户 12-16）：Wikidata 中文名（CC0）加自己整理的短表 pinpai.txt、chanpin.txt，
    # 由 scripts/fetch-wikidata-brands.py 合成 tsv、标好拼音。
    ("pinpai", "wikidata", "pinpai.tsv"),
    ("chanpin", "wikidata", "chanpin.tsv"),
    ("osm", "osm", "osm.tsv"),
    # 网红餐厅和打卡地：自己整理的短表（scripts/ext-dicts/daka.txt），05 审过；变得快，放在线词库随时补。
    ("daka", "self", "daka.txt"),
    # 政府公开目录（T108，05 意见第 1 节）：scripts/build-gov-dicts.py 整理的名称表，--gov 指到那个目录（不进仓库）。
    ("gongye_dianqi", "gov", "gongye_dianqi.txt"),
    ("gongye_jixie", "gov", "gongye_jixie.txt"),
    ("gongye_dianzi", "gov", "gongye_dianzi.txt"),
    ("gongye_huagong", "gov", "gongye_huagong.txt"),
    ("gongye_yejin", "gov", "gongye_yejin.txt"),
    ("gongye_qinggong", "gov", "gongye_qinggong.txt"),
    ("gongye_nonglin", "gov", "gongye_nonglin.txt"),
    ("yaoxie", "gov", "yaoxie.txt"),
    ("huaxue", "gov", "huaxue.txt"),
    # 游戏短表（T111，05 意见「玩家维基许可」第 2 节）：01 按官方中文版名称自己整理，05 全量审过；不导出任何玩家维基。
    ("wow", "self", "wow.txt"),
    ("minecraft", "self", "minecraft.txt"),
    ("arknights", "self", "arknights.txt"),
    ("terraria", "self", "terraria.txt"),
    ("eldenring", "self", "eldenring.txt"),
    ("azurlane", "self", "azurlane.txt"),
    ("bluearchive", "self", "bluearchive.txt"),
    ("stardew", "self", "stardew.txt"),
    # 第二批（12-03 晚）：游戏短表 18 款，加通用的三国人物、棋牌。
    ("pokemon", "self", "pokemon.txt"),
    ("pvz", "self", "pvz.txt"),
    ("overwatch", "self", "overwatch.txt"),
    ("identityv", "self", "identityv.txt"),
    ("monsterhunter", "self", "monsterhunter.txt"),
    ("wukong", "self", "wukong.txt"),
    ("redalert", "self", "redalert.txt"),
    ("wc3sc", "self", "wc3sc.txt"),
    ("witcher", "self", "witcher.txt"),
    ("cyberpunk", "self", "cyberpunk.txt"),
    ("sekiro", "self", "sekiro.txt"),
    ("darksouls", "self", "darksouls.txt"),
    ("dontstarve", "self", "dontstarve.txt"),
    ("hollowknight", "self", "hollowknight.txt"),
    ("zelda", "self", "zelda.txt"),
    ("mario", "self", "mario.txt"),
    ("xianjian", "self", "xianjian.txt"),
    ("residentevil", "self", "residentevil.txt"),
    ("sanguo", "self", "sanguo.txt"),
    ("qipai", "self", "qipai.txt"),
    ("starrail", "self", "starrail.txt"),
    ("honkai3", "self", "honkai3.txt"),
    ("zzz", "self", "zzz.txt"),
    ("wuwa", "self", "wuwa.txt"),
    ("onmyoji", "self", "onmyoji.txt"),
    ("sanguosha", "self", "sanguosha.txt"),
    ("naruto", "self", "naruto.txt"),
    ("onepiece", "self", "onepiece.txt"),
    ("douluo", "self", "douluo.txt"),
    ("otome", "self", "otome.txt"),
    ("sky", "self", "sky.txt"),
    ("supercell", "self", "supercell.txt"),
    ("dnf", "self", "dnf.txt"),
    ("menghuan", "self", "menghuan.txt"),
    ("jx3", "self", "jx3.txt"),
    ("nishuihan", "self", "nishuihan.txt"),
    ("naraka", "self", "naraka.txt"),
    ("pubg", "self", "pubg.txt"),
    ("apex", "self", "apex.txt"),
    ("gujian", "self", "gujian.txt"),
    ("chuanqi", "self", "chuanqi.txt"),
    ("diablo", "self", "diablo.txt"),
    ("godofwar", "self", "godofwar.txt"),
    ("fighting", "self", "fighting.txt"),
    ("moregames", "self", "moregames.txt"),
    ("gamenames", "self", "gamenames.txt"),
    ("gameterms", "self", "gameterms.txt"),
    ("xiuxian", "self", "xiuxian.txt"),
    ("tft", "self", "tft.txt"),
    ("valorant", "self", "valorant.txt"),
    ("hearthstone", "self", "hearthstone.txt"),
    ("rockstar", "self", "rockstar.txt"),
    ("nintendo", "self", "nintendo.txt"),
    ("jrpg", "self", "jrpg.txt"),
    ("wangyou", "self", "wangyou.txt"),
    ("childhood", "self", "childhood.txt"),
    ("shooter", "self", "shooter.txt"),
    ("poe", "self", "poe.txt"),
    ("maplestory", "self", "maplestory.txt"),
    ("persona_fe", "self", "persona_fe.txt"),
    ("xuanyuan", "self", "xuanyuan.txt"),
    ("boardgame", "self", "boardgame.txt"),
    ("rhythm", "self", "rhythm.txt"),
    ("esports", "self", "esports.txt"),
    ("gacha2", "self", "gacha2.txt"),
    # 第七批（12-04）：三角洲行动，05 全量审过。
    ("delta", "self", "delta.txt"),
]
# 这两类的源文件是 tsv（词、拼音、热度），拼音已经标好；在 --wikidata 指的目录里（不进仓库）。
TSV_KINDS = ("wikidata", "osm")
# 过敏感词表用包含匹配的（别的都是整词精确匹配）。
CONTAINS_KINDS = ("osm",)
ONLINE_NAMES = {
    "medical": {"zh": "医学", "en": "Medicine", "ja": "医学"},
    "law": {"zh": "法律", "en": "Law", "ja": "法律"},
    "poem": {"zh": "诗词", "en": "Poetry", "ja": "詩詞"},
    "lishimingren": {"zh": "历史名人", "en": "Historical figures", "ja": "歴史上の人物"},
    "renwu": {"zh": "名人", "en": "Famous people", "ja": "著名人"},
    "pinpai": {"zh": "品牌与公司", "en": "Brands & companies", "ja": "ブランドと企業"},
    "chanpin": {"zh": "产品与应用", "en": "Products & apps", "ja": "製品とアプリ"},
    "osm": {"zh": "海外餐厅", "en": "Restaurants abroad", "ja": "海外のレストラン"},
    "daka": {"zh": "网红打卡", "en": "Trending spots", "ja": "話題のスポット"},
    "food": {"zh": "饮食", "en": "Food", "ja": "飲食"},
    "car": {"zh": "汽车", "en": "Cars", "ja": "自動車"},
    "animal": {"zh": "动物", "en": "Animals", "ja": "動物"},
    # 05：词库名按行业起，不说「官方」「权威」「国家标准」。
    "gongye_dianqi": {"zh": "工业品·电力电气", "en": "Industrial · Electrical", "ja": "工業製品・電気"},
    "gongye_jixie": {"zh": "工业品·机械设备", "en": "Industrial · Machinery", "ja": "工業製品・機械"},
    "gongye_dianzi": {"zh": "工业品·电子通信", "en": "Industrial · Electronics", "ja": "工業製品・電子と通信"},
    "gongye_huagong": {"zh": "工业品·化工材料", "en": "Industrial · Chemical materials", "ja": "工業製品・化学材料"},
    "gongye_yejin": {"zh": "工业品·建材冶金", "en": "Industrial · Building materials & metals", "ja": "工業製品・建材と金属"},
    "gongye_qinggong": {"zh": "工业品·轻工纺织", "en": "Industrial · Light industry & textiles", "ja": "工業製品・軽工業と繊維"},
    "gongye_nonglin": {"zh": "工业品·农林牧渔", "en": "Industrial · Farm, forest & fishery", "ja": "工業製品・農林水産"},
    "yaoxie": {"zh": "药品与器械", "en": "Drugs & devices", "ja": "医薬品と医療機器"},
    "huaxue": {"zh": "化学品", "en": "Chemicals", "ja": "化学品"},
    "wow": {"zh": "魔兽世界", "en": "World of Warcraft", "ja": "ワールド オブ ウォークラフト"},
    "minecraft": {"zh": "我的世界", "en": "Minecraft", "ja": "マインクラフト"},
    "arknights": {"zh": "明日方舟", "en": "Arknights", "ja": "アークナイツ"},
    "terraria": {"zh": "泰拉瑞亚", "en": "Terraria", "ja": "テラリア"},
    "eldenring": {"zh": "艾尔登法环", "en": "Elden Ring", "ja": "エルデンリング"},
    "azurlane": {"zh": "碧蓝航线", "en": "Azur Lane", "ja": "アズールレーン"},
    "bluearchive": {"zh": "蔚蓝档案", "en": "Blue Archive", "ja": "ブルーアーカイブ"},
    "stardew": {"zh": "星露谷物语", "en": "Stardew Valley", "ja": "スターデューバレー"},
    "pokemon": {"zh": "宝可梦", "en": "Pokémon", "ja": "ポケモン"},
    "pvz": {"zh": "植物大战僵尸", "en": "Plants vs. Zombies", "ja": "プラント VS ゾンビ"},
    "overwatch": {"zh": "守望先锋", "en": "Overwatch", "ja": "オーバーウォッチ"},
    "identityv": {"zh": "第五人格", "en": "Identity V", "ja": "Identity V 第五人格"},
    "monsterhunter": {"zh": "怪物猎人", "en": "Monster Hunter", "ja": "モンスターハンター"},
    "wukong": {"zh": "黑神话：悟空", "en": "Black Myth: Wukong", "ja": "黒神話：悟空"},
    "redalert": {"zh": "红色警戒 2", "en": "Red Alert 2", "ja": "レッドアラート2"},
    "wc3sc": {"zh": "魔兽争霸与星际争霸", "en": "Warcraft III & StarCraft", "ja": "ウォークラフト III とスタークラフト"},
    "witcher": {"zh": "巫师 3", "en": "The Witcher 3", "ja": "ウィッチャー3"},
    "cyberpunk": {"zh": "赛博朋克 2077", "en": "Cyberpunk 2077", "ja": "サイバーパンク2077"},
    "sekiro": {"zh": "只狼", "en": "Sekiro", "ja": "SEKIRO"},
    "darksouls": {"zh": "黑暗之魂", "en": "Dark Souls", "ja": "ダークソウル"},
    "dontstarve": {"zh": "饥荒", "en": "Don't Starve", "ja": "Don't Starve"},
    "hollowknight": {"zh": "空洞骑士", "en": "Hollow Knight", "ja": "ホロウナイト"},
    "zelda": {"zh": "塞尔达传说", "en": "The Legend of Zelda", "ja": "ゼルダの伝説"},
    "mario": {"zh": "超级马力欧", "en": "Super Mario", "ja": "スーパーマリオ"},
    "xianjian": {"zh": "仙剑奇侠传", "en": "Chinese Paladin", "ja": "仙剣奇侠伝"},
    "residentevil": {"zh": "生化危机", "en": "Resident Evil", "ja": "バイオハザード"},
    "sanguo": {"zh": "三国人物", "en": "Three Kingdoms figures", "ja": "三国志の人物"},
    "qipai": {"zh": "棋牌", "en": "Board & card games", "ja": "ボード・カードゲーム"},
    "starrail": {"zh": "崩坏：星穹铁道", "en": "Honkai: Star Rail", "ja": "崩壊：スターレイル"},
    "honkai3": {"zh": "崩坏3", "en": "Honkai Impact 3rd", "ja": "崩壊3rd"},
    "zzz": {"zh": "绝区零", "en": "Zenless Zone Zero", "ja": "ゼンレスゾーンゼロ"},
    "wuwa": {"zh": "鸣潮", "en": "Wuthering Waves", "ja": "鳴潮"},
    "onmyoji": {"zh": "阴阳师", "en": "Onmyoji", "ja": "陰陽師"},
    "sanguosha": {"zh": "三国杀", "en": "Sanguosha", "ja": "三国殺"},
    "naruto": {"zh": "火影忍者", "en": "Naruto", "ja": "NARUTO"},
    "onepiece": {"zh": "航海王", "en": "One Piece", "ja": "ONE PIECE"},
    "douluo": {"zh": "斗罗大陆", "en": "Soul Land", "ja": "斗羅大陸"},
    "otome": {"zh": "乙女游戏", "en": "Otome games", "ja": "乙女ゲーム"},
    "sky": {"zh": "光·遇", "en": "Sky: Children of the Light", "ja": "Sky 星を紡ぐ子どもたち"},
    "supercell": {"zh": "部落冲突与皇室战争", "en": "Clash of Clans & Clash Royale", "ja": "クラッシュ・オブ・クラン、クラッシュ・ロワイヤル"},
    "dnf": {"zh": "地下城与勇士", "en": "Dungeon & Fighter", "ja": "アラド戦記"},
    "menghuan": {"zh": "梦幻西游", "en": "Fantasy Westward Journey", "ja": "夢幻西遊"},
    "jx3": {"zh": "剑网3", "en": "JX3 Online", "ja": "剣網3"},
    "nishuihan": {"zh": "逆水寒", "en": "Justice Online", "ja": "逆水寒"},
    "naraka": {"zh": "永劫无间", "en": "Naraka: Bladepoint", "ja": "NARAKA: BLADEPOINT"},
    "pubg": {"zh": "绝地求生", "en": "PUBG: Battlegrounds", "ja": "PUBG: BATTLEGROUNDS"},
    "apex": {"zh": "Apex 英雄", "en": "Apex Legends", "ja": "エーペックスレジェンズ"},
    "gujian": {"zh": "古剑奇谭", "en": "Gujian", "ja": "古剣奇譚"},
    "chuanqi": {"zh": "热血传奇", "en": "Legend of Mir", "ja": "ミル2"},
    "diablo": {"zh": "暗黑破坏神", "en": "Diablo", "ja": "ディアブロ"},
    "godofwar": {"zh": "战神", "en": "God of War", "ja": "ゴッド・オブ・ウォー"},
    "fighting": {"zh": "格斗游戏", "en": "Fighting games", "ja": "格闘ゲーム"},
    "moregames": {"zh": "单机游戏", "en": "Single-player classics", "ja": "シングルプレイヤーゲーム"},
    "gamenames": {"zh": "游戏名", "en": "Game titles", "ja": "ゲームタイトル"},
    "gameterms": {"zh": "游戏术语", "en": "Gaming terms", "ja": "ゲーム用語"},
    "xiuxian": {"zh": "修仙", "en": "Xianxia cultivation", "ja": "修仙"},
    "tft": {"zh": "金铲铲之战", "en": "Teamfight Tactics", "ja": "チームファイト・タクティクス"},
    "valorant": {"zh": "无畏契约", "en": "Valorant", "ja": "ヴァロラント"},
    "hearthstone": {"zh": "炉石传说", "en": "Hearthstone", "ja": "ハースストーン"},
    "rockstar": {"zh": "侠盗猎车手与荒野大镖客", "en": "GTA & Red Dead", "ja": "GTA、レッド・デッド"},
    "nintendo": {"zh": "任天堂", "en": "Nintendo games", "ja": "任天堂"},
    "jrpg": {"zh": "最终幻想与勇者斗恶龙", "en": "Final Fantasy & Dragon Quest", "ja": "ファイナルファンタジー、ドラゴンクエスト"},
    "wangyou": {"zh": "国产网游", "en": "Chinese MMOs", "ja": "中国のMMO"},
    "childhood": {"zh": "童年游戏", "en": "Childhood web games", "ja": "子供の頃のウェブゲーム"},
    "shooter": {"zh": "射击游戏", "en": "Shooter games", "ja": "シューティングゲーム"},
    "poe": {"zh": "流放之路", "en": "Path of Exile", "ja": "パス・オブ・エグザイル"},
    "maplestory": {"zh": "冒险岛", "en": "MapleStory", "ja": "メイプルストーリー"},
    "persona_fe": {"zh": "女神异闻录与火焰纹章", "en": "Persona & Fire Emblem", "ja": "ペルソナ、ファイアーエムブレム"},
    "xuanyuan": {"zh": "轩辕剑", "en": "Xuan-Yuan Sword", "ja": "軒轅剣"},
    "boardgame": {"zh": "桌游", "en": "Board & party games", "ja": "ボードゲーム"},
    "rhythm": {"zh": "音乐游戏", "en": "Rhythm games", "ja": "音楽ゲーム"},
    "esports": {"zh": "电竞", "en": "Esports", "ja": "eスポーツ"},
    "gacha2": {"zh": "二次元手游", "en": "Anime-style mobile games", "ja": "アニメ風モバイルゲーム"},
    "delta": {"zh": "三角洲行动", "en": "Delta Force", "ja": "Delta Force"},
}
# 「收什么」一句（App 列表里词数后面那句、详情页；02 词库页改版 design/dict-page/说明.md，12-16）：短话说清这个词库收什么。
# 来源和目录版本（05 要求写明）不再放这句里，在详情页的来源说明（family note、许可页「政府公开目录」一条）和词库文件头里。
def _s(zh, en, ja):
    return {"zh": zh, "en": en, "ja": ja}


GONGYE_SUMMARIES = {
    "gongye_dianqi": _s("发电输电设备、电工器材、家用电器", "Power equipment, electrical parts and home appliances", "発電・送電設備、電気部品、家電"),
    "gongye_jixie": _s("机床、工程机械、通用设备、金属制品", "Machine tools, construction machinery, general equipment and metal goods", "工作機械、建設機械、汎用設備、金属製品"),
    "gongye_dianzi": _s("通信设备、计算机、电子元件、仪器仪表", "Telecom equipment, computers, electronic parts and instruments", "通信機器、コンピューター、電子部品、計器"),
    "gongye_huagong": _s("化工原料、化纤、橡胶、塑料", "Chemical raw materials, synthetic fibers, rubber and plastics", "化学原料、化学繊維、ゴム、プラスチック"),
    "gongye_yejin": _s("矿产、建材、钢铁、有色金属", "Minerals, building materials, steel and nonferrous metals", "鉱産物、建材、鉄鋼、非鉄金属"),
    "gongye_qinggong": _s("食品加工、纺织服装、家具、纸品、文体用品", "Processed food, textiles, furniture, paper, stationery and sporting goods", "加工食品、繊維・衣料、家具、紙製品、文具・スポーツ用品"),
    "gongye_nonglin": _s("农作物、林产品、牲畜家禽、水产", "Crops, forest products, livestock and aquatic products", "農作物、林産物、家畜、水産物"),
}
ONLINE_SUMMARIES = {
    **GONGYE_SUMMARIES,
    "medical": _s("疾病、药物、检查和人体部位", "Diseases, drugs, medical tests and body parts", "病名、薬、検査、体の部位"),
    "law": _s("法律法规名和法律术语", "Names of laws and legal terms", "法令名と法律用語"),
    "poem": _s("古诗词名句和诗题", "Famous lines and titles of classical poems", "漢詩の名句と題名"),
    "lishimingren": _s("帝王、名臣、文人等历史人物", "Emperors, statesmen, writers and other historical figures", "皇帝、名臣、文人など歴史上の人物"),
    "food": _s("菜名、小吃、食材和调料", "Dishes, snacks, ingredients and seasonings", "料理、軽食、食材、調味料"),
    "car": _s("汽车品牌、车型和汽车用语", "Car brands, models and car terms", "自動車ブランド、車種、自動車用語"),
    "animal": _s("动物和宠物名", "Animals and pets", "動物とペットの名前"),
    "renwu": _s("明星、运动员、科学家等古今中外名人", "Celebrities, athletes, scientists and other famous people", "芸能人、スポーツ選手、科学者など古今東西の著名人"),
    "osm": _s("新加坡、日本、马来西亚等地的餐厅和咖啡馆", "Restaurants and cafés in Singapore, Japan, Malaysia and nearby", "シンガポール、日本、マレーシアなどのレストランとカフェ"),
    "daka": _s("网红餐厅和打卡地", "Trending restaurants and photo spots", "話題のレストランと映えスポット"),
    "yaoxie": _s("医保药品、医疗器械", "Reimbursed drugs and medical devices", "保険収載の医薬品、医療機器"),
    "huaxue": _s("化合物中文名", "Chinese names of compounds", "化合物の中国語名"),
    "pinpai": _s("公司、品牌、上市公司的中文名和简称", "Chinese names of companies, brands and listed firms", "企業、ブランド、上場企業の中国語名と略称"),
    "chanpin": _s("车型、手机、App、软件和热门商品", "Car models, phones, apps, software and popular goods", "車種、スマホ、アプリ、ソフト、人気商品"),
}
assert set(ONLINE_SUMMARIES) <= set(ONLINE_NAMES)
# 热门词库页分组（T109，design/dict-groups/说明.md「分组从哪来」）：common 常用、pop 明星和热梗、game 游戏、industry 行业，没写的算常用。
# brand 品牌和产品（02 词库页改版 design/dict-page/说明.md，12-16）：老版本 App 不认识的 group 按常用排。
GROUP_OF = {"renwu": "pop", "daka": "pop", "pinpai": "brand", "chanpin": "brand",
            "medical": "industry", "law": "industry", "yaoxie": "industry", "huaxue": "industry"}
# 收进二级页的：同一个 family 在首页合成一行。名字和二级页底下那句灰字放清单顶层 families。
FAMILIES = {
    "game": {"name": {"zh": "游戏词库", "en": "Game Dictionaries", "ja": "ゲーム辞書"},
             "note": {"zh": "只收角色、装备、技能、地图这些名字，不含图片和介绍。名字由飞地输入法按各游戏的官方简体中文叫法整理，权利归各游戏厂商所有，词库与厂商无关。没有单独词库的游戏，名字在「游戏名」里，搜索能找到。删掉的内置回到「热门」，点「恢复」。",
                      "en": "Names only — characters, gear, skills and maps; no images or descriptions. Compiled by Enclave from each game's official Simplified Chinese names. Names belong to their publishers; these dictionaries are not affiliated with them. Games without their own dictionary are listed in “Game titles” and show up in search. Deleted built-in dictionaries go back to “Popular”; tap “Restore”.",
                      "ja": "キャラクター、装備、スキル、マップの名前だけを収録し、画像や説明は含みません。名前は各ゲームの公式簡体字中国語の表記をもとに Enclave が整理したもので、権利は各ゲーム会社に帰属します。ゲーム会社とは関係ありません。専用の辞書がないゲームの名前は「ゲームタイトル」に入っていて、検索で見つかります。削除した内蔵辞書は「人気」に戻り、「戻す」で元に戻せます。"}},
    "gongye": {"name": {"zh": "工业品", "en": "Industrial", "ja": "工業製品"},
               "note": {"zh": "名称整理自国家统计局《统计用产品分类目录》（2010）。只取了名称，拼音标注、筛选和整理由飞地输入法完成。本词库与国家统计局无关，词条不代表其官方解释。",
                        "en": "Names compiled from the National Bureau of Statistics' Statistical Classification of Products (2010). Names only; pinyin, filtering and curation by Enclave. Not affiliated with or endorsed by the National Bureau of Statistics.",
                        "ja": "名称は中国国家統計局『統計用製品分類目録』（2010）から整理しました。名称のみを使い、ピンインの付与、選別、整理は Enclave が行っています。国家統計局とは関係がなく、公式の解釈を示すものではありません。"}},
}
# 游戏词库（family game）：按平台分组，组内按热度排（照 research/词库扩展/游戏词库候选.md 的顺序）。
# 每项：平台、搜索用的简称和合进来的游戏名、收什么。hot 热门、general 通用（不分平台）、mobile 手机、pc 电脑、steam、console 主机、retro 小游戏和怀旧。
GAME_INFO = [
    ("starrail", "hot", "星铁 崩铁 星穹铁道", "角色、光锥、遗器、敌人、地点"),
    ("gamenames", "general", "游戏 游戏名字", "几千款游戏的中文名"),
    ("sanguo", "general", "三国 三国志 三国演义", "三国人物"),
    ("qipai", "general", "斗地主 麻将 象棋 围棋", "棋类、牌类的说法"),
    ("gameterms", "general", "术语 黑话", "排位、副本、抽卡这些玩家常用说法"),
    ("xiuxian", "general", "修真 鬼谷八荒 了不起的修仙模拟器 太吾绘卷 问道", "境界、门派、法宝"),
    ("boardgame", "general", "狼人杀 剧本杀 阿瓦隆 血染钟楼 谁是卧底 卡坦岛", "狼人杀、剧本杀的角色和说法，桌游名"),
    ("rhythm", "general", "音游 节奏大师 太鼓达人 喵斯快跑 韵律源点", "音游名和音游术语"),
    ("esports", "general", "电子竞技 比赛 赛事", "赛事名和比赛说法"),
    ("zzz", "mobile", "ZZZ", "代理人、阵营、地点"),
    ("honkai3", "mobile", "崩三 崩坏三 崩坏", "女武神、律者、组织、地点"),
    ("wuwa", "mobile", "", "共鸣者、地区、设定"),
    ("tft", "mobile", "云顶之弈 云顶 金铲铲 TFT", "装备、玩法"),
    ("naruto", "mobile", "火影忍者手游 火影", "忍者、忍村、忍术"),
    ("onmyoji", "mobile", "", "式神、玩法"),
    ("sanguosha", "mobile", "", "身份、卡牌、武将技能"),
    ("identityv", "mobile", "第五", "求生者、监管者、地图"),
    ("sky", "mobile", "光遇 光·遇", "地图、道具"),
    ("supercell", "mobile", "部落冲突 皇室战争 COC", "部队、英雄、卡牌、建筑"),
    ("douluo", "mobile", "斗罗 斗罗大陆：魂师对决 魂师对决", "人物、宗门、武魂"),
    ("onepiece", "mobile", "海贼王 航海王：热血航线 热血航线", "人物、势力、地名"),
    ("otome", "mobile", "恋与深空 恋与制作人 光与夜之恋 未定事件簿", "男主角名"),
    ("gacha2", "mobile", "战双帕弥什 战双 重返未来：1999 重返未来 明日方舟：终末地 终末地", "战双、重返未来、终末地的人物和地名"),
    ("arknights", "mobile", "方舟", "干员、敌人、地点"),
    ("azurlane", "mobile", "碧蓝", "舰船、阵营"),
    ("bluearchive", "mobile", "碧蓝档案 BA", "学生、学园"),
    ("valorant", "pc", "瓦罗兰特 瓦", "特工、地图、术语"),
    ("delta", "pc", "三角洲 Delta", "模式、地图、干员、兵种"),
    ("hearthstone", "pc", "炉石", "模式、卡牌关键词、职业英雄"),
    ("overwatch", "pc", "守望 OW", "英雄、地图"),
    ("wc3sc", "pc", "魔兽争霸 魔兽争霸3 星际争霸 星际争霸2 War3", "种族、英雄、单位"),
    ("diablo", "pc", "暗黑 暗黑破坏神4 暗黑破坏神2", "地名、人物、职业"),
    ("wow", "pc", "魔兽 WOW", "种族、职业、主城、副本"),
    ("dnf", "pc", "DNF 地下城 地下城与勇士：起源", "职业、转职、地名"),
    ("menghuan", "pc", "梦幻 梦幻西游手游", "门派、角色、地点（含手游）"),
    ("jx3", "pc", "剑网三 剑三", "门派、心法、地点"),
    ("nishuihan", "pc", "逆水寒手游", "门派、人物、地点（含手游）"),
    ("shooter", "pc", "穿越火线 CF 穿越火线：枪战王者 逆战 反恐精英 CS CS2", "穿越火线、逆战、反恐精英的武器、地图、模式"),
    ("wangyou", "pc", "诛仙 诛仙世界 天涯明月刀 倩女幽魂 天龙八部 大话西游 武林外传", "门派、人物、地点"),
    ("naraka", "pc", "永劫", "英雄、武器、地图"),
    ("poe", "pc", "流放之路2 POE", "职业、地名"),
    ("chuanqi", "pc", "传奇", "地图、装备、Boss、技能"),
    ("maplestory", "pc", "", "职业、地图"),
    ("minecraft", "pc", "MC", "方块、生物、维度"),
    ("pubg", "steam", "吃鸡 PUBG", "地图、物资"),
    ("apex", "steam", "Apex", "传奇、地图"),
    ("wukong", "steam", "黑神话 悟空", "人物、地点"),
    ("monsterhunter", "steam", "怪猎 怪物猎人荒野 怪物猎人世界 怪物猎人崛起", "怪物、武器、地点"),
    ("xianjian", "steam", "仙剑", "人物、地点"),
    ("gujian", "steam", "古剑", "人物、地点"),
    ("xuanyuan", "steam", "", "人物、地点"),
    ("eldenring", "steam", "老头环", "人物、地点、Boss"),
    ("sekiro", "steam", "", "人物、地点"),
    ("darksouls", "steam", "黑魂", "人物、地点、Boss"),
    ("cyberpunk", "steam", "2077", "人物、地点"),
    ("rockstar", "steam", "GTA GTA5 侠盗猎车手 侠盗猎车手5 荒野大镖客 荒野大镖客：救赎2 大表哥", "人物、地名"),
    ("witcher", "steam", "巫师", "人物、地点、怪物"),
    ("terraria", "steam", "", "Boss、物品、生物群系"),
    ("dontstarve", "steam", "", "角色、生物"),
    ("stardew", "steam", "星露谷", "村民、地点"),
    ("hollowknight", "steam", "丝之歌", "人物、地点"),
    ("moregames", "steam", "杀戮尖塔 戴森球计划 求生之路 英雄无敌 文明", "杀戮尖塔、戴森球计划、求生之路、英雄无敌、文明"),
    ("pokemon", "console", "口袋妖怪 神奇宝贝", "宝可梦、地区、道具"),
    ("zelda", "console", "塞尔达", "人物、地点"),
    ("mario", "console", "马力欧 马里奥 马力欧赛车", "人物、道具"),
    ("nintendo", "console", "动物森友会 动森 星之卡比 卡比 斯普拉遁 大乱斗 任天堂明星大乱斗", "动森、卡比、斯普拉遁、大乱斗"),
    ("persona_fe", "console", "女神异闻录 火焰纹章 P5", "人物、设定"),
    ("godofwar", "console", "", "人物、九界、武器"),
    ("jrpg", "console", "最终幻想 勇者斗恶龙 FF FF14", "人物、召唤兽、地名"),
    ("residentevil", "console", "生化", "人物、地点、怪物"),
    ("fighting", "console", "拳皇 街头霸王 街霸 铁拳", "拳皇、街霸的角色和招式"),
    ("pvz", "retro", "植物大战僵尸2 PVZ", "植物、僵尸"),
    ("redalert", "retro", "红警 红色警戒2 红色警戒", "阵营、单位"),
    ("childhood", "retro", "赛尔号 洛克王国 摩尔庄园 奥比岛 4399", "赛尔号、洛克王国、摩尔庄园、4399 小游戏"),
]
GAME_PLATFORMS = ("hot", "general", "mobile", "pc", "steam", "console", "retro")
# 热门里的游戏第二行先写在哪些平台上玩（「手机、电脑 · 约 3,000 词」）：清单里写 platforms。
HOT_PLATFORMS = {"starrail": ["mobile", "pc"]}
GAME_SUMMARY_FALLBACK = {"en": "Names from the game", "ja": "ゲーム内の名前"}
# 不是「游戏里的名字」的游戏词库，英日文单独写（12-16 05 审核意见第六节）。
GAME_SUMMARY_EN_JA = {"gamenames": {"en": "Chinese names of thousands of games", "ja": "数千本のゲームの中国語名"}}
# 只收了游戏名的游戏（scripts/ext-dicts/game-titles.tsv）：游戏词库页搜索第二组。
GAME_TITLES = SRC / "game-titles.tsv"
GOV_SOURCE = {
    "gongye": "国家统计局《统计用产品分类目录》（2010）",
    "yaoxie": "《国家基本医疗保险、生育保险和工伤保险药品目录》（2025 年）、国家药品监督管理局《医疗器械分类目录》（2017 年）",
}
# 化学品（用户 12-03 定：不用危化品目录）只用 Wikidata 化合物中文名，许可按 Wikidata（CC0）写；名称表照样由 build-gov-dicts.py 整理（排除表在那里过）。
LICENSE_OF = {"huaxue": "wikidata"}
# Wikidata 词库前面并上自整理的短表（用户 12-16）：Wikidata 里还没有中文名的新品牌、新产品，排在最前面。
SELF_FIRST = {"pinpai": "pinpai.txt", "chanpin": "chanpin.txt"}
# 自整理的词库后面并上 Wikidata 的 tsv（在 --wikidata 目录里）：游戏名并上 fetch-wikidata-brands.py 整理的几千个游戏中文名（用户 12-16）。
EXTRA_TSV = {"gamenames": "youxi.tsv"}
# 药品与器械去掉 THUOCL 医学词库已有的词（需求第 4 节）。
MINUS_THUOCL = {"yaoxie": "THUOCL_medical.txt"}
# T108 起新加的词库：去掉万象里已有的词（基础词库能打出来，不用重复下载），有生僻字的跳过
# （字不在万象词库的多字词里出现过，多半是繁体、异体或很少用的字），单字不收。老词库不动，免得已装的用户无故更新。
FRESH_PACKS = {"food", "car", "animal", "meme"} | {pack for pack in ONLINE_NAMES if pack.startswith("gongye_")} | {"yaoxie", "huaxue"}
# 游戏短表（T111）也去掉万象已有的词。
GAME_SHORT_PACKS = {"wow", "minecraft", "arknights", "terraria", "eldenring", "azurlane", "bluearchive", "stardew", "pokemon", "pvz", "overwatch", "identityv", "monsterhunter", "wukong", "redalert", "wc3sc", "witcher", "cyberpunk", "sekiro", "darksouls", "dontstarve", "hollowknight", "zelda", "mario", "xianjian", "residentevil", "sanguo", "qipai",
                    "starrail", "honkai3", "zzz", "wuwa", "onmyoji", "sanguosha", "naruto", "onepiece", "douluo", "otome", "sky", "supercell", "dnf", "menghuan", "jx3", "nishuihan", "naraka", "pubg", "apex", "gujian", "chuanqi", "diablo", "godofwar", "fighting", "moregames",
                    "gamenames", "gameterms", "xiuxian", "tft", "valorant", "hearthstone", "rockstar", "nintendo", "jrpg", "wangyou", "childhood",
                    "shooter", "poe", "maplestory", "persona_fe", "xuanyuan",
                    "boardgame", "rhythm", "esports", "gacha2", "delta"}
FRESH_PACKS |= GAME_SHORT_PACKS
# 流行语包（05 意见第 3 节）：整词匹配以外，敏感词表里这一节的词（脏话词根）再做包含匹配。
CONTAINS_SECTIONS = {"meme": "低俗网络用语"}
# 05（compliance/词库-Wikidata/许可和审核要求.md）定的来源写法：词库文件头、许可页、服务器 README 一致。
OSM_SOURCE = "OpenStreetMap（openstreetmap.org），© OpenStreetMap contributors，按 ODbL 1.0 使用（本文件也按 ODbL 1.0 发布）；只取名称；拼音标注、筛选和整理由飞地输入法完成"
WIKIDATA_SOURCE = "Wikidata（wikidata.org），词条名称按 CC0 1.0 公有领域贡献使用；拼音标注、筛选和整理由飞地输入法完成"
# 百科词库：中文维基百科条目标题（fcitx5-pinyin-zhwiki 的 release，已转成简体），过敏感词表、精简到 20 万条。
# 没给 --baike 时沿用 --online 目录里上次生成的；一次都没生成过，清单里 url 写 null，App 显示「准备中」。
BAIKE_LIMIT = 200_000
BAIKE = {
    "id": "baike", "name": {"zh": "百科词库", "en": "Wikipedia", "ja": "ウィキペディア辞書"},
    "summary": {"zh": "人名、地名、作品、游戏角色", "en": "People, places, works and game characters", "ja": "人名、地名、作品、ゲームキャラクター"},
    "license": "wiki", "entries": 200000, "size": 5470000, "version": "", "sha256": None, "url": None,
}

# 整句模型（万象 LTS 11-18 版）：两条线路的地址、大小、sha256。给 --grammar 时按那个文件重算大小和 sha256。
GRAMMAR = {
    "version": "2026-11-18",
    "size": 390786092,
    "sha256": "e9ddd501b7d536bc5ea1346f8f900ae49a719a05be349e0a17cb27e717143ca5",
    "urls": {
        "cn": "https://enclavekb.cn/grammar/wanxiang-lts-zh-hans.gram",
        "global": "https://github.com/amzxyz/rime-wanxiang-data/releases/download/LTS/wanxiang-lts-zh-hans.gram",
    },
}

# 万象上游 LTS 发布的那份模型（GRAMMAR 里的 sha256）。--grammar 给的文件和它不一样时，global 线路（万象的 GitHub 地址）
# 下到的是上游那份，和清单的大小、sha256 对不上：要用 --grammar-global-url 写明 global 线路下哪个文件（R4）。
UPSTREAM_GRAMMAR_SHA = GRAMMAR["sha256"]
CN_GRAMMAR_BASE = "https://enclavekb.cn/grammar/"


def grammar_file_name(sha):
    """大陆线路的模型按 sha256 前 8 位存成不同文件名（R3）：换模型时旧清单指着的旧文件还在，拿旧清单下载的手机不会拿到新文件。"""
    return f"wanxiang-lts-zh-hans.{sha[:8]}.gram"


TONES = str.maketrans({"ü": "v", "ǖ": "v", "ǘ": "v", "ǚ": "v", "ǜ": "v"})


def strip_tones(code):
    decomposed = unicodedata.normalize("NFD", code.translate(TONES))
    return "".join(c for c in decomposed if not unicodedata.combining(c)).lower()


def rime_entries(path):
    body = False
    for line in path.read_text(encoding="utf-8").splitlines():
        if not body:
            body = line == "..."
            continue
        if not line or line.startswith("#"):
            continue
        fields = line.split("\t")
        if len(fields) < 2:
            continue
        digits = re.match(r"\d+", fields[2]) if len(fields) > 2 else None
        yield fields[0], strip_tones(fields[1]), int(digits.group()) if digits else 0


def shipped_words(wanxiang):
    """App 里基础词库实际带的词：按 scripts/build-dict.py 的 CN_DICTS 下限裁过的万象词库。
    「万象里已有的词不收」要对这个集合查，不能对整个万象查：万象词频低于下限的词（极氪、深度求索、燕云十六声）
    基础词库里没有，扩展词库再跳过就哪儿都打不出来了（12-16 查出）。"""
    spec = importlib.util.spec_from_file_location("build_dict", ROOT / "scripts" / "build-dict.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    shipped = set()
    for name, minimum in module.CN_DICTS.items():
        path = wanxiang / f"{name}.dict.yaml"
        if path.exists():
            shipped.update(text for text, _, weight in rime_entries(path) if weight >= minimum and len(text) > 1)
    return shipped


def load_readings(wanxiang):
    """整词读音（取词频最高的）、单字最常用读音和单字词频。"""
    words, chars = {}, {}
    for name in ["jichu", "duoyin", "diming", "mingren", "yiren"]:
        path = wanxiang / f"{name}.dict.yaml"
        if not path.exists():
            continue
        for text, code, weight in rime_entries(path):
            if len(text) > 1 and (text not in words or weight > words[text][1]):
                words[text] = (code, weight)
    for text, code, weight in rime_entries(wanxiang / "zi.dict.yaml"):
        if len(text) == 1 and (text not in chars or weight > chars[text][1]):
            chars[text] = (code, weight)
    return {k: v[0] for k, v in words.items()}, {k: v[0] for k, v in chars.items()}, {k: v[1] for k, v in chars.items()}


# 自动标错的读音（多音字按常用读音标错的），手工改。
READING_FIXES = {
    "巴克什": "ba ke shi", "荷莱露": "he lai lu", "早露": "zao lu", "维什戴尔": "wei shi dai er", "刻俄柏": "ke e bo", "伺夜": "si ye",
    "溺尸": "ni shi", "发光蘑菇地": "fa guang mo gu di",
    "玛力露": "ma li lu", "露奈雅拉": "lu nai ya la", "烈咬陆鲨": "lie yao lu sha", "路卡利欧": "lu ka li ou",
    "关都": "guan du", "城都": "cheng du", "艾什": "ai shi", "仙剑奇侠传": "xian jian qi xia chuan", "文长": "wen chang",
    "地主牌": "di zhu pai", "地胡": "di hu", "长将": "chang jiang", "长连禁手": "chang lian jin shou",
    "太卜司": "tai bu si", "地衡司": "di heng si", "希露瓦": "xi lu wa", "素裳": "su shang", "新艾利都": "xin ai li du",
    "新艾利都治安局": "xin ai li du zhi an ju", "长离": "chang li", "暗拂": "an fu", "角都": "jiao du", "团藏": "tuan zang",
    "荣都": "rong du", "剥离石": "bo li shi", "帕弥什病毒": "pa mi shi bing du", "还原本": "huan yuan ben", "信长之野望": "xin chang zhi ye wang", "幽邃地窟": "you sui di ku", "率土之滨": "shuai tu zhi bin", "云裳心经": "yun shang xin jing", "蚌精": "bang jing", "查理苏": "cha li su",
}


def pinyin(word, words, chars):
    """整词有就用整词的；没有就切成万象里有的词，切的段数最少、单字最少（「长沙火车站」= 长沙 + 火车站，长读 chang），
    切不出的字用单字最常用的读音。"""
    if word in READING_FIXES:
        return READING_FIXES[word]
    if word in words:
        return words[word]
    n = len(word)
    best = [None] * (n + 1)  # best[i]：前 i 个字的 (段数, 单字数, 拼音列表)
    best[0] = (0, 0, [])
    for i in range(n):
        if best[i] is None:
            continue
        for j in range(i + 1, min(n, i + 8) + 1):
            piece = word[i:j]
            code = words.get(piece) if j - i > 1 else chars.get(piece)
            if not code:
                continue
            candidate = (best[i][0] + 1, best[i][1] + (j - i == 1), best[i][2] + [code])
            if best[j] is None or candidate[:2] < best[j][:2]:
                best[j] = candidate
    return " ".join(best[n][2]) if best[n] else None


def read_words(kind, path):
    """(词, 词频)。自整理的没有词频，按在表里的先后给。Wikidata 的 tsv 是（词, 热度），拼音另外读（read_readings）。"""
    text = path.read_text(encoding="utf-8")
    if kind in TSV_KINDS:
        return [(fields[0], int(fields[2])) for fields in (line.split("\t") for line in text.splitlines())
                if len(fields) >= 3 and not fields[0].startswith("#")]
    rows = []
    for line in text.splitlines():
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        parts = line.split()
        freq = int(parts[1]) if len(parts) > 1 and parts[1].isdigit() else 0
        rows.append((parts[0], freq))
    if kind in ("self", "gov"):
        rows = [(w, len(rows) - i) for i, (w, _) in enumerate(rows)]
    return rows


def read_readings(path):
    """Wikidata 的 tsv 里 fetch-wikidata-names.py 按万象标好的拼音。"""
    return {fields[0]: fields[1] for fields in (line.split("\t") for line in path.read_text(encoding="utf-8").splitlines())
            if len(fields) >= 3 and not fields[0].startswith("#")}


def weight(freq, top):
    """压到 1–9：按对数词频，最高的 9。"""
    if top <= 1:
        return 5
    return max(1, min(9, round(1 + 8 * math.log(freq + 1) / math.log(top + 1))))


def brand_guards(pack, kept, base, minus, blocklist, blocked):
    """只保护实际入表的专名。在热度归一化后定权，不参与 SELF_FIRST 的最高热度计算。"""
    path = SRC / "brand-guards.tsv"
    digits = str.maketrans("abcdefghijklmnopqrstuvwxyz", "22233344455566677778889999", " ")
    positions = {word: i for i, (word, _, _) in enumerate(kept)}
    reviewed = set()
    for number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        if not line or line.startswith("#"):
            continue
        group, name, reading, override, phrase, code = line.split("\t")
        if group not in SELF_FIRST or not re.fullmatch(r"[-1-9]", override):
            raise ValueError(f"{path.name}:{number} 词库或权重无效")
        if group != pack:
            continue
        for word, py in ((name, reading), (phrase, code)):
            if (word in reviewed or len(word) < 2 or len(word) != len(py.split())
                    or not re.fullmatch(r"[a-z]+( [a-z]+)*", py)):
                raise ValueError(f"{path.name}:{number} 词条重复或读音无效")
            reviewed.add(word)
        if reading.translate(digits) != code.translate(digits):
            raise ValueError(f"{path.name}:{number} 九宫格编码不一致")
        if name not in positions:
            continue
        i = positions[name]
        if kept[i][1] != reading:
            raise ValueError(f"{path.name}:{number} 专名读音有变，需重新核对")
        if override != "-":
            kept[i] = (name, reading, int(override))
        if phrase in positions or phrase in base or phrase in minus:
            continue
        if phrase in blocklist:
            blocked.append(phrase)
            continue
        kept.append((phrase, code, 1))


def build(pack, kind, path, words, chars, blocklist, out, sections=None, blocked_dir=None, minus=frozenset(), extra=None, shipped=None):
    rows = read_words(kind, path)
    base = shipped if shipped is not None else words
    if pack in SELF_FIRST and (SRC / SELF_FIRST[pack]).exists():
        # 自整理短表排在 tsv 前面（热度记成 tsv 里最高的再加 1），基础词库已有的不收。
        top = max((f for _, f in rows), default=0) + 1
        own = [w for w, _ in read_words("self", SRC / SELF_FIRST[pack]) if w not in base and len(w) > 1]
        rows = [(w, top) for w in own] + rows
    if minus:
        rows = [(w, f) for w, f in rows if w not in minus]
    given = read_readings(path) if kind in TSV_KINDS else {}
    if extra:
        # 自整理的短表后面接上 Wikidata 的 tsv（游戏名，用户 12-16）：短表整体排在前面，tsv 按热度排在后面。
        more = read_words("wikidata", extra)
        rows = [(w, f + len(more)) for w, f in rows] + [(w, len(more) - i) for i, (w, _) in enumerate(more)]
        given = {**read_readings(extra), **given}
    fresh = pack in FRESH_PACKS and words
    common = {c for w in words for c in w} if fresh else None
    if fresh:
        rows = [(w, f) for w, f in rows if w not in base and len(w) > 1]  # 单字在万象单字表里都有
    top = max((f for _, f in rows), default=1)
    seen, kept, skipped, blocked = set(), [], 0, []
    # OSM 的店名是长名字（香港可能有带政治口号的店名），整词匹配拦不住，改用包含匹配（05 核对 PR #127 第 2 条）。
    contains = sorted(blocklist, key=len) if kind in CONTAINS_KINDS else None
    if pack in CONTAINS_SECTIONS:
        contains = sorted(section(sections or {}, CONTAINS_SECTIONS[pack]), key=len)
    for word, freq in rows:
        if word in seen:
            continue
        seen.add(word)
        if word in blocklist or (contains and any(bad in word for bad in contains)):
            blocked.append(word)
            continue
        if common is not None and any(c not in common for c in word):
            skipped += 1
            continue
        code = given.get(word) or (pinyin(word, words, chars) if words else None)
        if not code or not re.fullmatch(r"[a-z]+( [a-z]+)*", code):
            skipped += 1
            continue
        kept.append((word, code, weight(freq, top)))
    source = {"thuocl": "THUOCL 清华大学开放中文词库（github.com/thunlp/THUOCL），MIT 许可，Copyright (c) 2018 THUNLP",
              "wikidata": WIKIDATA_SOURCE, "osm": OSM_SOURCE}.get(kind, "飞地输入法整理")
    if pack in LICENSE_OF:
        source = WIKIDATA_SOURCE
    elif pack in SELF_FIRST:
        brand_guards(pack, kept, base, minus, blocklist, blocked)
        source += "；补充专名及同码日常短语由飞地输入法整理"
    elif extra:
        source = f"飞地输入法整理；另有部分名称来自 {WIKIDATA_SOURCE}"
    elif kind == "gov":
        source = f"名称整理自{GOV_SOURCE[pack.split('_')[0]]}等公开发布的政府文件；只取名称，拼音标注、筛选和整理由飞地输入法完成；与发布机关无关"
    target = out / f"ext_{pack}.dict.yaml"
    header = f"# 飞地输入法扩展词库 · 来源：{source}\n# 由 scripts/build-ext-dicts.py 生成，拼音按万象拼音词库标注。\n"
    version = write_dict(target, header, f"ext_{pack}", "".join(f"{word}\t{code}\t{w}\n" for word, code, w in kept))
    # Wikidata 的过滤结果可能很长、有敏感人名，只写文件不打印。
    shown = '：' + '、'.join(blocked) if blocked and kind not in TSV_KINDS else ''
    print(f"  {pack}: {len(kept)} 条，版本 {version}（{'生僻字或' if fresh else ''}查不到读音 {skipped}，过滤 {len(blocked)}{shown}）")
    if kind in TSV_KINDS:
        # 过表删掉的词交 05 看（05 第三节），和待审文件放一起，不进仓库。
        (path.parent / f"{pack}-blocked.txt").write_text("".join(w + "\n" for w in blocked), encoding="utf-8")
    elif blocked_dir:
        # 别的词库删掉的词写在敏感词表旁边（T108：每个词库删掉的词都交 05），不进仓库。
        (blocked_dir / f"{pack}-blocked.txt").write_text("".join(w + "\n" for w in blocked), encoding="utf-8")
    return manifest_entry(pack, target)


def merged_wikidata(target):
    """词库文件头写着并过 Wikidata 的词（EXTRA_TSV）。"""
    if not target.exists():
        return False
    with target.open(encoding="utf-8") as handle:
        return "Wikidata" in handle.readline()


def manifest_entry(pack, target):
    """builtin.json 里的一条：按词库文件算。"""
    return {"id": pack, "entries": count_entries(target), "version": dict_version(target), "size": target.stat().st_size,
            "sha256": sha256_file(target)}


# 标题里有这些字（代词、语气词），多半是歌名、书名一类的短句，不收。
PRONOUNS = set("的了吗呢吧啊呀哦嘛我你他她它们谁咱俺")
# 切词后有一段全是虚词（「和」「就是」「在这」），也按短句算，不收。
FUNCTION_CHARS = PRONOUNS | set("着过么这那和与及或在是就都也还又再很太最被把让给对从向得地其说要会有没不个")


def segment(word, words):
    """切成万象里有的词，段数最少；切不出的字单独一段。"""
    n = len(word)
    best = [None] * (n + 1)
    best[0] = []
    for i in range(n):
        if best[i] is None:
            continue
        for j in range(i + 1, min(n, i + 8) + 1):
            piece = word[i:j]
            if j - i > 1 and piece not in words:
                continue
            if best[j] is None or len(best[i]) + 1 < len(best[j]):
                best[j] = best[i] + [piece]
    return best[n]


# 音译常用字。两个字都是这些字的标题多半是音译词的半截。
TRANSLIT = set("阿埃艾安奥巴拜班邦贝本比彼波伯博布查达丹德迪蒂丁杜多厄恩法菲费芬丰弗福伏盖冈戈格贡古圭哈海汉豪赫亨胡华霍基吉加贾杰金卡凯坎康柯科克库夸奎昆拉莱兰朗劳勒雷里利莉列林琳卢鲁伦罗洛马玛迈曼梅门蒙米敏莫默穆纳娜奈南内尼涅宁纽努诺欧帕潘佩彭皮珀普奇乔切琼萨塞桑瑟森沙尚舍施什史斯松苏索塔泰坦汤唐特滕提托瓦旺威韦维温沃乌伍西希锡谢辛休雅亚扬耶伊因英尤约泽扎詹兹")


def starts_with_word(rest, words):
    """rest 开头两到四个字是万象里的词。"""
    return any(rest[:k] in words for k in (2, 3, 4) if len(rest) >= k)


WIKIDATA_LICENSE = """景点、机场、地标、餐厅、名人、化学品、品牌与公司、产品与应用词库（ext_lvyou.dict.yaml、ext_renwu.dict.yaml、ext_huaxue.dict.yaml、ext_pinpai.dict.yaml、ext_chanpin.dict.yaml）和游戏名词库里的部分游戏名（ext_gamenames.dict.yaml）来源说明

景点、机场、地标、餐厅、名人、化学品、品牌、产品和游戏名词库：词条名称来自 Wikidata（wikidata.org），按 CC0 1.0 公有领域贡献使用。拼音标注、筛选和整理由飞地输入法完成。
Places, airports, landmarks, restaurants, people, chemicals, brands, products and game titles dictionaries: entry names from Wikidata (wikidata.org), used under CC0 1.0. Pinyin, filtering and curation by Enclave.
観光地・空港・ランドマーク・レストラン・人名・化学品・ブランド・製品・ゲームタイトル辞書：項目名は Wikidata（wikidata.org）から CC0 1.0 のもとで使用しています。ピンインの付与、選別、整理は Enclave が行っています。

CC0 1.0：https://creativecommons.org/publicdomain/zero/1.0/
品牌与公司、产品与应用词库里另有一部分是飞地输入法自己整理的新品牌、新产品名（Wikidata 里还没有中文名的）。
只用了 Wikidata 的中文标签和别名，没有用维基百科的条目正文、摘要或描述。
"""


OSM_LICENSE = """海外餐厅词库（ext_osm.dict.yaml）许可说明

海外餐厅词库：词条名称来自 OpenStreetMap，© OpenStreetMap contributors，按开放数据库许可（ODbL 1.0）使用。
本词库也按 ODbL 1.0 发布：https://opendatacommons.org/licenses/odbl/1-0/
只取了餐厅、咖啡馆的名称（name:zh-Hans、name:zh），没有坐标、地址和其他信息。拼音标注、筛选和整理由飞地输入法完成。
OpenStreetMap 版权和许可：https://www.openstreetmap.org/copyright
"""


BAIKE_LICENSE = """百科词库（ext_baike.dict.yaml）许可说明

来源：中文维基百科条目标题（zh.wikipedia.org），词条由维基百科各位贡献者（Wikipedia contributors）撰写。
标题表取自 fcitx5-pinyin-zhwiki 项目（https://github.com/felixonmars/fcitx5-pinyin-zhwiki，{source}）。
飞地输入法转换为 Rime 格式：重新标注拼音，并按敏感词表过滤、精简到 20 万条。

许可：CC BY-SA 4.0（知识共享 署名-相同方式共享 4.0 国际）
https://creativecommons.org/licenses/by-sa/4.0/
维基媒体的许可说明：https://dumps.wikimedia.org/legal.html

本词库按同一许可分发：可以自由使用、修改和再分发，但需要署名，修改后的版本也要用 CC BY-SA 4.0 发布。
"""


def next_version(old, today):
    """同一天第二次改：2026-11-26 → 2026-11-26.2 → 2026-11-26.3；别的日子写当天。"""
    if old and old.split(".")[0] == today:
        parts = old.split(".", 1)
        n = int(parts[1]) if len(parts) > 1 and parts[1].isdigit() else 1
        return f"{today}.{n + 1}"
    return today


def render_dict(header, name, version, body):
    return f"{header}---\nname: {name}\nversion: \"{version}\"\nsort: by_weight\n...\n{body}"


def write_dict(target, header, name, body):
    """写词库文件，返回版本号。内容（版本号以外）和原来的一样就沿用原版本号，不改文件。"""
    today = date.today().isoformat()
    old_version = None
    if target.exists():
        old = target.read_text(encoding="utf-8")
        m = re.search(r'^version: "([^"]*)"$', old, re.M)
        if m:
            old_version = m.group(1)
            if old == render_dict(header, name, old_version, body):
                return old_version
    version = next_version(old_version, today)
    target.write_text(render_dict(header, name, version, body), encoding="utf-8")
    return version


def sha256_file(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def versioned_url(name, sha):
    """「ext_medical.dict.yaml?v=153c8ba4」：nginx 忽略问号后面，缓存把它当新地址。"""
    return f"{name}?v={sha[:8]}"


def dict_version(path):
    m = re.search(r'^version: "([^"]*)"$', path.read_text(encoding="utf-8"), re.M)
    return m.group(1) if m else ""


def count_entries(path):
    return sum(1 for _ in rime_entries(path))


def read_blocklist(path):
    """一行一个词，# 开头是注释，空行跳过。"""
    return {l.strip() for l in Path(path).read_text(encoding="utf-8").splitlines()
            if l.strip() and not l.strip().startswith("#")}


def read_sections(path):
    """按「# 分类名」分节：{分类注释行（去掉 #）: [词…]}，用于按节做包含匹配（CONTAINS_SECTIONS）。"""
    sections, current = {}, None
    for line in Path(path).read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if line.startswith("#"):
            title = line.lstrip("#").strip()
            # 一节开头可以有好几行注释，只认第一行当节名。
            if current is None or sections.get(current):
                current = title
                sections.setdefault(current, [])
            continue
        if line and current is not None:
            sections[current].append(line)
    return {title: words for title, words in sections.items()}


def section(sections, name):
    """节名里含 name 的那一节。"""
    return next((words for title, words in sections.items() if name in title), [])


def build_baike(path, words, chars, char_freq, blocklist, extra_block, out):
    """维基标题没有词频，按「被别的条目引用得多不多、字常不常用、长度合不合适」打分，取前 20 万条。

    敏感词表按包含匹配（标题里有表里的词就删），其他词包是整词匹配；百科补充屏蔽表（05 审核加的）整词匹配。
    跳过：万象里已经有的词（基础词库能打出来）、不是 2–8 个汉字的、有生僻字（万象单字表里没有）的、
    像歌名或短句的（有代词、语气词，或者切出来有一段全是虚词；派生条目多的照收）。
    分数主要看有多少条别的标题是「它 + 一个词」（「周杰伦」有「周杰伦音乐作品列表」……），这比字频更能分出常被提到的东西；
    再加一点字频（常用字多的排前），4 字以上每多一个字扣一点。"""
    rows, blocked, skipped = [], [], 0
    # 百科标题是整句名字（「六四学潮」「西藏独立」），整词匹配漏得多，这里按包含匹配：误删几个也不缺，词多的是。
    contains = re.compile("|".join(sorted(map(re.escape, (b for b in blocklist if len(b) >= 2)), key=len, reverse=True))) \
        if blocklist else None
    entries = list(rime_entries(path))
    title_set = {text for text, _, _ in entries}
    titles = sorted(title_set)
    seen = set()
    for text, code, _ in entries:
        if text in words or text in seen or not re.fullmatch(r"[\u4e00-\u9fff]{2,8}", text):
            continue
        if text in blocklist or text in extra_block or (contains and contains.search(text)):
            blocked.append(text)
            continue
        if any(c not in char_freq for c in text):
            skipped += 1
            continue
        if len(text) == 2 and all(c in TRANSLIT for c in text):
            continue  # 「斯坦」「阿斯」「卡斯」：音译词的半截，单独打出来没用
        reading = pinyin(text, words, chars)
        if not reading or not re.fullmatch(r"[a-z]+( [a-z]+)*", reading) or len(reading.split()) != len(text):
            reading = code if re.fullmatch(r"[a-z]+( [a-z]+)*", code or "") and len(code.split()) == len(text) else None
        if not reading:
            skipped += 1
            continue
        # 有多少条别的标题是「它 + 一个词」（「延安」→「延安大学」「延安战役」……）：越多越像常被提到的东西。
        # 后面接的必须是万象里的词，「罗伯」→「罗伯特」这种音译词的半截不算。最多数 300 条。
        start = bisect.bisect_right(titles, text)
        end = min(bisect.bisect_left(titles, text + "\U0010ffff", lo=start), start + 300)
        # 「加拿」→「加拿大航空」也不算：「加拿大」本身是标题，这条归它。
        n = len(text)
        derived = sum(1 for t in titles[start:end]
                      if starts_with_word(t[n:], words)
                      and not any(len(t) > n + k and t[:n + k] in title_set for k in (1, 2)))
        # 「我的少年」「和那谁的」这类歌名、句子式标题：常用字多，按字频会排到最前面，又不是词。
        # 有两条以上派生条目的（「进击的巨人」有角色列表、集数列表）照收。
        if derived < 2 and (any(c in PRONOUNS for c in text)
                            or any(all(c in FUNCTION_CHARS for c in p) for p in segment(text, words))):
            continue
        common = sum(min(math.log(char_freq[c] + 1), 12) for c in text) / len(text) / 12
        score = 3 * math.log(1 + derived) + common - 0.4 * max(0, len(text) - 4)
        seen.add(text)
        rows.append((score, text, reading))
    rows.sort(key=lambda r: -r[0])
    kept = rows[:BAIKE_LIMIT]
    target = out / "ext_baike.dict.yaml"
    header = ("# 飞地输入法扩展词库 · 来源：中文维基百科条目标题（zh.wikipedia.org），CC BY-SA 4.0；"
              f"标题表取自 fcitx5-pinyin-zhwiki（github.com/felixonmars/fcitx5-pinyin-zhwiki，{path.name}）\n"
              "# 由 scripts/build-ext-dicts.py 生成，拼音按万象拼音词库标注，按 CC BY-SA 4.0 分发。\n")
    n = len(kept)
    body = "".join(f"{text}\t{reading}\t{max(1, 5 - (5 * i) // max(n, 1))}\n" for i, (_, text, reading) in enumerate(kept))
    version = write_dict(target, header, "ext_baike", body)
    (out / "LICENSE-baike.txt").write_text(BAIKE_LICENSE.format(source=path.name), encoding="utf-8")
    print(f"  baike: {len(kept)} 条，版本 {version}（候选 {len(rows)}，生僻字或查不到读音 {skipped}，"
          f"过滤 {len(blocked)}{'：' + '、'.join(blocked[:30]) + ('…' if len(blocked) > 30 else '') if blocked else ''}）")
    sha = sha256_file(target)
    return {**BAIKE, "entries": len(kept), "size": target.stat().st_size, "version": version,
            "sha256": sha, "url": versioned_url(target.name, sha)}


def previous_baike(out):
    """没给 --baike：目录里上次生成的百科词库还在就沿用（大小、sha256 按文件重算）。"""
    target = out / "ext_baike.dict.yaml"
    if not target.exists():
        return BAIKE
    sha = sha256_file(target)
    return {**BAIKE, "entries": count_entries(target), "size": target.stat().st_size, "version": dict_version(target),
            "sha256": sha, "url": versioned_url(target.name, sha)}


def online_entry(out, pack, kind):
    path = out / f"ext_{pack}.dict.yaml"
    sha = sha256_file(path)
    # App 里许可的写法（ExtDict.License）：自己整理的叫 own，别的和 kind 同名。
    license = LICENSE_OF.get(pack) or ("own" if kind == "self" else kind)
    entry = {"id": pack, "name": ONLINE_NAMES[pack], "license": license, "entries": count_entries(path),
             "size": path.stat().st_size, "version": dict_version(path), "sha256": sha, "url": versioned_url(path.name, sha)}
    if pack in ONLINE_SUMMARIES:
        entry["summary"] = ONLINE_SUMMARIES[pack]
    return entry


GAME_BY_ID = {pack: (platform, aliases.split(), what) for pack, platform, aliases, what in GAME_INFO}


def group_fields(pack):
    """热门词库页的分组（T109）：group、family，游戏再加 platform、aliases 和「收什么」。"""
    if pack in GAME_BY_ID:
        platform, aliases, what = GAME_BY_ID[pack]
        fields = {"group": "game", "family": "game", "platform": platform}
        if pack in HOT_PLATFORMS:
            fields["platforms"] = HOT_PLATFORMS[pack]
        if aliases:
            fields["aliases"] = aliases
        if pack not in ONLINE_SUMMARIES:
            fields["summary"] = {"zh": what, **GAME_SUMMARY_EN_JA.get(pack, GAME_SUMMARY_FALLBACK)}
        return fields
    if pack.startswith("gongye_"):
        return {"group": "industry", "family": "gongye"}
    return {"group": GROUP_OF.get(pack, "common")}


def normalize_title(name):
    return re.sub(r"[0-9]+$", "", re.sub(r"[：·\s]", "", name))


def game_titles():
    """只收了游戏名的游戏：名字得在「游戏名」词库里（不然装上也打不出来），已经有单独词库（名字或简称对上）的不列。"""
    # 对源文件（生成词库时万象已有的游戏名被去掉了，那些本来就打得出来）。
    names = {line.strip() for line in (SRC / "gamenames.txt").read_text(encoding="utf-8").splitlines() if line.strip() and not line.startswith("#")}
    covered = {ONLINE_NAMES[pack]["zh"] for pack in GAME_BY_ID} | {a for _, aliases, _ in GAME_BY_ID.values() for a in aliases}
    titles, missing = [], []
    for line in GAME_TITLES.read_text(encoding="utf-8").splitlines():
        if not line or line.startswith("#"):
            continue
        name, platform = line.split("\t")
        assert platform in GAME_PLATFORMS, line
        if name in covered or normalize_title(name) in covered:
            continue
        if not ({name, name.replace("：", "").replace("·", ""), normalize_title(name)} & names):
            missing.append(name)
            continue
        titles.append({"name": name, "platform": platform})
    if missing:
        print(f"提醒：{len(missing)} 个游戏名不在「游戏名」词库里，没列：{'、'.join(missing)}")
    return titles


@functools.lru_cache(maxsize=None)
def grammar_sha(gram_path):
    """整句模型 391 MB：分块算 sha256，同一次运行只算一次。"""
    digest = hashlib.sha256()
    with open(gram_path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


UNVERSIONED_GRAMMAR = "wanxiang-lts-zh-hans.gram"


def url_file_name(url):
    """地址里的文件名：按 URL 解码、规范化（//、/./、/../、结尾的 /）以后的路径取，和 publish-dicts.sh 的 file_name() 一样
    （%2E 这类转义不会把同一个文件判成两个，0.99 复审 N11、#270 复审 P5）。"""
    import posixpath
    from urllib.parse import unquote, urlsplit
    return posixpath.basename(posixpath.normpath("/" + unquote(urlsplit(url).path).lstrip("/")))


def previous_grammar(out, online_catalog=None):
    """上一份清单里的整句模型。发布时（publish-dicts.sh 给 --online-catalog）以线上清单为准：本地 catalog.json 会被
    --dry-run、本地试跑改掉，拿它当基准会把版本、global 地址弄错（复审 4）。没给时用本地的，再没有用 GRAMMAR。"""
    path = Path(online_catalog) if online_catalog else out / "catalog.json"
    try:
        grammar = json.loads(path.read_text(encoding="utf-8")).get("grammar")
    except (OSError, ValueError):
        grammar = None
    if online_catalog and not grammar:
        sys.exit(f"线上清单（{online_catalog}）里没有整句模型一项，没法发布。")
    return grammar or GRAMMAR


def grammar_entry(previous, gram_path, global_url=None):
    """这次清单里的整句模型。没给 --grammar：上一份（发布时就是线上的）原样沿用。给了：按文件重算，所有检查都在这里，
    main() 开头、重建词库之前调一次，停下来时什么都没改。
      - 过渡（R3、复审 3）：上一份还指着不带 sha 的文件名时，只能先用同一个模型发一次，让清单指向带 sha 的文件名。
      - global 线路（R4）：给了 --grammar-global-url 用它；就是上游那份用上游地址；和上一份一样沿用；别的停下来。
      - 版本：模型没变保留上一份的版本（不让装过的人「更新」一模一样的文件）；变了写当天，同一天第二次加 .2（复审 7）。
      - 大陆地址：保留上一份的主机和路径（以后换成 CDN 也不会被改回源站，复审 8），文件名换成按 sha 命名的。"""
    if not gram_path:
        return previous
    path = Path(gram_path)
    sha = grammar_sha(str(gram_path))
    same = sha == previous.get("sha256")
    urls = dict(previous.get("urls") or GRAMMAR["urls"])
    old_cn = urls.get("cn") or CN_GRAMMAR_BASE + UNVERSIONED_GRAMMAR
    if url_file_name(old_cn) == UNVERSIONED_GRAMMAR and not same:
        sys.exit(f"上一份清单的整句模型还指着不带 sha 的 {UNVERSIONED_GRAMMAR}（sha256 {previous.get('sha256', '')[:8]}…），"
                 f"这次要换成 {sha[:8]}…：拿着那份清单的手机会下到新文件、对旧 sha256。\n"
                 f"先用那份清单里的模型（同样的 sha256）发一次，让清单指向带 sha 的文件名；发完就可以换模型（不带 sha 的文件以后不再变，"
                 f"按 sha 命名的旧文件被清单指过以后留 14 天）。")
    urls["cn"] = old_cn.split("?")[0].rsplit("/", 1)[0] + "/" + grammar_file_name(sha)
    if global_url:
        urls["global"] = global_url
    elif sha == UPSTREAM_GRAMMAR_SHA:
        urls["global"] = GRAMMAR["urls"]["global"]
    elif not same:
        sys.exit(f"--grammar 给的模型（sha256 {sha[:8]}…）和万象上游 LTS 那份（{UPSTREAM_GRAMMAR_SHA[:8]}…）不一样：\n"
                 f"走 global 线路的手机会下到上游那份，和清单的大小、sha256 对不上。\n"
                 f"要是上游 LTS 换了新版、这个文件就是新的那份：加 --grammar-global-url {GRAMMAR['urls']['global']}，"
                 f"并把 build-ext-dicts.py 里 GRAMMAR 的 sha256、size、version 改成新的。\n"
                 f"要是这是我们自己的模型：加 --grammar-global-url <放这个文件的地址>。")
    version = previous["version"] if same else next_version(previous.get("version"), date.today().isoformat())
    return {**previous, "version": version, "size": path.stat().st_size, "sha256": sha, "urls": urls}


def builtin_updates(out):
    """内置词库的服务器版：把 Configs/ExtDicts 里的拷到 builtin/，App 里自带的比它旧时下载这份。"""
    folder = out / "builtin"
    folder.mkdir(parents=True, exist_ok=True)
    updates = []
    for pack, _, _ in BUILTIN:
        src = OUT / f"ext_{pack}.dict.yaml"
        if not src.exists():
            continue
        dst = folder / src.name
        if not dst.exists() or dst.read_bytes() != src.read_bytes():
            shutil.copyfile(src, dst)
        sha = sha256_file(dst)
        updates.append({"id": pack, "entries": count_entries(dst), "size": dst.stat().st_size, "version": dict_version(dst),
                        "sha256": sha, "url": versioned_url(f"builtin/{dst.name}", sha)})
    return updates


def order_dicts(dicts):
    """游戏按热度排（GAME_INFO 的顺序），别的照 ONLINE 的顺序排在前面。"""
    heat = {pack: i for i, (pack, _, _, _) in enumerate(GAME_INFO)}
    return sorted(dicts, key=lambda d: heat.get(d["id"], -1))


def write_catalog(out, dicts, grammar):
    catalog = {
        "schema": 2,
        "updated": datetime.now(timezone(timedelta(hours=8))).isoformat(timespec="seconds"),
        "grammar": grammar,
        "dicts": order_dicts([{**d, **group_fields(d["id"])} for d in dicts]),
        "builtinUpdates": builtin_updates(out),
        "families": FAMILIES,
        "gameTitles": game_titles(),
    }
    (out / "catalog.json").write_text(json.dumps(catalog, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    print(f"清单：{out / 'catalog.json'}（{catalog['updated']}）")


def main():
    args = sys.argv[1:]
    def option(name):
        if name in args:
            i = args.index(name)
            value = args[i + 1]
            del args[i:i + 2]
            return value
        return None
    online_dir = option("--online")
    block_path = option("--blocklist")
    baike_path = option("--baike")
    gram_path = option("--grammar")
    global_url = option("--grammar-global-url")
    if global_url and not gram_path:
        sys.exit("--grammar-global-url 要和 --grammar 一起用")
    online_catalog = option("--online-catalog")
    if online_catalog and not online_dir:
        sys.exit("--online-catalog 要和 --online 一起用")
    # 整句模型一项在重建词库之前算好：检查（过渡、global 线路）不过就停，本地文件都不动（复核 9、复审 4）。
    grammar = grammar_entry(previous_grammar(Path(online_dir), online_catalog), gram_path, global_url) if online_dir else None
    if "--catalog-only" in args:
        if not online_dir:
            sys.exit("--catalog-only 要和 --online 一起用")
        out = Path(online_dir)
        dicts = [previous_baike(out)] + [online_entry(out, pack, kind) for pack, kind, _ in ONLINE
                                         if (out / f"ext_{pack}.dict.yaml").exists()]
        write_catalog(out, dicts, grammar)
        return
    only = set(filter(None, (option("--only") or "").split(",")))
    wikidata_dir = option("--wikidata")
    gov_dir = option("--gov")
    wikidata = Path(wikidata_dir) if wikidata_dir else None
    known = {pack for pack, _, _ in BUILTIN + ONLINE}
    if only - known:
        sys.exit(f"--only 里有不认识的词库：{', '.join(sorted(only - known))}")
    # 只重新生成 Wikidata 词库时拼音已经在 tsv 里，不用万象、THUOCL。
    needs_sources = not only or any(kind not in TSV_KINDS for pack, kind, _ in BUILTIN + ONLINE if pack in only)
    if needs_sources and len(args) < 2:
        sys.exit(__doc__)
    wanxiang, thuocl = (Path(args[0]), Path(args[1])) if len(args) >= 2 else (None, None)
    baike_block_path = option("--baike-blocklist")
    # 整词精确匹配：词和表里一模一样才删，不做包含匹配（见 05 的敏感词表说明）。
    blocklist = read_blocklist(block_path) if block_path else set()
    baike_block = read_blocklist(baike_block_path) if baike_block_path else set()
    sections = read_sections(block_path) if block_path else {}
    blocked_dir = Path(block_path).parent if block_path else None
    if not block_path:
        print("提醒：没给 --blocklist，没过敏感词过滤，只能用于开发测试。")
    words, chars, char_freq = load_readings(wanxiang) if wanxiang else ({}, {}, {})
    shipped = shipped_words(wanxiang) if wanxiang else None

    def source(kind, name):
        """这个词库的源文件；None = 这次不重新生成（沿用现有文件）。"""
        if kind in TSV_KINDS:
            path = wikidata / name if wikidata else None
            return path if path and path.exists() else None
        if kind == "gov":
            # 政府目录词库：scripts/build-gov-dicts.py 整理的名称表；没给 --gov 就沿用现有的词库文件。
            path = Path(gov_dir) / name if gov_dir else None
            return path if path and path.exists() else None
        return (SRC if kind == "self" else thuocl) / name

    def rebuild(pack, kind, name):
        return (not only or pack in only) and source(kind, name) is not None

    OUT.mkdir(parents=True, exist_ok=True)
    print("内置词库：")
    manifest = []
    for pack, kind, name in BUILTIN:
        if rebuild(pack, kind, name):
            manifest.append(build(pack, kind, source(kind, name), words, chars, blocklist, OUT, sections, blocked_dir))
        elif (OUT / f"ext_{pack}.dict.yaml").exists():
            manifest.append(manifest_entry(pack, OUT / f"ext_{pack}.dict.yaml"))
            print(f"  {pack}: 沿用现有文件")
    previous_filtered = True
    try:
        previous_filtered = json.loads((OUT / "builtin.json").read_text(encoding="utf-8")).get("filtered", True)
    except (OSError, ValueError):
        pass
    filtered = bool(block_path) and (not only or previous_filtered)
    (OUT / "builtin.json").write_text(json.dumps({"filtered": filtered, "dicts": manifest}, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    if online_dir:
        out = Path(online_dir)
        out.mkdir(parents=True, exist_ok=True)
        print("在线词库：")
        rebuild_baike = baike_path and (not only or "baike" in only)
        catalog = [build_baike(Path(baike_path), words, chars, char_freq, blocklist, baike_block, out) if rebuild_baike else previous_baike(out)]
        for pack, kind, name in ONLINE:
            extra = wikidata / EXTRA_TSV[pack] if pack in EXTRA_TSV and wikidata and (wikidata / EXTRA_TSV[pack]).exists() else None
            if pack in EXTRA_TSV and not extra and merged_wikidata(out / f"ext_{pack}.dict.yaml"):
                # 上次并过 Wikidata 的词，这次没给 --wikidata：重新生成会把那部分丢掉，沿用现有文件。
                print(f"  {pack}: 没给 --wikidata（{EXTRA_TSV[pack]}），沿用现有文件")
            elif rebuild(pack, kind, name):
                minus = {w for w, _ in read_words("thuocl", thuocl / MINUS_THUOCL[pack])} if pack in MINUS_THUOCL else frozenset()
                build(pack, kind, source(kind, name), words, chars, blocklist, out, sections, blocked_dir, minus, extra, shipped)
            elif (out / f"ext_{pack}.dict.yaml").exists():
                print(f"  {pack}: 沿用现有文件")
            else:
                continue
            catalog.append(online_entry(out, pack, kind))
        # THUOCL 的 MIT 许可原文跟在线词包放在一起分发；Wikidata 词库的来源说明也放一份。
        shutil.copyfile(OUT / "LICENSE-THUOCL.txt", out / "LICENSE-THUOCL.txt")
        (out / "LICENSE-wikidata.txt").write_text(WIKIDATA_LICENSE, encoding="utf-8")
        (out / "LICENSE-osm.txt").write_text(OSM_LICENSE, encoding="utf-8")
        write_catalog(out, catalog, grammar)


if __name__ == "__main__":
    main()
