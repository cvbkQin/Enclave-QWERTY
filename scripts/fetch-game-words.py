#!/usr/bin/env python3
"""从游戏官网、官方维基的公开数据整理游戏词表，写到 scripts/ext-dicts/<id>.txt。

用法：
  python3 scripts/fetch-game-words.py fetch <原始数据目录>   # 下载官方数据（要能上外网）
  python3 scripts/fetch-game-words.py parse <原始数据目录>   # 整理成词表

两步分开：下载的原始 JSON 留在原始数据目录（不进仓库），整理规则改了不用重新下载。
只用官方来源，不抓第三方 fan wiki：
  英雄联盟  国服官网 lol.qq.com 的数据（game.gtimg.cn），缺的用 Riot 官方 Data Dragon 的 zh_CN
  王者荣耀  官网 pvp.qq.com 的英雄、装备、召唤师技能、皮肤
  Dota 2    官网 dota2.com 的 datafeed（简体中文）
  原神      米游社「观测枢」（miHoYo 官方维基）
  和平精英  官网 gp.qq.com「游戏资料」的枪械、载具（官网用的 infocms 数据）
词表里只留纯中文的名字（去掉「·」和空格），其余交给 build-ext-dicts.py 标拼音、过敏感词表。
"""
import gzip
import http.client
import json
import re
import sys
import time
import urllib.request
from datetime import date
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "scripts" / "ext-dicts"
UA = {"User-Agent": "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 Safari/605.1.15",
      "Referer": "https://lol.qq.com/"}

OBC = "https://api-takumi-static.mihoyo.com/common/blackboard/ys_obc/v1"

# (保存的文件名, URL)。{ddv} 是 Data Dragon 的最新版本号。
SOURCES = {
    "lol": [
        ("hero_list.json", "https://game.gtimg.cn/images/lol/act/img/js/heroList/hero_list.js"),
        ("items.json", "https://game.gtimg.cn/images/lol/act/img/js/items/items.js"),
        ("dd_versions.json", "https://ddragon.leagueoflegends.com/api/versions.json"),
        ("dd_champion.json", "https://ddragon.leagueoflegends.com/cdn/{ddv}/data/zh_CN/champion.json"),
        ("dd_item.json", "https://ddragon.leagueoflegends.com/cdn/{ddv}/data/zh_CN/item.json"),
        ("dd_summoner.json", "https://ddragon.leagueoflegends.com/cdn/{ddv}/data/zh_CN/summoner.json"),
        ("dd_runes.json", "https://ddragon.leagueoflegends.com/cdn/{ddv}/data/zh_CN/runesReforged.json"),
        ("dd_map.json", "https://ddragon.leagueoflegends.com/cdn/{ddv}/data/zh_CN/map.json"),
    ],
    "wzry": [
        ("herolist.json", "https://pvp.qq.com/web201605/js/herolist.json"),
        ("item.json", "https://pvp.qq.com/web201605/js/item.json"),
        ("summoner.json", "https://pvp.qq.com/web201605/js/summoner.json"),
    ],
    "dota2": [
        ("herolist.json", "https://www.dota2.com/datafeed/herolist?language=schinese"),
        ("itemlist.json", "https://www.dota2.com/datafeed/itemlist?language=schinese"),
    ],
    "genshin": [
        # 「图鉴」栏目（189）一次带回所有子栏目和各自的完整列表。
        ("obc_189.json", OBC + "/home/content/list?app_sn=ys_obc&channel_id=189"),
    ],
    # 官网首页「游戏资料」的枪械、载具两栏（web202411/js/rander_cms_ready.js 里的 id）。
    "hpjy": [
        ("guns.json", "https://fza.qq.com/infocms/data/gp/os/684259ce333f5ab1a4921ee0.json"),
        ("vehicles.json", "https://fza.qq.com/infocms/data/gp/os/684259d4333f5ab1a4921ee8.json"),
    ],
}

