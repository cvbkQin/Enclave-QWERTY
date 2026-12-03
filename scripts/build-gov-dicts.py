#!/usr/bin/env python3
"""把 fetch-gov-catalogs.py 下载的政府公开目录整理成词表（T108：工业品、药品与器械、化学品）。

用法：
  python3 scripts/build-gov-dicts.py [目录]     # 默认 ~/Enclave-QWERTY/wikidata/gov
    [--chem-exclude <化学品排除表.txt>]         # 项目文件 compliance/blocklist/化学品排除表.txt（不进仓库）

读目录里 fetch-gov-catalogs.py 的输出（stats-rows.tsv、docs/…、wikidata-chem.tsv），在 <目录>/lists/ 写：
  gongye_<行业>.txt   工业品，按统计局目录的大类拆包（GONGYE_PACKS），一行一个名称
  yaoxie.txt          药品与器械：医保药品目录（2025）的药品名 + 医疗器械分类目录（2017）的「品名举例」
  huaxue.txt          化学品：危险化学品目录（2015 版）的品名和别名 + Wikidata 化合物中文名（sitelinks ≥ CHEM_MIN_SITELINKS）
  huaxue-excluded.txt 按化学品排除表删掉的词（交 05）
然后 build-ext-dicts.py --gov <目录>/lists 生成词库（标拼音、去掉万象已有的词、过敏感词表）。

05 的条件（compliance/词库-专业领域/05意见-第六节四个问题.md）：
- 只取名称：不取编码、层级、规格参数、说明文字；原目录文件不进仓库也不上服务器（这些词表也放在仓库外）。
- 统计局目录：去掉「，」「（」以后的规格参数，去掉「其他」「其它」开头的、「未列明」的、并列的类名，超过 10 个字的不收。
  只用产品部分（01–46 大类），不用服务部分（47 以后：建筑、运输、金融、党政机关、宗教等）；
  27 医药另由药品词库处理，不进工业品。
- 化学品不收第一类易制毒化学品、管制麻醉药品和精神药品（排除表整词匹配，「# 包含匹配」一节按包含匹配），
  只收正式名和常见别名，不收俗称、黑话、CAS 号和分子式。
"""
import re
import subprocess
import sys
import tempfile
from collections import OrderedDict
from pathlib import Path

# 工业品拆包：词库 id → 统计局目录的两位大类。名字在 build-ext-dicts.py 的 ONLINE_NAMES。
GONGYE_PACKS = {
    "gongye_dianqi": ["39", "44", "45", "46"],                     # 电力电气：电气机械及器材，电力、燃气、水
    "gongye_jixie": ["34", "35", "36", "37"],                      # 机械设备：金属制品、通用设备、专用设备、交通运输设备
    "gongye_dianzi": ["40", "41"],                                 # 电子通信：通信设备、计算机、电子元件，仪器仪表
    "gongye_huagong": ["25", "26", "28", "29", "30"],              # 化工材料：石油加工、化学原料、化学纤维、橡胶、塑料
    "gongye_yejin": ["06", "07", "08", "09", "10", "11", "31", "32", "33", "43"],  # 建材冶金：矿产、建材、钢铁、有色金属、废料
    "gongye_qinggong": [f"{n}" for n in range(13, 25)] + ["42"],   # 轻工纺织：食品饮料、纺织服装、皮革、木材家具、纸、文体用品、工艺品
    "gongye_nonglin": ["01", "02", "03", "04", "05"],              # 农林牧渔
}
MAX_LEN = 10
CHEM_MIN_SITELINKS = 5
HAN = re.compile(r"[一-鿿]{2,%d}" % MAX_LEN)


def write_list(path, names):
    path.write_text("".join(n + "\n" for n in names), encoding="utf-8")


# ---------- 工业品 ----------

def stats_name(name):
    """「交流发电机，P≤750W」→「交流发电机」；None = 不收。"""
    name = re.split(r"[，,（(；;：:]", name)[0].strip()
    if re.match(r"其[他它]", name) or "未列明" in name:
        return None
    if re.search(r"[、及和与或]", name):  # 「发电机及发电机组」：并列的类名
        return None
    if name.endswith("类") or name.startswith(("种用", "相关")):
        return None
    if re.search(r"零件|零部件|配件|附件", name) and len(name) > 4:
        return None
    if re.search(r"服务|量$", name):
        return None
    return name if HAN.fullmatch(name) else None


