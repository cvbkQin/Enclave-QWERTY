#!/usr/bin/env python3
"""下载专业领域词库（T108）要用的政府公开目录和 Wikidata 化合物名，在 Mac 上跑（云端连不上这些网站）。

需求：项目文件 research/词库扩展/给01的需求.md；合规条件：compliance/词库-专业领域/05意见-第六节四个问题.md。

用法：
  python3 scripts/fetch-gov-catalogs.py all [输出目录]        # 下面三步一起跑（默认输出到 ~/Enclave-QWERTY/wikidata/gov）
  python3 scripts/fetch-gov-catalogs.py stats [输出目录]      # 统计局《统计用产品分类目录》（2010），逐页抓，约上万页
  python3 scripts/fetch-gov-catalogs.py docs [输出目录]       # 医保药品目录、医疗器械分类目录和管制品种目录（排除表核对用）的附件
  python3 scripts/fetch-gov-catalogs.py wikidata [输出目录]   # Wikidata 化合物的中文名（CC0）

跑到一半断了再跑一次就行：下好的页面和文件不重下。

05 的条件：
- 只在开发机上一次性跑，App 不访问这些网站；放慢速度（每个请求间隔 --delay 秒，默认 1 秒）；
  User-Agent 写项目地址，不写个人邮箱。
- 原始页面、附件和中间文件都放在仓库外（输出目录），不进仓库也不上服务器。词库只取名称，整理在
  scripts/build-gov-dicts.py 里做。

输出目录里：
  stats/pages/…            统计局目录的原始页面（缓存）
  stats-rows.tsv           编码\\t名称（编码只用来按大类拆包，不进词库）
  docs/<名字>/…            各目录的附件原文件，docs/<名字>/page.html 是附件所在的公告页
  wikidata-chem.tsv        QID\\tsitelinks\\t简体中文标签\\t简体中文别名（用 | 分隔；build-gov-dicts.py 不用别名）
"""
import gzip
import http.client
import zlib
import json
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from html import unescape
from pathlib import Path

UA = "EnclaveDictBuilder/1.0 (https://github.com/cvbkQin/Enclave-QWERTY)"
DELAY = 1.0

STATS_BASE = "https://www.stats.gov.cn/sj/tjbz/tjypflml/2010/"

# 附件：公告页（从页面里找附件链接）或者附件本身的地址。
DOCS = {
    # 《国家基本医疗保险、生育保险和工伤保险药品目录》（2025 年）印发通知
    "drugs-2025": ["https://www.nhsa.gov.cn/art/2025/12/7/art_104_18970.html"],
    # 《医疗器械分类目录》（2017 年第 104 号公告）
    "devices-2017": ["https://www.nmpa.gov.cn/directory/web/nmpa/xxgk/ggtg/ylqxggtg/ylqxqtggtg/20170904150301406.html",
                     "https://www.nmpa.gov.cn/directory/web/nmpa/images/MjAxN8TqtdoxMDS6xbmruOa4vbz+LmRvY3g=.docx"],
    # 排除表用（05 第 2 节）：麻醉药品和精神药品品种目录（2013 年版）、非药用类管制品种增补目录、易制毒化学品品种目录
    "narcotics-2013": ["https://www.nmpa.gov.cn/directory/web/nmpa/images/yrPSqbzg0qm7r7zgobIyMDEzobMyMzC6xSC4vbz+LmRvYw==.doc"],
    "nonmedical": ["https://www.nmpa.gov.cn/directory/web/nmpa/images/t8fSqdPDwODC6dft0qnGt7rNvqvJ8dKpxre53NbGxrfW1tT2srnEv8K8LmRvY3g=.docx",
                   "https://www.gov.cn/zhengce/zhengceku/202406/content_6958981.htm"],
    "precursors": ["https://www.nmpa.gov.cn/directory/web/nmpa/images/1750820047550069258.doc"],
}
FILE_EXT = (".pdf", ".doc", ".docx", ".xls", ".xlsx", ".wps", ".et", ".zip", ".rar")

WIKIDATA = "https://query.wikidata.org/sparql"
# 化合物（Q11173）；Wikidata 后来把很多常见物质（乙醇、丙酮）改成了「化学实体类型」（Q113145171），一起取。
CHEM_CLASSES = ["Q11173", "Q113145171"]
CHEM_MIN_SITELINKS = 3
BATCH = 500


def get(url, retries=5):
    request = urllib.request.Request(url, headers={"User-Agent": UA, "Accept-Encoding": "gzip, deflate"})
    for attempt in range(retries):
        try:
            with urllib.request.urlopen(request, timeout=60) as response:
                data = response.read()
                # 有的网站不管请求头都回 gzip（应急管理部），按内容头解开。
                encoding = (response.headers.get("Content-Encoding") or "").lower()
                if encoding == "gzip" or data[:2] == b"\x1f\x8b":
                    data = gzip.decompress(data)
                elif encoding == "deflate":
                    data = zlib.decompress(data, -zlib.MAX_WBITS)
                return data, response.headers
        except urllib.error.HTTPError as error:
            if error.code == 404:
                return None, None
            if attempt == retries - 1:
                print(f"  失败 HTTP {error.code}：{url}")
                return None, None
        except (OSError, http.client.HTTPException) as error:
            if attempt == retries - 1:
                print(f"  失败 {error}：{url}")
                return None, None
        time.sleep(5 * (attempt + 1))
    return None, None


