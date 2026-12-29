#!/usr/bin/env python3
"""从 Wikidata 整理公司和品牌（在线词库 pinpai）、产品和应用（在线词库 chanpin）、游戏名（补进在线词库 gamenames）的中文名。
用户 12-16：「现有的词库内容感觉还是太少了，先从中文来说，产品名称、有名的公司名称，游戏的名称、内容、物品等」。

用法（要能上外网。云端连不上 wikidata.org，在 Mac 上跑；一步跑完用 scripts/update-wikidata-dicts.sh brands）：
  python3 scripts/fetch-wikidata-brands.py check                     # 核对下面每个类型编号的英文名，编号写错时先停下
  python3 scripts/fetch-wikidata-brands.py fetch <原始数据目录>
  python3 scripts/fetch-wikidata-brands.py parse <原始数据目录> <万象 dicts 目录> <输出目录>

做法和许可同 fetch-wikidata-names.py（05：项目文件 compliance/词库-Wikidata/许可和审核要求.md）：
- 只取中文标签（label）和别名（alias），CC0 1.0；不取维基百科正文、摘要、描述。
- 简体：zh-hans、zh-cn 标签都收；只有 zh 标签的，字要都在万象词库里出现过（繁体写法不收）。
- 每类按 sitelinks（有多少种语言的维基写了它）设下限，只留有名的；中国大陆、香港、澳门、台湾的公司下限放低。
- 排除：法轮功、神韵、大纪元、新唐人、明慧、飞天大学、全能神（编号和自检同 fetch-wikidata-names.py 的 resolve_orgs）
  本身和关联的公司、媒体、作品（所有者 P127、母公司 P749、创办者 P112、隶属 P361、所属组织 P463、宗教 P140、雇主 P108、所属机构 P1416），
  行业（P452）是博彩、色情的，类型是赌场的。别的交敏感词表和 05 抽查。
- 拼音按万象词库标注（和 build-ext-dicts.py 同一套），万象里已经有的词不收。
- 自己整理的补充短表 scripts/ext-dicts/pinpai.txt、chanpin.txt（Wikidata 里没有或没有中文名的新品牌、新产品）
  不在这里并，由 build-ext-dicts.py 生成词库时并在最前面（SELF_FIRST）。
- 可选的删词表 <输出目录>/rules/brands-drop.txt（一行一个词，# 开头是注释，含敏感名字，不进仓库，和人物规则 rules/drop.txt 同一个做法）：
  三个包里整词相同的都删掉，记进 brands-excluded.tsv，原因写「05 删」。
- User-Agent 写项目地址，不写个人邮箱。App 不访问 Wikidata。

输出目录（不进仓库，和 fetch-wikidata-names.py 同一个目录）：
  pinpai.tsv、chanpin.tsv、youxi.tsv   词\\t拼音\\t热度（sitelinks）
  brands-excluded.tsv                   按规则排除掉的（交 05 备查）
"""
import importlib.util
import json
import re
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / "scripts" / "ext-dicts"