def gongye(folder, out):
    rows = [l.split("\t") for l in (folder / "stats-rows.tsv").read_text(encoding="utf-8").splitlines() if "\t" in l]
    # 先列层级浅的（大类、中类名更常用），同一层按目录顺序。
    rows.sort(key=lambda r: (len(r[0]), r[0]))
    counts = {}
    for pack, majors in GONGYE_PACKS.items():
        names = OrderedDict()
        for code, raw in rows:
            if code[:2] in majors:
                name = stats_name(raw)
                if name:
                    names.setdefault(name)
        write_list(out / f"{pack}.txt", names)
        counts[pack] = len(names)
    return counts


# ---------- 药品与器械 ----------

DRUG_FORMS = ("注射液|口服溶液|口服混悬液|口服乳剂|口服液|缓释片|控释片|肠溶片|分散片|泡腾片|口崩片|口腔崩解片|咀嚼片|含片|"
              "舌下片|缓释胶囊|肠溶胶囊|软胶囊|胶囊|干混悬剂|混悬液|吸入粉雾剂|吸入气雾剂|吸入溶液|气雾剂|鼻喷雾剂|喷雾剂|"
              "滴眼液|滴耳液|滴鼻液|眼用凝胶|眼膏|乳膏|软膏|凝胶|贴剂|贴片|阴道片|阴道栓|栓|颗粒|散|丸|糖浆|合剂|酊|口溶膜|"
              "片|溶液|乳剂|缓释微球|微球|植入剂")
FORM_ONLY = re.compile(r"[一-鿿]{0,3}(片|丸|胶囊|颗粒|散|糖浆|口服液|膏|丹|栓|合剂|酊|锭|茶|露|注射液)")


def pdf_text(path):
    return subprocess.run(["pdftotext", "-layout", str(path), "-"], capture_output=True, text=True, check=True).stdout


def drug_names(text):
    """医保药品目录：西药（第 8–81 页）、中成药（82–124 页）、协议期内谈判药品（125–190 页，按分类代码 X/Z 分西药、中成药）、
    中药饮片（191 页起，「编号 名称」两栏）。页码以目录 2025 年版为准。"""
    page, cls, names = 0, "X", []
    for line in text.splitlines():
        m = re.search(r"第\s*(\d+)\s*页", line)
        if m:
            page = int(m.group(1))
            continue
        if page < 8:
            continue
        if page >= 191:
            if "不得纳入" in line:
                break  # 后面是不予支付的饮片名单，用顿号连写、会折行，不收
            names += [("饮片", n) for _, n in re.findall(r"(\d+)\s+(\S+)", line)]
            continue
        m = re.match(r"\s*([XZ][A-Z0-9]*)\s", line)
        if m:
            cls = m.group(1)[0]
            continue
        m = re.match(r"\s*[甲乙]\s+★?\(?\d+\)?\s+(\S+)", line)
        if m:
            western = page < 82 or (page >= 125 and cls == "X")
            names.append(("西药" if western else "中成药", m.group(1)))
    return names


def clean_drug(kind, name):
    name = name.replace("（", "(").replace("）", ")").strip("*□★ ")
    base = re.sub(r"\(.*?\)", "", name)
    out = [base]
    for inner in re.findall(r"\((.*?)\)", name):
        parts = inner.split("、")
        # 「三黄片(胶囊)」括号里是剂型，不是别名；「复方甘草甜素(复方甘草酸苷)」是别名。
        if not all(FORM_ONLY.fullmatch(p) for p in parts):
            out += parts
    result = []
    for n in out:
        if kind == "西药":
            n = re.sub(r"^注射用", "", n)
            n = re.sub(f"({DRUG_FORMS})$", "", n)
        # 剂型那一栏混进来的（「口服常释剂型」「口服散剂」「外用冻干制剂」）、折行截断的（「硫酸镁钠钾口服用浓」）
        if n.endswith(("剂型", "注射剂", "肠溶", "口服用浓")) or re.fullmatch(r"(口服|外用|注射|吸入)\S{0,3}剂", n):
            continue
        if HAN.fullmatch(n):
            result.append(n)
    return result


def device_names(path):
    import docx  # python-docx
    names = []
    for table in docx.Document(str(path)).tables:
        header = [c.text.replace("\n", "") for c in table.rows[0].cells]
        if "品名举例" not in header:
            continue
        i = header.index("品名举例")
        for row in table.rows[1:]:
            for part in re.split(r"[、，,；;\n]", row.cells[i].text):
                part = re.sub(r"[（(].*?[）)]", "", part).strip()
                if HAN.fullmatch(part):
                    names.append(part)
    return names