def decode(data):
    for encoding in ("utf-8", "gb18030"):
        try:
            return data.decode(encoding)
        except UnicodeDecodeError:
            pass
    return data.decode("gb18030", errors="replace")


def text_of(cell):
    return re.sub(r"\s+", "", unescape(re.sub(r"<[^>]+>", "", cell))).replace("　", "")


def table_rows(html):
    """表格里的（编码, 名称）：一行里第一个 2–10 位数字的格子是编码，它后面第一个不是数字的格子是名称。"""
    rows = []
    for tr in re.findall(r"<tr[^>]*>(.*?)</tr>", html, re.S | re.I):
        cells = [text_of(c) for c in re.findall(r"<td[^>]*>(.*?)</td>", tr, re.S | re.I)]
        for i, cell in enumerate(cells):
            if re.fullmatch(r"\d{2,10}", cell):
                name = next((c for c in cells[i + 1:] if c and not re.fullmatch(r"[\d.]+", c)), None)
                if name:
                    rows.append((cell, name))
                break
    return rows


def links(html, base):
    return [urllib.parse.urljoin(base, unescape(h)) for h in re.findall(r"""href\s*=\s*["']([^"'#]+)["']""", html, re.I)]


def stats(out):
    pages = out / "stats" / "pages"
    pages.mkdir(parents=True, exist_ok=True)
    queue = [STATS_BASE + "index.html"] + [f"{STATS_BASE}{n:02d}.html" for n in range(1, 100)]
    seen, rows, fetched = set(queue), {}, 0
    while queue:
        url = queue.pop(0)
        cache = pages / url[len(STATS_BASE):].replace("/", "_")
        if cache.exists():
            data = cache.read_bytes()
        else:
            data, _ = get(url)
            time.sleep(DELAY)
            fetched += 1
            if data is None:
                continue
            cache.write_bytes(data)
            if fetched % 100 == 0:
                print(f"  已下 {fetched} 页，队列里还有 {len(queue)} 页，已有 {len(rows)} 条")
        html = decode(data)
        for code, name in table_rows(html):
            rows.setdefault(code, name)
        for link in links(html, url):
            if link.startswith(STATS_BASE) and link.endswith(".html") and link not in seen:
                seen.add(link)
                queue.append(link)
    target = out / "stats-rows.tsv"
    target.write_text("".join(f"{c}\t{n}\n" for c, n in sorted(rows.items())), encoding="utf-8")
    print(f"统计局产品目录：{len(rows)} 条（这次新下 {fetched} 页）→ {target}")


def save_file(folder, url, data, headers):
    name = None
    disposition = headers.get("Content-Disposition", "") if headers else ""
    m = re.search(r"filename\*?=(?:UTF-8'')?\"?([^\";]+)", disposition)
    if m:
        raw = urllib.parse.unquote(m.group(1))
        try:
            raw = raw.encode("latin-1").decode("gb18030")
        except (UnicodeEncodeError, UnicodeDecodeError):
            pass
        name = raw
    if not name:
        path = urllib.parse.urlparse(url).path
        query = urllib.parse.parse_qs(urllib.parse.urlparse(url).query)
        name = query.get("filename", [Path(path).name])[0]
    name = re.sub(r"[/\\:]", "_", name)[-120:]
    (folder / name).write_bytes(data)
    return name


def docs(out):
    for key, urls in DOCS.items():
        folder = out / "docs" / key
        folder.mkdir(parents=True, exist_ok=True)
        done = folder / ".done"
        if done.exists():
            print(f"  {key}：已下过（删掉 {done} 可以重下）")
            continue
        got = []
        for url in urls:
            data, headers = get(url)
            time.sleep(DELAY)
            if data is None:
                continue
            is_file = urllib.parse.urlparse(url).path.lower().endswith(FILE_EXT)
            if is_file:
                got.append(save_file(folder, url, data, headers))
                continue
            html = decode(data)
            (folder / "page.html").write_text(html, encoding="utf-8")
            for link in dict.fromkeys(links(html, url)):
                path = urllib.parse.urlparse(link).path.lower()
                if path.endswith(FILE_EXT) or "downfile" in path or "download" in path:
                    file_data, file_headers = get(link)
                    time.sleep(DELAY)
                    if file_data:
                        got.append(save_file(folder, link, file_data, file_headers))
        print(f"  {key}：{len(got)} 个文件 {'、'.join(got)}")
        if got:
            done.write_text("\n".join(got), encoding="utf-8")
        else:
            print(f"    没下到附件。请用浏览器打开 {urls[0]}，把附件存到 {folder}/")


