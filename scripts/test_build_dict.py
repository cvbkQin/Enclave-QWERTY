"""基础词表的错音修订和补词：python3 -B scripts/test_build_dict.py -v

不联网，用一小份假的万象词库跑真正的生成脚本。真实词表和候选排序由 scripts/input-ci 检查。
"""
import importlib.util
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().with_name("build-dict.py")
spec = importlib.util.spec_from_file_location("build_dict", SCRIPT)
build = importlib.util.module_from_spec(spec)
spec.loader.exec_module(build)
DIGITS = str.maketrans("abcdefghijklmnopqrstuvwxyz", "22233344455566677778889999", " ")
# 词频更高的同码词：左边必须排在右边前面。
PAIRS = [("先调整", "小调整"), ("补充锌", "不重新"), ("不充值", "不重置"), ("不好睡觉", "不敢睡觉"),
         ("大空调", "打空调"), ("回头再见", "回头再聊"),
         ("回头再见吧", "回头再聊吧"), ("拿到确认", "麻烦确认"), ("前后回复", "稍后回复")]
UPSTREAM = [("先调整", "xiān tiáo zhěng", 119), ("补充锌", "bǔ chōng xīn", 567), ("不充值", "bù chōng zhí", 210)]


class BuildDict(unittest.TestCase):
    def generate(self, rows):
        with tempfile.TemporaryDirectory() as scratch:
            source, out = Path(scratch) / "wanxiang", Path(scratch) / "out"
            (source / "dicts").mkdir(parents=True)
            for name in [*build.CN_DICTS, "en"]:
                lines = "".join(f"{t}\t{c}\t{w}\n" for t, c, w in (rows if name == "jichu" else []))
                (source / "dicts" / f"{name}.dict.yaml").write_text("---\n...\n" + lines, encoding="utf-8")
            result = subprocess.run([sys.executable, "-I", SCRIPT, source, out], capture_output=True, text=True)
            if result.returncode:
                return result.stderr
            return list(build.entries(out / "cn_dicts" / "jichu.dict.yaml"))

    def upstream(self):
        return UPSTREAM + [(t, c, w) for t, c, w, _, _ in build.READING_FIXES]

    def test_rows_are_replaced_and_added(self):
        old, new = build.corrections()
        rows = self.generate(self.upstream())
        self.assertFalse(set(old) & set(rows))
        self.assertTrue(set(new) <= set(rows))
        self.assertEqual(len(rows), len(UPSTREAM) + len(new))
        self.assertEqual([w for _, _, w in rows], sorted((w for _, _, w in rows), reverse=True))

    def test_same_key_words_keep_their_order(self):
        rows = {text: (code.translate(DIGITS), weight) for text, code, weight in self.generate(self.upstream())}
        for first, second in PAIRS:
            self.assertEqual(rows[first][0], rows[second][0], (first, second))
            self.assertGreater(rows[first][1], rows[second][1], (first, second))

    def test_table_is_well_formed(self):
        _, new = build.corrections()
        self.assertEqual(len({text for text, _, _ in new}), len(new))
        for text, code, weight in new:
            self.assertEqual(len(text), len(code.split()), text)
            self.assertGreaterEqual(weight, build.CN_DICTS["jichu"], text)

    def test_changed_upstream_is_not_silent(self):
        self.assertIn("没有空调", self.generate(self.upstream()[:3] + self.upstream()[4:]))
        self.assertIn("在线会议", self.generate(self.upstream() + [("在线会议", "zài xiàn huì yì", 90)]))


if __name__ == "__main__":
    unittest.main()
