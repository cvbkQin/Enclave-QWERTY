#!/usr/bin/env python3
"""安卓双拼练习的题库（07-4）：从 iOS 的 App/DoublePinyinPracticeData.swift 抽出三级，写成 APK 里的
android/app/src/main/assets/practice/{basic,words,sentences}.tsv（每行「字词<TAB>空格分开的全拼」，和 iOS 同一份）。

iOS 那份由 scripts/practice/gen_practice.py 生成；题库改了以后跑一下这个。
用法：python3 scripts/practice/gen-android-practice.py [--check]   # --check：和仓库里的不一样就失败
"""
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent.parent
SRC = ROOT / "App/DoublePinyinPracticeData.swift"
OUT = ROOT / "android/app/src/main/assets/practice"


def main():
    text = SRC.read_text(encoding="utf-8")
    blocks = dict(re.findall(r'static let (\w+) = """\n(.*?)\n"""', text, re.S))
    check = "--check" in sys.argv
    stale = []
    for level in ("basic", "words", "sentences"):
        body = blocks[level].strip("\n") + "\n"
        path = OUT / f"{level}.tsv"
        if check:
            if not path.exists() or path.read_text(encoding="utf-8") != body:
                stale.append(path.name)
        else:
            OUT.mkdir(parents=True, exist_ok=True)
            path.write_text(body, encoding="utf-8")
    if stale:
        sys.exit("双拼练习题库和 iOS 不一致，跑 python3 scripts/practice/gen-android-practice.py：" + "、".join(stale))
    print("双拼练习题库：" + ("和 iOS 一致" if check else "已生成"))


main()