NAMES = {
    "lol": "英雄联盟",
    "wzry": "王者荣耀",
    "dota2": "Dota 2",
    "genshin": "原神",
    "hpjy": "和平精英",
    "starrail": "崩坏：星穹铁道",
    "zzz": "绝区零",
    "wuwa": "鸣潮",
    "delta": "三角洲行动",
}
CREDITS = {
    "lol": "英雄联盟国服官网（lol.qq.com）公开数据，Riot Data Dragon zh_CN 补充",
    "wzry": "王者荣耀官网（pvp.qq.com）公开数据",
    "dota2": "Dota 2 官网（dota2.com）datafeed 简体中文",
    "genshin": "米游社「观测枢」原神官方维基（bbs.mihoyo.com/ys/obc）",
    "hpjy": "和平精英官网（gp.qq.com）「游戏资料」枪械、载具，加上飞地整理的常用说法",
    "starrail": "飞地输入法整理的短表，加上米游社「观测枢」星穹铁道官方维基（bbs.mihoyo.com/sr/wiki）",
    "zzz": "飞地输入法整理的短表，加上米游社「观测枢」绝区零官方维基（bbs.mihoyo.com/zzz/wiki）",
    "wuwa": "飞地输入法整理的短表，加上库洛「库街区」鸣潮官方维基（wiki.kurobbs.com）",
    "delta": "飞地输入法整理的短表，加上三角洲行动官网（df.qq.com）公开的干员、地图、载具、武器和地图工具里的区域名",
}
# 观测枢「图鉴」里要收的子栏目，按这个顺序排（越靠前词频越高）；栏目名完全一样才收。
# 不收：角色逸闻 / 彩蛋、成就、任务、活动、地图文本、书籍、名片、教程、洞天摆设等（多是标题或句子，不是名字）。
OBC_WANT = ["角色", "武器", "圣遗物", "敌人", "秘境", "组织", "食物", "背包", "动物", "NPC&商店"]


def get(url, tries=4):
    """下载；连接被中途断开（IncompleteRead）时重试几次。"""
    for attempt in range(tries):
        try:
            # 要 gzip：观测枢图鉴有 7 MB，不压缩时常被中途断开。
            req = urllib.request.Request(url, headers={**UA, "Accept-Encoding": "gzip"})
            with urllib.request.urlopen(req, timeout=60) as resp:
                raw = resp.read()
                if resp.headers.get("Content-Encoding") == "gzip":
                    raw = gzip.decompress(raw)
            break
        except http.client.IncompleteRead:
            if attempt == tries - 1:
                raise
            time.sleep(2 * (attempt + 1))
    for enc in ("utf-8", "gbk"):
        try:
            return raw.decode(enc)
        except UnicodeDecodeError:
            pass
    return raw.decode("utf-8", "replace")


def as_json(text):
    """官网的 .js 有的是 `var x = {...};`，取第一个 { 或 [ 到最后一个 } 或 ]。"""
    text = text.strip()
    start = min([i for i in (text.find("{"), text.find("[")) if i >= 0], default=0)
    end = max(text.rfind("}"), text.rfind("]"))
    return json.loads(text[start:end + 1])


def fetch(raw):
    raw.mkdir(parents=True, exist_ok=True)
    ddv = None
    for game, items in SOURCES.items():
        folder = raw / game
        folder.mkdir(exist_ok=True)
        for name, url in items:
            # 已经下好的不重下（网络不稳时多跑几次补齐缺的）；删掉原始数据目录就全部重下。
            if (folder / name).exists():
                if name == "dd_versions.json":
                    ddv = json.loads((folder / name).read_text(encoding="utf-8"))[0]
                print(f"  {game}/{name}: 已有")
                continue
            if "{ddv}" in url:
                if not ddv:
                    print(f"  {game}/{name}: 跳过（没拿到 Data Dragon 版本号）")
                    continue
                url = url.replace("{ddv}", ddv)
            try:
                data = as_json(get(url))
            except Exception as e:  # noqa: BLE001 — 单个来源失败不影响其他
                print(f"  {game}/{name}: 失败 {e}")
                continue
            (folder / name).write_text(json.dumps(data, ensure_ascii=False), encoding="utf-8")
            if name == "dd_versions.json":
                ddv = data[0]
            print(f"  {game}/{name}: 好")


