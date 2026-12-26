#!/usr/bin/env python3
"""双拼编码表的对照数据：用 Rime 官方的 rime-double-pinyin 方案（和我们自己按键位表生成的规则无关）算每个音节的编码，
写成 Tests/DoublePinyin/codes.tsv，给安卓 :logic 的单元测试对拍（iOS 的 Shared/DoublePinyin.swift 也照同样的键位）。

  git clone https://github.com/rime/rime-double-pinyin /tmp/rime-double-pinyin
  python3 scripts/double-pinyin/make_codes.py /tmp/rime-double-pinyin > Tests/DoublePinyin/codes.tsv

每个音节照方案的 speller/algebra 跑一遍（xform 改写、derive 派生、erase 删掉、xlit 换字母），留下两个字母的结果。
音节表从 Shared/Correction/PinyinTable.swift 读，和纠错的 Python 参考实现一样。
"""
import os, re, subprocess, sys

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..')
SCHEMES = [('flypy', 'double_pinyin_flypy.schema.yaml'), ('ziranma', 'double_pinyin.schema.yaml')]


def syllables():
    src = open(os.path.join(ROOT, 'Shared', 'Correction', 'PinyinTable.swift'), encoding='utf-8').read()
    table = dict(re.findall(r'"(\w*)": "([a-z ]+)"', src))
    return sorted(i + f for i, fs in table.items() for f in fs.split())


def algebra(path):
    rules, inside = [], False
    for line in open(path, encoding='utf-8'):
        s = line.rstrip('\n')
        if s.strip() == 'algebra:':
            inside = True
            continue
        if inside:
            m = re.match(r'^\s+- (.+)$', s)
            if m:
                rules.append(m.group(1).strip())
            elif s.strip().startswith('#'):
                continue
            else:
                break
    return rules


def run(rules, spelling):
    out = {spelling}
    for rule in rules:
        parts = rule.split('/')
        op, a, b = parts[0], parts[1], parts[2] if len(parts) > 2 else ''
        rx = re.compile(a)
        repl = re.sub(r'\$(\d)', r'\\g<\1>', b)
        if op == 'xform':
            out = {rx.sub(repl, s) for s in out}
        elif op in ('derive', 'abbrev'):
            out |= {rx.sub(repl, s) for s in out if rx.search(s)}
        elif op == 'erase':
            out = {s for s in out if not rx.search(s)}
        elif op == 'xlit':
            table = str.maketrans(a, b)
            out = {s.translate(table) for s in out}
        else:
            raise SystemExit('没实现的运算 ' + op)
    return out


def main():
    src = sys.argv[1]
    commit = subprocess.run(['git', '-C', src, 'rev-parse', 'HEAD'], capture_output=True, text=True).stdout.strip()
    print(f'# rime-double-pinyin {commit}，由 scripts/double-pinyin/make_codes.py 生成：方案、音节、编码')
    for scheme, name in SCHEMES:
        rules = algebra(os.path.join(src, name))
        for syllable in syllables():
            for code in sorted(c for c in run(rules, syllable) if len(c) == 2 and c.isalpha() and c.islower()):
                print(f'{scheme}\t{syllable}\t{code}')


if __name__ == '__main__':
    main()