def sparql(query, retries=8):
    data = urllib.parse.urlencode({"query": query}).encode()
    request = urllib.request.Request(WIKIDATA, data=data, headers={
        "User-Agent": UA, "Accept": "application/sparql-results+json",
        "Content-Type": "application/x-www-form-urlencoded"})
    for attempt in range(retries):
        try:
            with urllib.request.urlopen(request, timeout=90) as response:
                return json.loads(response.read().decode("utf-8"))["results"]["bindings"]
        except urllib.error.HTTPError as error:
            if error.code == 429:
                time.sleep(int(error.headers.get("Retry-After", "30")))
                continue
        except (OSError, http.client.HTTPException, json.JSONDecodeError, UnicodeDecodeError):
            pass
        time.sleep(5 * (attempt + 1))
    raise TimeoutError("Wikidata 查询一直失败，过一会儿再跑")


def wikidata(out):
    parts = out / "wikidata-chem-parts"
    parts.mkdir(parents=True, exist_ok=True)
    ids_file = parts / "ids.json"
    if ids_file.exists():
        ids = json.loads(ids_file.read_text(encoding="utf-8"))
    else:
        ids = {}
        for cls in CHEM_CLASSES:
            print(f"  查 {cls} 的条目……")
            rows = sparql(f"""SELECT ?item ?sl WHERE {{
  ?item wdt:P31 wd:{cls}; wikibase:sitelinks ?sl. FILTER(?sl >= {CHEM_MIN_SITELINKS})
}}""")
            for row in rows:
                ids[row["item"]["value"].rsplit("/", 1)[1]] = int(row["sl"]["value"])
            time.sleep(DELAY)
        ids_file.write_text(json.dumps(ids), encoding="utf-8")
    qids = sorted(ids)
    print(f"  {len(qids)} 个化合物（sitelinks ≥ {CHEM_MIN_SITELINKS}），按 {BATCH} 个一批查中文名")
    labels, aliases = {}, {}
    for n in range(0, len(qids), BATCH):
        part = parts / f"names-{n // BATCH:04d}.json"
        if part.exists():
            rows = json.loads(part.read_text(encoding="utf-8"))
        else:
            values = " ".join(f"wd:{q}" for q in qids[n:n + BATCH])
            rows = sparql(f"""SELECT ?item ?label ?kind WHERE {{
  VALUES ?item {{ {values} }}
  {{ ?item rdfs:label ?label. BIND("label" AS ?kind) }} UNION {{ ?item skos:altLabel ?label. BIND("alias" AS ?kind) }}
  FILTER(LANG(?label) IN ("zh-hans", "zh-cn", "zh"))
}}""")
            part.write_text(json.dumps(rows, ensure_ascii=False), encoding="utf-8")
            time.sleep(DELAY)
        for row in rows:
            q = row["item"]["value"].rsplit("/", 1)[1]
            lang = row["label"].get("xml:lang", "")
            name = row["label"]["value"]
            if not is_simplified(name, lang):
                continue
            if row["kind"]["value"] == "label":
                # 简体标签（zh-hans、zh-cn）优先；没有的才用通过简体检查的 zh 标签。
                if lang != "zh" or q not in labels:
                    labels[q] = name
            else:
                aliases.setdefault(q, []).append(name)
    target = out / "wikidata-chem.tsv"
    with target.open("w", encoding="utf-8") as f:
        for q in qids:
            if q in labels:
                f.write(f"{q}\t{ids[q]}\t{labels[q]}\t{'|'.join(dict.fromkeys(aliases.get(q, [])))}\n")
    print(f"Wikidata 化合物：{sum(1 for q in qids if q in labels)} 个有中文名 → {target}")


# 港台化学用字：大陆写「酰」「烃」等，台湾写「醯」「烴」，这几个字本身在 GB2312 里，单靠编码查不出来。
TW_CHEM_CHARS = set("醯烴")


def is_simplified(name, lang):
    """需求第 5 节：繁体转简体或丢弃。不含港台化学用字；只标 zh 的可能是繁体，
    还要能用 GB2312 编码（只含简体常用字）。zh-hans、zh-cn 不查编码，免得丢掉 GB2312 以外的简体化学用字。"""
    if TW_CHEM_CHARS & set(name):
        return False
    if lang in ("zh-hans", "zh-cn"):
        return True
    try:
        name.encode("gb2312")
    except UnicodeEncodeError:
        return False
    return True


def main():
    global DELAY
    args = sys.argv[1:]
    if "--delay" in args:
        i = args.index("--delay")
        DELAY = float(args[i + 1])
        del args[i:i + 2]
    if not args or args[0] not in ("all", "stats", "docs", "wikidata"):
        sys.exit(__doc__)
    out = Path(args[1] if len(args) > 1 else "~/Enclave-QWERTY/wikidata/gov").expanduser()
    out.mkdir(parents=True, exist_ok=True)
    step = args[0]
    if step in ("all", "docs"):
        print("== 附件")
        docs(out)
    if step in ("all", "wikidata"):
        print("== Wikidata 化合物")
        wikidata(out)
    if step in ("all", "stats"):
        print("== 统计局产品目录（慢，约上万页；断了再跑接着下）")
        stats(out)


if __name__ == "__main__":
    main()