def clean(name):
    """去掉「·」、空格和括号里的说明；只留纯中文、2–8 个字。"""
    if not isinstance(name, str):
        return None
    name = re.sub(r"[（(【\[].*?[)）】\]]", "", name)
    name = re.sub(r"[·・•\s　\-—]", "", name)
    if not re.fullmatch(r"[一-鿿]{2,8}", name):
        return None
    # 官方数据里的占位、兑换券、活动道具之类，不是游戏里的名字。
    if any(w in name for w in ("占位", "兑换券", "邀请函", "符文等级")):
        return None
    return name


def load(folder, name):
    path = folder / name
    return json.loads(path.read_text(encoding="utf-8")) if path.exists() else None


def parse_lol(f):
    heroes, items, misc = [], [], []
    if data := load(f, "hero_list.json"):
        for h in data.get("hero", []):
            heroes += [h.get("title"), h.get("name")]  # title 是「亚索」，name 是「疾风剑豪」
    if data := load(f, "dd_champion.json"):
        for h in data.get("data", {}).values():
            heroes += [h.get("title"), h.get("name")]
    if data := load(f, "items.json"):
        items += [i.get("name") for i in data.get("items", [])]
    if data := load(f, "dd_item.json"):
        items += [i.get("name") for i in data.get("data", {}).values()]
    if data := load(f, "dd_summoner.json"):
        misc += [s.get("name") for s in data.get("data", {}).values()]
    if data := load(f, "dd_runes.json"):
        for tree in data:
            misc.append(tree.get("name"))
            for slot in tree.get("slots", []):
                misc += [r.get("name") for r in slot.get("runes", [])]
    if data := load(f, "dd_map.json"):
        misc += [m.get("MapName") for m in data.get("data", {}).values()]
    return heroes + misc + items


def parse_wzry(f):
    heroes, skins, items = [], [], []
    for h in load(f, "herolist.json") or []:
        heroes += [h.get("cname"), h.get("title")]
        skins += (h.get("skin_name") or "").split("|")
    items += [i.get("item_name") for i in load(f, "item.json") or []]
    items += [s.get("summoner_name") for s in load(f, "summoner.json") or []]
    return heroes + items + skins


def parse_dota2(f):
    words = []
    if data := load(f, "herolist.json"):
        words += [h.get("name_loc") for h in data.get("result", {}).get("data", {}).get("heroes", [])]
    if data := load(f, "itemlist.json"):
        items = data.get("result", {}).get("data", {}).get("itemabilities", [])
        words += [i.get("name_loc") for i in items if not str(i.get("name", "")).startswith("item_recipe")]
    return words


def parse_genshin(f):
    data = load(f, "obc_189.json")
    if not data:
        return []
    channels = {}
    for root in data.get("data", {}).get("list", []):
        for child in root.get("children") or []:
            channels[child.get("name")] = child.get("list") or []
    words = []
    for name in OBC_WANT:
        words += [c.get("title") for c in channels.get(name, [])]
    return words


# 和平精英官网只列了当前版本的十几把枪和载具；这些是玩家常说的词（原来的占位词表），放在最前面。
HPJY_COMMON = ["吃鸡", "空投", "三级头", "三级甲", "信号圈", "决赛圈", "平底锅", "海岛地图", "雨林地图"]
# 12-03 用户：和平精英太少。飞地按游戏里的叫法补地图、模式、物资、配件、段位和常用说法，排在官网数据后面。
HPJY_EXTRA = ["沙漠地图", "雪地地图", "海岛", "雨林", "雪地", "经典模式", "团队竞技", "军备竞赛", "火力对决", "地铁逃生", "绿洲世界", "突击模式", "安全区", "毒圈", "蓝圈", "轰炸区", "航线", "跳伞", "落地成盒", "舔包", "伏地魔", "天命圈", "苟分", "刚枪", "拉枪线", "卡毒", "跑毒", "圈边", "物资点", "野区", "自闭城", "军事基地", "防空洞", "学校", "医院", "监狱", "机场", "港口", "渔村", "农场", "皮卡多", "圣马丁", "狮城", "一级头", "二级头", "一级甲", "二级甲", "一级包", "二级包", "三级包", "吉利服", "空投箱", "信号枪", "急救包", "医疗箱", "绷带", "止痛药", "能量饮料", "肾上腺素", "手雷", "烟雾弹", "闪光弹", "燃烧瓶", "震爆弹", "红点瞄准镜", "全息瞄准镜", "二倍镜", "三倍镜", "四倍镜", "六倍镜", "八倍镜", "扩容弹匣", "快速弹匣", "消音器", "补偿器", "消焰器", "垂直握把", "直角握把", "半截式握把", "轻型握把", "拇指握把", "战术枪托", "托腮板", "子弹袋", "十字弩", "热血青铜", "不屈白银", "英勇黄金", "坚韧铂金", "不朽星钻", "荣耀皇冠", "超级王牌", "无敌战神", "特种兵", "和平精英"]