def names_module():
    spec = importlib.util.spec_from_file_location("fetch_wikidata_names", ROOT / "scripts" / "fetch-wikidata-names.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


wd = names_module()

# 中文标签的语种：简体之外加上 zh（很多中国公司只有 zh 标签），zh 的繁体写法在 parse 时按字去掉。
ZH_LANGS = '"zh-hans", "zh-cn", "zh"'

# 类型编号：(中文说明, 英文名（check 用来核对编号没写错）, sitelinks 下限)。只认直接属于这个类型（P31）的条目，不追子类，查询才不超时。
COMPANY_CLASSES = {
    "Q4830453": ("企业", "business", 6),
    "Q783794": ("公司", "company", 4),
    "Q891723": ("上市公司", "public company", 3),
    "Q6881511": ("企业", "enterprise", 4),
    "Q167037": ("公司", "corporation", 4),
    "Q1589009": ("私营公司", "privately held company", 4),
    "Q431289": ("品牌", "brand", 3),
    "Q786820": ("汽车厂商", "automobile manufacturer", 2),
    "Q210167": ("游戏开发商", "video game developer", 3),
    "Q1137109": ("游戏发行商", "video game publisher", 3),
    "Q46970": ("航空公司", "airline", 3),
    "Q22687": ("银行", "bank", 4),
    "Q18388277": ("科技公司", "technology company", 3),
    "Q507619": ("连锁零售", "retail chain", 3),
    "Q18534542": ("连锁餐厅", "restaurant chain", 3),
    "Q2401749": ("电信公司", "telecommunications company", 3),
    "Q18043413": ("连锁超市", "supermarket chain", 3),
    "Q1058914": ("软件公司", "software company", 3),
}
# 中国大陆、香港、澳门、台湾（P17）的公司：上面这些类型里 sitelinks ≥ 1 就收。
CN_COUNTRIES = ["Q148", "Q8646", "Q14773", "Q865"]
CN_MIN_SITELINKS = 1
# 上市公司（P414 上市交易所）：下限低一点，A 股、港股公司大多在这里。
LISTED_MIN_SITELINKS = 2

PRODUCT_CLASSES = {
    "Q3231690": ("车型", "car model", 3),
    "Q8076": ("游戏机", "video game console", 2),
    "Q620615": ("手机应用", "mobile app", 2),
    "Q7397": ("软件", "software", 5),
    "Q166142": ("应用软件", "application software", 4),
    "Q9135": ("操作系统", "operating system", 3),
    "Q19723451": ("手机型号", "smartphone model", 2),
    "Q10929058": ("产品型号", "product model", 3),
    "Q2424752": ("产品", "product", 4),
    "Q9143": ("编程语言", "programming language", 3),
    "Q15056995": ("飞机型号", "aircraft model", 4),
    "Q147538": ("软饮料", "soft drink", 2),
}
# 中国大陆、香港、澳门、台湾出的产品（P17 或 P495 来源国）放低下限。
CN_PRODUCT_MIN_SITELINKS = 1

GAME_CLASSES = {
    "Q7889": ("电子游戏", "video game", 2),
    "Q7058673": ("游戏系列", "video game series", 2),
}
# 中文游戏名本来就少，只要有中文标签就收的下限。
CN_GAME_MIN_SITELINKS = 1

# 排除（05 第二节第 1 步）：和这些组织有关联的不收。组织名单在 fetch-wikidata-names.py（EXCLUDE_ORGS、EXCLUDE_ORG_NAMES），两边共用。
EXCLUDE_ORG_PROPS = ("P127", "P749", "P112", "P361", "P463", "P140", "P108", "P1416", "P1037", "P488")
# 行业（P452）是这些的不收：博彩、色情。类型（P31）是赌场的不收。
EXCLUDE_INDUSTRIES = {"Q11416": "gambling", "Q291": "pornography", "Q4373046": "pornography industry"}
EXCLUDE_CLASSES = {"Q133215": "casino"}
# 单个条目不收：名字里含敏感词表的词，但生成词库时只按整词比对，拦不住（12-16 生成时发现）。只写编号，不写名字。
EXCLUDE_ITEMS = {"Q10893161"}
# 名字里有这些的不收（澳门赌场公司常叫「娱乐场」「博彩」）：
NAME_DENY = ("博彩", "赌场", "娱乐场", "彩票网", "成人用品", "中华民国")
# 「中华民国」12-16 起管所有条目（05 审核意见第一节第 3 条，原来只管地名）。
# 新闻媒体（05 审核意见第一节第 2 条）：非中国大陆的机构，名字里任何位置带这些的都不收（外国公共广播、港台报系一起）；
# 大陆的照收（人民网、北京日报报业集团、各地广播电台）。是不是大陆按国家（P17）= 中国查，见 fetch 的 brands_mainland_orgs。
MEDIA_ANYWHERE = re.compile(r"新闻|报业|报系|时报|媒体|传媒|广播|电视")

LIMITS = {"pinpai": 60_000, "chanpin": 40_000, "youxi": 30_000}


def all_classes():
    return {**COMPANY_CLASSES, **PRODUCT_CLASSES, **GAME_CLASSES,
            **{q: ("", label, 0) for q, label in {**EXCLUDE_INDUSTRIES, **EXCLUDE_CLASSES}.items()},
            }


def check():
    """核对编号：英文标签和写的不一样就列出来（编号记错了会抓到完全不相干的东西）。"""
    classes = all_classes()
    rows = wd.sparql(f"""SELECT ?item ?label WHERE {{
  {wd.values(list(classes))}
  ?item rdfs:label ?label . FILTER(LANG(?label) = "en")
}}""")
    got = {wd.qid(row): row["label"]["value"] for row in rows}
    bad = 0
    for q, (_, expected, _) in classes.items():
        actual = got.get(q, "（没有）")
        ok = actual.lower() == expected.lower()
        bad += not ok
        print(f"  {'✓' if ok else '✗'} {q} 应为 {expected!r}，Wikidata 是 {actual!r}")
    if bad:
        sys.exit(f"{bad} 个编号对不上：改正 fetch-wikidata-brands.py 里的编号再跑")
    print("编号都对。")


def labels_query(qids):
    """简体和 zh 的标签、别名（不要英文，这里只做中文词库）。"""
    return f"""SELECT ?item ?label ?alias WHERE {{
  {wd.values(qids)}
  {{ ?item rdfs:label ?label . FILTER(LANG(?label) IN ({ZH_LANGS})) }}
  UNION
  {{ ?item skos:altLabel ?alias . FILTER(LANG(?alias) IN ({ZH_LANGS})) }}
}}"""


def fetch_set(raw, stem, where):
    """一类条目：先查编号和热度，再按 500 个一批查中文名（每批存 parts/，断了接着下）。只要有中文标签的条目。"""
    if (raw / f"{stem}.json").exists():
        return
    print(f"  {stem} …", flush=True)
    parts = raw / "parts"
    parts.mkdir(parents=True, exist_ok=True)
    ids_path = parts / f"{stem}_ids.json"
    if not ids_path.exists():
        # 只要有中文标签的（大多数外国小公司、小游戏没有中文名，先在编号这一步去掉，后面分批查的量小很多）。
        query = f"""SELECT DISTINCT ?item ?sl WHERE {{
  {where}
  ?item wikibase:sitelinks ?sl .
  FILTER EXISTS {{ ?item rdfs:label ?zh . FILTER(LANG(?zh) IN ({ZH_LANGS})) }}
}}"""
        wd.save(parts, ids_path.name, wd.sparql(query, retries=3))
        time.sleep(1)
    sitelinks = {}
    for row in json.loads(ids_path.read_text(encoding="utf-8")):
        sitelinks[wd.qid(row)] = max(sitelinks.get(wd.qid(row), 0), int(row["sl"]["value"]))
    rows = wd.batched(raw, stem, "labels", sorted(sitelinks), labels_query)
    for row in rows:
        row["sl"] = {"value": str(sitelinks[wd.qid(row)])}
    wd.save(raw, f"{stem}.json", rows)


def fetch_ids(raw, name, query):
    wd.fetch_once(raw, name, query)


def fetch(raw):
    raw.mkdir(parents=True, exist_ok=True)
    countries = " ".join(f"wd:{c}" for c in CN_COUNTRIES)
    print("公司和品牌：")
    for cls, (_, _, minimum) in COMPANY_CLASSES.items():
        fetch_set(raw, f"company_{cls}", f"?item wdt:P31 wd:{cls} ; wikibase:sitelinks ?n . FILTER(?n >= {minimum})")
    classes = " ".join(f"wd:{c}" for c in COMPANY_CLASSES)
    fetch_set(raw, "company_cn", f"""VALUES ?cls {{ {classes} }}
  VALUES ?country {{ {countries} }}
  ?item wdt:P31 ?cls ; wdt:P17 ?country ; wikibase:sitelinks ?n . FILTER(?n >= {CN_MIN_SITELINKS})""")
    fetch_set(raw, "company_listed", f"?item wdt:P414 ?exchange ; wikibase:sitelinks ?n . FILTER(?n >= {LISTED_MIN_SITELINKS})")
    print("产品和应用：")
    for cls, (_, _, minimum) in PRODUCT_CLASSES.items():
        fetch_set(raw, f"product_{cls}", f"?item wdt:P31 wd:{cls} ; wikibase:sitelinks ?n . FILTER(?n >= {minimum})")
    classes = " ".join(f"wd:{c}" for c in PRODUCT_CLASSES)
    fetch_set(raw, "product_cn", f"""VALUES ?cls {{ {classes} }}
  VALUES ?country {{ {countries} }}
  ?item wdt:P31 ?cls ; wdt:P17|wdt:P495 ?country ; wikibase:sitelinks ?n . FILTER(?n >= {CN_PRODUCT_MIN_SITELINKS})""")
    # 中国公司出的产品（制造商 P176、开发者 P178 是中国公司）：所有类型一次查会超时，按类型分开查。
    for cls in PRODUCT_CLASSES:
        fetch_set(raw, f"product_cnmaker_{cls}", f"""VALUES ?country {{ {countries} }}
  ?item wdt:P31 wd:{cls} ; wdt:P176|wdt:P178 ?maker ; wikibase:sitelinks ?n . FILTER(?n >= {CN_PRODUCT_MIN_SITELINKS})
  ?maker wdt:P17 ?country .""")
    print("游戏：")
    for cls, (_, _, minimum) in GAME_CLASSES.items():
        fetch_set(raw, f"game_{cls}", f"?item wdt:P31 wd:{cls} ; wikibase:sitelinks ?n . FILTER(?n >= {minimum})")
        fetch_set(raw, f"game_cn_{cls}", f"""VALUES ?country {{ {countries} }}
  ?item wdt:P31 wd:{cls} ; wdt:P495 ?country ; wikibase:sitelinks ?n . FILTER(?n >= {CN_GAME_MIN_SITELINKS})""")
    # 国家（P17）是中国大陆的公司和机构：新闻媒体规则只放过这些（12-16）。
    company_classes = " ".join(f"wd:{c}" for c in COMPANY_CLASSES)
    fetch_ids(raw, "brands_mainland_orgs.json", f"""SELECT DISTINCT ?item WHERE {{
  {{ VALUES ?cls {{ {company_classes} }} ?item wdt:P31 ?cls . }} UNION {{ ?item wdt:P414 ?exchange . }}
  ?item wdt:P17 wd:Q148 . }}""")
    print("排除名单：")
    props = "|".join(f"wdt:{p}" for p in EXCLUDE_ORG_PROPS)
    orgs = wd.resolve_orgs(raw)
    wd.save(raw, "brands_exclude_orgs_self.json", [{"item": {"value": f"http://www.wikidata.org/entity/{q}"}} for q in orgs])
    for org in orgs:
        # 关联的条目（「?item 属性 组织」），也查反方向（组织的创办者、负责人、所有的公司：「组织 属性 ?item」）。
        fetch_ids(raw, f"brands_exclude_org_v2_{org}.json",
                  f"SELECT DISTINCT ?item WHERE {{ {{ ?item {props} wd:{org} . }} UNION {{ wd:{org} {props} ?item . }} }}")
    for industry in EXCLUDE_INDUSTRIES:
        fetch_ids(raw, f"brands_exclude_industry_{industry}.json",
                  f"SELECT DISTINCT ?item WHERE {{ ?item wdt:P452/wdt:P279* wd:{industry} . }}")
    for cls in EXCLUDE_CLASSES:
        fetch_ids(raw, f"brands_exclude_class_{cls}.json",
                  f"SELECT DISTINCT ?item WHERE {{ ?item wdt:P31/wdt:P279* wd:{cls} . }}")
    print(f"下好了：{raw}")


# MARK: - 整理

PUNCT = re.compile(r"[：:·・•‧∙\s\-—–]")
# 公司全称后面的法律形式，去掉得到简称（「比亚迪股份有限公司」→「比亚迪」）。从长到短试。
LEGAL_SUFFIXES = ("股份有限公司", "有限责任公司", "有限公司", "总公司", "公司")
# 简称再去掉一层（「腾讯控股」→「腾讯」「华为技术」→「华为」）：每组只去一次，去完至少两个字。
MORE_SUFFIXES = (("控股", "集团", "股份"), ("网络科技", "信息技术", "信息科技", "电子科技", "科技", "技术"))
# 全称前面的地名（「深圳市大疆创新科技」→「大疆创新科技」）。只去行政区名，不去「中国」（「中国银行」「中国移动」是名字的一部分）。
PLACE_PREFIX = re.compile(r"^(北京|天津|上海|重庆|河北|山西|辽宁|吉林|黑龙江|江苏|浙江|安徽|福建|江西|山东|河南|湖北|湖南|广东|海南|四川|贵州|云南|"
                          r"陕西|甘肃|青海|内蒙古|广西|西藏|宁夏|新疆|香港|澳门|台湾|深圳|广州|杭州|南京|苏州|武汉|成都|西安|厦门|青岛|宁波|"
                          r"大连|沈阳|长沙|郑州|合肥|福州|济南|无锡|东莞|佛山|珠海|昆明|长春|哈尔滨|石家庄|太原|南昌|南宁|贵阳)(省|市)?")


def company_forms(name):
    """全称（10 个字以内才收）、去掉法律形式的简称、再去掉地名前缀的简称。"""
    forms = {name}
    core = name
    for suffix in LEGAL_SUFFIXES:
        if core.endswith(suffix) and len(core) - len(suffix) >= 2:
            core = core[:-len(suffix)]
            break
    forms.add(core)
    for suffixes in MORE_SUFFIXES:
        for suffix in suffixes:
            if core.endswith(suffix) and len(core) - len(suffix) >= 2:
                core = core[:-len(suffix)]
                forms.add(core)
                break
    for form in list(forms):
        match = PLACE_PREFIX.match(form)
        if match and form != name:
            # 带地名的半截（「深圳市大疆创新」）不收，只收去掉地名的（「大疆创新」）。
            forms.discard(form)
            if len(form) - match.end() >= 2:
                forms.add(form[match.end():])
    return forms


def title_forms(name):
    """「塞尔达传说：旷野之息」→「塞尔达传说旷野之息」和副标题「旷野之息」；「三国志14」→「三国志」（数字不进中文词库）。"""
    pieces = [p for p in re.split(r"[：:]", name) if p]
    forms = {PUNCT.sub("", name)}
    if len(pieces) > 1:
        forms.add(PUNCT.sub("", pieces[0]))
        # 副标题单收（「旷野之息」），「重制版」「决定版」这类版本名不收。
        subtitle = PUNCT.sub("", pieces[-1])
        if not subtitle.endswith("版"):
            forms.add(subtitle)
    return {re.sub(r"[0-9０-９ⅠⅡⅢⅣⅤⅥⅦⅧⅨⅩ]+$", "", form) for form in forms}


# 繁体字：OpenCC 简转繁字表（仓库里 Shared/Traditional/s2t-chars.tsv）里只当繁体用、不当简体用的字（「車」「東」「後」）。
# 万象词库里也混着这些字，只按「万象里出现过」查拦不住（12-16 Mac 上跑出来「福斯汽車」「東部航空」）。
def traditional_chars():
    simp, trad = set(), set()
    for line in (ROOT / "Shared" / "Traditional" / "s2t-chars.tsv").read_text(encoding="utf-8").splitlines():
        key, _, value = line.partition("\t")
        simp.add(key)
        trad.update(value)
    return trad - simp


# 中文标签的写法：有简体（zh-hans、zh-cn）的只用简体；没有简体的才用 zh（多半是港台写法，繁体字再按上面的字表去掉）。
SIMPLIFIED_LANGS = ("zh-hans", "zh-cn")
# 不收的名字（12-16 Mac 上跑出来的杂词）：球队，报刊、通讯社、电视台（媒体名有政治敏感的，也不是产品），维基系列（大陆敏感）。
# 12-16 再加新闻、传媒、网站、论坛、电视、出版社结尾的（「电网」是电力公司，照收）。自整理短表不走这条。
JUNK = re.compile(r"(俱乐部|足球会|篮球会|球会|队|报|日报|晚报|邮报|时报|杂志|周刊|新闻社|通讯社|电视台|广播电台|电台|频道|新闻|传媒|媒体|(?<!电)网|论坛|天文台|电视|卫视|出版社)$|维基")
# 只收中国大陆、港澳台的类型，现在没有。12-16 起不再从 Wikidata 收网站（Q35127）：中文网站名多是新闻、论坛，政治敏感的多；
# 要收的网站和 App 由自整理短表 chanpin.txt 收。
CN_ONLY_CLASSES = set()


def load_names(raw, pattern):
    """{qid: (sitelinks, 标签集合, 别名集合)}：按上面的规则选语种。"""
    by_item = {}
    for path in sorted(raw.glob(pattern)):
        if any(path.name == f"product_{cls}.json" for cls in CN_ONLY_CLASSES):
            continue
        for row in json.loads(path.read_text(encoding="utf-8")):
            q = wd.qid(row)
            sl, names = by_item.get(q, (0, {}))
            sl = max(sl, int(row["sl"]["value"]))
            for key in ("label", "alias"):
                if key in row:
                    lang = row[key].get("xml:lang", "zh")
                    names.setdefault((key, lang), set()).add(row[key]["value"])
            by_item[q] = (sl, names)
    items = {}
    for q, (sl, names) in by_item.items():
        simplified = any(lang in SIMPLIFIED_LANGS for _, lang in names)
        langs = SIMPLIFIED_LANGS if simplified else ("zh",)
        labels = {n for (key, lang), values in names.items() if key == "label" and lang in langs for n in values}
        aliases = {n for (key, lang), values in names.items() if key == "alias" and lang in SIMPLIFIED_LANGS for n in values}
        items[q] = (sl, labels, aliases)
    return items


def parse(raw, wanxiang, out):
    build = wd.readings_module()
    words, chars, _ = build.load_readings(wanxiang)
    # 「已有的词不收」对 App 基础词库实际带的词查（万象按词频裁过），不对整个万象查（12-16）。
    shipped = build.shipped_words(wanxiang)
    simplified = wd.simplified_chars(words)
    traditional = traditional_chars()
    out.mkdir(parents=True, exist_ok=True)
    blocked = set(wd.load_ids(raw, "brands_exclude_*.json")) | EXCLUDE_ITEMS
    # 中国大陆、港澳台的公司、产品、游戏（*_cn*.json）：别名也收（简称、旧名多是常用叫法）；外国的只收标签，
    # 别名里多是港台译名、旧称、外号（「可敬的东印度公司」「新力牌」「空巴」）。
    chinese = set()
    for path in raw.glob("*_cn*.json"):
        chinese.update(wd.qid(row) for row in json.loads(path.read_text(encoding="utf-8")))
    mainland_path = raw / "brands_mainland_orgs.json"
    if not mainland_path.exists():
        sys.exit(f"缺 {mainland_path}：先跑 fetch（12-16 加的查询，已下好的不会重下）")
    mainland = wd.load_ids(raw, "brands_mainland_orgs.json")
    excluded = []
    drop_path = out / "rules" / "brands-drop.txt"
    drop = {line.strip() for line in drop_path.read_text(encoding="utf-8").splitlines()
            if line.strip() and not line.startswith("#")} if drop_path.exists() else set()

    def collect(pattern, forms, aliases_for_all=False, media_rule=False):
        scored = {}
        for q, (sl, labels, aliases) in load_names(raw, pattern).items():
            names = labels | (aliases if aliases_for_all or q in chinese else set())
            for name in map(wd.clean, names):
                if q in blocked or any(word in name for word in NAME_DENY):
                    excluded.append(("排除名单" if q in blocked else "名字", q, name))
                    continue
                if JUNK.search(name):
                    excluded.append(("杂词", q, name))
                    continue
                if media_rule and q not in mainland and MEDIA_ANYWHERE.search(name):
                    excluded.append(("非大陆新闻媒体", q, name))
                    continue
                for form in forms(name):
                    scored[form] = max(scored.get(form, 0), sl)
        return scored

    def finish(pack, scored, extra):
        """万象里已经有的词不收，有繁体或生僻字的不收，标不出拼音的不收。自己整理的短表排在最前面（热度记成最高的再加 1）。"""
        top = max(scored.values(), default=1) + 1
        for word in extra:
            scored[word] = top
        for word in sorted(drop & scored.keys()):
            del scored[word]
            excluded.append(("05 删", "", word))
        rows, skipped, trad = [], 0, 0
        for word, popularity in sorted(scored.items(), key=lambda kv: (-kv[1], kv[0])):
            if word in shipped or not wd.HAN.fullmatch(word):
                continue
            if any(char not in simplified or char in traditional for char in word):
                trad += 1
                continue
            reading = build.pinyin(word, words, chars)
            if not reading or not re.fullmatch(r"[a-z]+( [a-z]+)*", reading) or len(reading.split()) != len(word):
                skipped += 1
                continue
            rows.append((word, reading, popularity))
        rows = rows[:LIMITS[pack]]
        wd.write_tsv(out / f"{pack}.tsv", rows)
        print(f"  {pack}: {len(rows)} 条（标不出拼音 {skipped}，有繁体或生僻字 {trad}）")

    print("公司和品牌：")
    # 自整理短表 pinpai.txt、chanpin.txt 在 build-ext-dicts.py 里并（SELF_FIRST），改短表不用在 Mac 上重跑。
    finish("pinpai", collect("company_*.json", company_forms, media_rule=True), [])
    print("产品和应用：")
    finish("chanpin", collect("product_*.json", title_forms), [])
    print("游戏：")
    # 游戏名自己整理的那份（gamenames.txt）在 build-ext-dicts.py 里并，这里只出 Wikidata 的。游戏的简体别名多是常用叫法（「内鬼杀」），都收。
    finish("youxi", collect("game_*.json", title_forms, aliases_for_all=True), [])
    wd.write_tsv(out / "brands-excluded.tsv", [("# 按规则排除：原因\tWikidata 编号\t名字",)] + excluded)
    print(f"  按规则排除 {len(excluded)} 个名字")
    print(f"整理好了：{out}")


def main():
    args = sys.argv[1:]
    if args == ["check"]:
        check()
    elif len(args) == 2 and args[0] == "fetch":
        fetch(Path(args[1]))
    elif len(args) == 4 and args[0] == "parse":
        parse(Path(args[1]), Path(args[2]), Path(args[3]))
    else:
        sys.exit(__doc__)


if __name__ == "__main__":
    main()
