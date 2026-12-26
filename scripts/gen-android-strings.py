#!/usr/bin/env python3
"""安卓三语界面文字（07-6）：从 iOS 的 L("中文", "English", "日本語") 抽出英文、日文，生成安卓的 strings.xml。

安卓界面用到的每句话登记在 android/app/strings.tsv（制表符分隔，一行一句）：
    键名    中文    English    日本語
英文、日文两列写「-」时，按中文去 iOS 代码（App/、Shared/、Keyboard/ 下的 .swift）里找同一句 L(...)，用 iOS 的译文；
iOS 没有的句子（安卓专有）就自己填。iOS 里的插值 \\(x) 写成 %1$s、%2$s（按中文里出现的先后编号）。

生成：android/app/src/main/res/values{,-en,-ja}/strings_ui.xml。
用法：python3 scripts/gen-android-strings.py [--check]   # --check：生成的和仓库里的不一样就失败（CI 用）
"""
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
TABLE = ROOT / "android/app/strings.tsv"
RES = ROOT / "android/app/src/main/res"
OUT_NAME = "strings_ui.xml"
SWIFT_DIRS = ["App", "Shared", "Keyboard"]


class Literal:
    """一个 Swift 字符串字面量：拼好的文字（插值换成 \\x00 序号 \\x00）和插值表达式列表。"""

    def __init__(self, parts, exprs):
        self.parts = parts
        self.exprs = exprs


def parse_string(src, i):
    """src[i] 是开头的 "。返回 (Literal, 结束后的位置)；遇到多行或原始字符串返回 (None, i+1)。"""
    if src.startswith('"""', i):
        return None, i + 3
    assert src[i] == '"'
    i += 1
    out, exprs = [], []
    while i < len(src):
        c = src[i]
        if c == '"':
            return Literal("".join(out), exprs), i + 1
        if c == "\n":
            return None, i
        if c == "\\":
            n = src[i + 1]
            if n == "(":
                depth, j = 1, i + 2
                while j < len(src) and depth:
                    if src[j] == '"':
                        _, j = parse_string(src, j)
                        continue
                    depth += {"(": 1, ")": -1}.get(src[j], 0)
                    j += 1
                expr = src[i + 2:j - 1].strip()
                if expr not in exprs:
                    exprs.append(expr)
                out.append("\x00%d\x00" % exprs.index(expr))
                i = j
                continue
            if n == "u" and src[i + 2] == "{":
                end = src.index("}", i)
                out.append(chr(int(src[i + 3:end], 16)))
                i = end + 1
                continue
            out.append({"n": "\n", "t": "\t", '"': '"', "\\": "\\", "'": "'", "0": "\0"}.get(n, n))
            i += 2
            continue
        out.append(c)
        i += 1
    return None, i


def skip_space(src, i):
    while i < len(src) and src[i] in " \t\r\n":
        i += 1
    return i


def find_calls(src):
    """所有 L("…", "…", "…")：返回 [(zh, en, ja)]，每个是 Literal。"""
    calls = []
    for m in re.finditer(r'(?<![A-Za-z0-9_.])L\(', src):
        i = skip_space(src, m.end())
        args = []
        while len(args) < 3 and i < len(src) and src[i] == '"':
            lit, i = parse_string(src, i)
            if lit is None:
                break
            args.append(lit)
            i = skip_space(src, i)
            if len(args) < 3:
                if i < len(src) and src[i] == ",":
                    i = skip_space(src, i + 1)
                else:
                    break
        if len(args) == 3:
            calls.append(tuple(args))
    return calls


def render(lit, order):
    """插值换成 %N$s；order：中文里插值表达式的顺序。"""
    def sub(m):
        expr = lit.exprs[int(m.group(1))]
        if expr not in order:
            raise KeyError(expr)
        return "%%%d$s" % (order.index(expr) + 1)
    return re.sub("\x00(\\d+)\x00", sub, lit.parts)


def ios_table():
    table = {}
    for d in SWIFT_DIRS:
        for path in sorted((ROOT / d).rglob("*.swift")):
            for zh, en, ja in find_calls(path.read_text(encoding="utf-8")):
                try:
                    key = render(zh, zh.exprs)
                    value = (render(en, zh.exprs), render(ja, zh.exprs))
                except KeyError:
                    continue
                table.setdefault(key, value)
    return table


def xml_escape(text, formatted):
    text = text.replace("\\", "\\\\").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    text = text.replace("'", "\\'").replace('"', '\\"').replace("\n", "\\n").replace("\t", "\\t")
    if formatted:
        text = re.sub(r"%(?!\d+\$s)", "%%", text)
    if text.startswith(("@", "?")):
        text = "\\" + text
    return text


def load_rows():
    rows, keys = [], set()
    for n, line in enumerate(TABLE.read_text(encoding="utf-8").splitlines(), 1):
        if not line.strip() or line.startswith("#"):
            continue
        cols = line.split("\t")
        if len(cols) != 4:
            sys.exit(f"strings.tsv 第 {n} 行要四列（键名、中文、English、日本語），现在 {len(cols)} 列")
        key, zh, en, ja = cols
        if not re.fullmatch(r"[a-z][a-z0-9_]*", key):
            sys.exit(f"strings.tsv 第 {n} 行键名 {key!r} 只能用小写字母、数字、下划线")
        if key in keys:
            sys.exit(f"strings.tsv 第 {n} 行键名 {key} 重复")
        keys.add(key)
        unescape = lambda s: s.replace("\\n", "\n")
        rows.append((n, key, unescape(zh), unescape(en), unescape(ja)))
    return rows


def build():
    ios = ios_table()
    rows = load_rows()
    langs = {"values": [], "values-en": [], "values-ja": []}
    missing = []
    for n, key, zh, en, ja in rows:
        if en == "-" or ja == "-":
            found = ios.get(zh)
            if not found:
                missing.append(f"  第 {n} 行 {key}：iOS 里没有「{zh}」，英文、日文要自己填")
                continue
            en = found[0] if en == "-" else en
            ja = found[1] if ja == "-" else ja
        for folder, text in (("values", zh), ("values-en", en), ("values-ja", ja)):
            formatted = bool(re.search(r"%\d+\$s", text))
            langs[folder].append((key, xml_escape(text, formatted), formatted or "%" not in text))
    if missing:
        sys.exit("找不到译文：\n" + "\n".join(missing))
    out = {}
    for folder, items in langs.items():
        lines = ['<?xml version="1.0" encoding="utf-8"?>',
                 "<!-- 由 scripts/gen-android-strings.py 从 android/app/strings.tsv 和 iOS 的 L() 生成，别手改。 -->",
                 "<resources>"]
        for key, text, ok in items:
            attr = "" if ok else ' formatted="false"'
            lines.append(f'    <string name="{key}"{attr}>{text}</string>')
        lines.append("</resources>")
        out[RES / folder / OUT_NAME] = "\n".join(lines) + "\n"
    return out


def main():
    check = "--check" in sys.argv
    stale = []
    for path, text in build().items():
        if check:
            if not path.exists() or path.read_text(encoding="utf-8") != text:
                stale.append(str(path.relative_to(ROOT)))
        else:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(text, encoding="utf-8")
    if stale:
        sys.exit("strings.xml 没跟着 strings.tsv 更新，运行 python3 scripts/gen-android-strings.py：\n  " + "\n  ".join(stale))
    print("安卓界面文字：" + ("已是最新" if check else "已生成"))


if __name__ == "__main__":
    main()