def yaoxie(folder, out):
    drugs = sorted((folder / "docs" / "drugs-2025").glob("*.pdf"), key=lambda p: -p.stat().st_size)
    devices = sorted((folder / "docs" / "devices-2017").glob("*.docx"))
    names = OrderedDict()
    if drugs:
        # 两个附件里大的那个是《药品目录》；小的是《商业健康保险创新药品目录》，不用。
        for kind, raw in drug_names(pdf_text(drugs[0])):
            for n in clean_drug(kind, raw):
                names.setdefault(n)
    n_drugs = len(names)
    for path in devices:
        for n in device_names(path):
            names.setdefault(n)
    write_list(out / "yaoxie.txt", names)
    return {"yaoxie": len(names), "其中药品": n_drugs}


# ---------- 化学品 ----------

def to_text(path):
    """doc、docx、xls、pdf 转成纯文本（pdftotext、LibreOffice）。"""
    if path.suffix.lower() == ".pdf":
        return pdf_text(path)
    with tempfile.TemporaryDirectory() as tmp:
        subprocess.run(["soffice", "--headless", "--convert-to", "txt:Text (encoded):UTF8" if path.suffix.lower() in (".doc", ".docx", ".wps")
                        else "csv:Text - txt - csv (StarCalc):44,34,76", "--outdir", tmp, str(path)],
                       capture_output=True, check=True, timeout=300)
        produced = next(Path(tmp).iterdir())
        return produced.read_text(encoding="utf-8", errors="replace")


def hazardous_names(folder):
    """危险化学品目录（2015 版）：表格每行「序号 品名 别名 CAS 号 备注」；品名和别名里的纯中文名。"""
    names = []
    for key in ("chem-2015", "chem-2026"):
        for path in sorted((folder / "docs" / key).glob("*")):
            if path.suffix.lower() not in (".pdf", ".doc", ".docx", ".xls", ".xlsx", ".wps", ".et"):
                continue
            for line in to_text(path).splitlines():
                for cell in re.split(r"[\t,;；]|\s{2,}", line):
                    for part in re.split(r"[、；;]", cell):
                        part = re.sub(r"[（(].*?[）)]", "", part).strip()
                        if HAN.fullmatch(part):
                            names.append(part)
    return names


def read_exclude(path):
    words, roots, section = set(), [], ""
    for line in Path(path).read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if line.startswith("#"):
            section = line
            continue
        if line and "包含匹配" in section:
            roots.append(line)
        elif line:
            words.add(line)
    return words, roots


def huaxue(folder, out, exclude_path):
    names = OrderedDict()
    for n in hazardous_names(folder):
        names.setdefault(n)
    wd = folder / "wikidata-chem.tsv"
    if wd.exists():
        rows = [l.split("\t") for l in wd.read_text(encoding="utf-8").splitlines()]
        rows = [r for r in rows if len(r) >= 3 and int(r[1]) >= CHEM_MIN_SITELINKS]
        rows.sort(key=lambda r: -int(r[1]))
        for r in rows:
            for n in [r[2]] + (r[3].split("|") if len(r) > 3 and r[3] else []):
                if HAN.fullmatch(n):
                    names.setdefault(n)
    words, roots = read_exclude(exclude_path) if exclude_path else (set(), [])
    kept, excluded = [], []
    for n in names:
        (excluded if n in words or any(root in n for root in roots) else kept).append(n)
    write_list(out / "huaxue.txt", kept)
    write_list(folder / "huaxue-excluded.txt", excluded)
    if not exclude_path:
        print("提醒：没给 --chem-exclude，化学品没按排除表过滤，只能用于开发测试。")
    return {"huaxue": len(kept), "排除": len(excluded)}


def main():
    args = sys.argv[1:]
    exclude = None
    if "--chem-exclude" in args:
        i = args.index("--chem-exclude")
        exclude = args[i + 1]
        del args[i:i + 2]
    folder = Path(args[0] if args else "~/Enclave-QWERTY/wikidata/gov").expanduser()
    out = folder / "lists"
    out.mkdir(exist_ok=True)
    if (folder / "stats-rows.tsv").exists():
        print("工业品：", gongye(folder, out))
    print("药品与器械：", yaoxie(folder, out))
    print("化学品：", huaxue(folder, out, exclude))
    print(f"词表在 {out}/，接着跑 build-ext-dicts.py … --gov {out}")


if __name__ == "__main__":
    main()
