#!/usr/bin/env python3
"""从飞地已裁剪的万象基础词表生成只读语音纠错索引（CC BY 4.0，沿用 APK 中的署名）。

只用随包基础词表。可选扩展、个人词库和录音不参与。小端/大端主机都输出大端序。
"""
from pathlib import Path
import struct
import sys

FIRST, LAST = 0x4E00, 0x9FFF
TABLES = ("jichu", "duoyin", "diming", "mingren", "yiren")
# 三字词只有两个字能作支撑，比长词更容易跨词误击。
MIN_WEIGHT = {3: 600, 4: 150, 5: 60, 6: 60}
# 低频原字可能是姓名、异体字，宁可放弃纠错。此限制只针对输入端，不限制候选字表。
COMMON_INPUTS = 6500
# 语法成分频繁与相邻词组成另一个合法词组，排除这类候选。
PARTICLES = set("的了着过和是在有我你他她它们这那吗呢啊也都很就而对与")


def entries(root, table):
    with (root / (table + ".dict.yaml")).open(encoding="utf-8") as f:
        for line in f:
            fields = line.rstrip().split("\t")
            if len(fields) == 3 and fields[2].isdigit():
                word, code, weight = fields
                if all(FIRST <= ord(c) <= LAST for c in word):
                    yield word, code, int(weight)


# 与 VoiceLexicon.protectedWord 对应。只用于否决纠错，误命中只会多保留原文。
def protect(bits, word):
    a, b = 0, 0
    for c in word:
        a = a * 65599 + ord(c)
        b = b * 1000003 + ord(c)
    for _ in range(5):
        index = a & 0xffffff
        bits[index >> 3] |= 1 << (index & 7)
        a += b | 1


def build(root, dest):
    primary = {}
    for char, code, _ in entries(root, "zi"):
        if len(char) == 1 and len(primary) < COMMON_INPUTS:
            primary.setdefault(char, code)  # zi 已按权重降序
    syllables = sorted({code for char, code, _ in entries(root, "zi") if len(char) == 1})
    assert 0 < len(syllables) < 512
    codes = {s: i + 1 for i, s in enumerate(syllables)}

    # 只有基础词及长行政区全称可成为目标。人名、低频词等只用于否决候选。
    targets = {}
    for table in ("jichu", "duoyin", "diming"):
        for word, code, weight in entries(root, table):
            n = len(word)
            if n not in MIN_WEIGHT or not PARTICLES.isdisjoint(word):
                continue
            if table == "diming" and n < 5:
                continue
            if table != "diming" and weight < MIN_WEIGHT[n]:
                continue
            if len(code.split(" ")) == n:
                targets[code] = (word, weight)

    # 同一音节串对应多个不同词面就不改，不能只取同音词中权重最高的一个。
    protected = bytearray(1 << 21)
    anchors = {w[1:] for w, _ in targets.values()} | {w[:-1] for w, _ in targets.values()}
    weights = {}
    for table in TABLES:
        for word, code, weight in entries(root, table):
            if len(word) > 6:
                # 长地名的每个位置都要覆盖，即使只听见其中的连续六个字。
                for start in range(len(word) - 5):
                    protect(protected, word[start:start + 6])
            elif len(word) >= 2:
                protect(protected, word)
            if word in anchors:
                weights[word] = max(weights.get(word, 0), weight)
            if code in targets and targets[code][0] != word:
                del targets[code]
    groups = {n: [] for n in MIN_WEIGHT}
    for code, (word, weight) in targets.items():
        key = 0
        for syllable in code.split():
            if syllable not in codes:
                break
            key = (key << 9) | codes[syllable]
        else:
            # 首尾变动时，若剩下一段本身就是更强的词，则边界不明，放弃该位置。
            mask = (1 << len(word)) - 1
            if weights.get(word[1:], 0) >= weight:
                mask &= ~1
            if weights.get(word[:-1], 0) >= weight:
                mask &= ~(1 << (len(word) - 1))
            groups[len(word)].append(((key << 6) | mask, word))

    dest.parent.mkdir(parents=True, exist_ok=True)
    with dest.open("wb") as out:
        out.write(b"FVL1\0\0\0\0")
        for cp in range(FIRST, LAST + 1):
            out.write(struct.pack(">H", codes.get(primary.get(chr(cp)), 0)))
        out.write(protected)
        for n, group in groups.items():
            out.write(struct.pack(">I", len(group)))
            for key, word in sorted(group):
                out.write(struct.pack(">Q", key))
                out.write(word.encode("utf-16-be"))
        size = out.tell() - 8
        out.seek(4)
        out.write(struct.pack(">I", size))
    print("Voice lexicon:", sum(map(len, groups.values())), "phrases")


if __name__ == "__main__":
    build(Path(sys.argv[1]), Path(sys.argv[2]))