def hpjy_list(f, name):
    """infocms 的数据是 {"contents": [...]}，有时直接是列表。"""
    data = load(f, name) or []
    return data.get("contents", []) if isinstance(data, dict) else data


def parse_hpjy(f):
    guns = hpjy_list(f, "guns.json")
    vehicles = hpjy_list(f, "vehicles.json")
    return (HPJY_COMMON + [g.get("name") for g in guns] + [g.get("kindName") for g in guns]
            + [v.get("name") for v in vehicles] + HPJY_EXTRA)


# MARK: - 星穹铁道、绝区零、鸣潮、三角洲行动（用户 12-16：游戏的内容、物品太少）
# 原始数据在 Mac 上下载（云端连不上），放在 <原始数据目录>/<游戏>/：
#   starrail  米游社「观测枢」星穹铁道官方维基：.../blackboard/sr_wiki/v1/home/content/list?app_sn=sr_wiki&channel_id=17 → channel-17.json
#   zzz       米游社「观测枢」绝区零官方维基：.../blackboard/zzz_wiki/v1/home/content/list?app_sn=zzz_wiki&channel_id=<2,6,13,24,30> → channel-<id>.json
#   wuwa      库洛「库街区」鸣潮官方维基：api.kurobbs.com/wiki/core/catalogue/config/getTree（getTree.json）、
#             .../catalogue/item/getPage?catalogueId=<id>（<id>.json），POST，请求头 wiki_type: 9
#   delta     三角洲行动官网 df.qq.com 首页和地图工具页里的公开数据，整理成 names.json：{栏目: [名字]}
# 这几个游戏原来的词表是飞地按官方中文名自己整理的短表（scripts/ext-dicts/<游戏>.txt），整理时短表放在前面，官方数据接在后面。

# 要收的栏目（名字完全一样才收），按这个顺序排。不收：任务、成就、活动、攻略、阅读物、家具、装扮、视频、壁纸这类标题或句子。
OBC_GAMES = {
    "starrail": ["角色", "黄金裔", "光锥", "遗器", "敌对物种", "随宠", "养成材料", "其他材料", "消耗品", "贵重物"],
    "zzz": ["代理人", "邦布", "音擎", "驱动盘", "阵营", "街道", "地图", "敌人", "录像带", "材料"],
}
WUWA_WANT = ["共鸣者", "武器", "声骸", "合鸣效果", "敌人", "名词注释-背景", "万象见闻", "探索报告", "资源", "素材", "可合成道具"]
DELTA_WANT = ["干员", "技能和道具", "地图", "载具", "武器", "区域", "点位"]
# 不是名字的：地图栏里的「××密友同行」是活动关卡标题。
GAME_DENY_SUFFIX = ("密友同行",)


def name_forms(name):
    """「丹恒•饮月」「蜕生·特佩什」：连起来的全名，加上各段（两个字以上）。「瑝珑-梦州-玄方城」这类路径只收各段。"""
    if not isinstance(name, str):
        return []
    name = re.sub(r"[（(【\[].*?[)）】\]]", "", name)
    if "-" in name:
        return [part for part in name.split("-") if part]
    parts = [p for p in re.split(r"[·・•]", name) if p]
    return ([name] if len(parts) > 1 else []) + parts


def obc_channels(data):
    """观测枢的栏目树：{栏目名: [条目标题]}，子栏目也展开。"""
    channels = {}

    def walk(node):
        if isinstance(node, dict):
            if node.get("name") and isinstance(node.get("list"), list):
                channels.setdefault(node["name"], []).extend(item.get("title") for item in node["list"] if isinstance(item, dict))
            for child in node.get("children") or []:
                walk(child)
            for child in (node.get("data") or {}).get("list", []) if isinstance(node.get("data"), dict) else []:
                walk(child)
        elif isinstance(node, list):
            for child in node:
                walk(child)
    walk(data)
    return channels


def self_list(game):
    path = OUT / f"{game}.txt"
    if not path.exists():
        return []
    return [line.strip() for line in path.read_text(encoding="utf-8").splitlines() if line.strip() and not line.startswith("#")]


def parse_obc(game):
    def parser(f):
        channels = {}
        for path in sorted(f.glob("channel-*.json")):
            for name, titles in obc_channels(json.loads(path.read_text(encoding="utf-8"))).items():
                channels.setdefault(name, []).extend(titles)
        words = self_list(game)
        for name in OBC_GAMES[game]:
            for title in channels.get(name, []):
                words += name_forms(title)
        return words
    return parser


def wuwa_records(data):
    """库街区 getPage 的条目：列表里带 name 的字典（字段名不固定，name、title、entryName 都试）。"""
    found = []

    def walk(node):
        if isinstance(node, dict):
            for key in ("records", "results", "list", "items"):
                if isinstance(node.get(key), list):
                    for item in node[key]:
                        if isinstance(item, dict):
                            title = next((item[k] for k in ("name", "title", "entryName", "itemName") if isinstance(item.get(k), str)), None)
                            if title:
                                found.append(title)
            for value in node.values():
                if isinstance(value, (dict, list)):
                    walk(value)
        elif isinstance(node, list):
            for value in node:
                walk(value)
    walk(data)
    return found


def parse_wuwa(f):
    tree = load(f, "getTree.json")
    names = {}

    def walk(node):
        if isinstance(node, dict):
            if "id" in node and "name" in node:
                names[str(node["id"])] = node["name"]
            for value in node.values():
                if isinstance(value, (dict, list)):
                    walk(value)
        elif isinstance(node, list):
            for value in node:
                walk(value)
    walk(tree)
    channels = {}
    for path in f.glob("*.json"):
        if path.stem in names:
            channels.setdefault(names[path.stem], []).extend(wuwa_records(json.loads(path.read_text(encoding="utf-8"))))
    words = self_list("wuwa")
    for name in WUWA_WANT:
        for title in channels.get(name, []):
            words += name_forms(title)
    return words


def parse_delta(f):
    data = load(f, "names.json") or {}
    words = self_list("delta")
    for name in DELTA_WANT:
        for title in data.get(name, []):
            words += name_forms(title)
    return words


PARSERS = {"lol": parse_lol, "wzry": parse_wzry, "dota2": parse_dota2, "genshin": parse_genshin, "hpjy": parse_hpjy,
           "starrail": parse_obc("starrail"), "zzz": parse_obc("zzz"), "wuwa": parse_wuwa, "delta": parse_delta}


def parse(raw):
    today = date.today().isoformat()
    for game, parser in PARSERS.items():
        folder = raw / game
        if not folder.exists():
            print(f"  {game}: 没有原始数据，跳过")
            continue
        seen, words = set(), []
        for w in parser(folder):
            w = clean(w)
            if w and w.endswith(GAME_DENY_SUFFIX):
                continue
            if w and w not in seen:
                seen.add(w)
                words.append(w)
        if not words:
            print(f"  {game}: 一个词都没整理出来，保留原来的词表")
            continue
        target = OUT / f"{game}.txt"
        with target.open("w", encoding="utf-8") as out:
            out.write(f"# {NAMES[game]} · 来源：{CREDITS[game]}，{today} 由 scripts/fetch-game-words.py 整理\n")
            out.write("# 只收名字（英雄、角色、装备、技能、地图），按重要程度排，越靠前词频越高。\n")
            out.write("\n".join(words) + "\n")
        print(f"  {game}: {len(words)} 个词")


def main():
    if len(sys.argv) != 3 or sys.argv[1] not in ("fetch", "parse"):
        sys.exit(__doc__)
    raw = Path(sys.argv[2])
    if sys.argv[1] == "fetch":
        fetch(raw)
    else:
        parse(raw)


if __name__ == "__main__":
    main()
