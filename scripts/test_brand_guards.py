"""Run with python3 -B scripts/test_brand_guards.py. No private data or network required."""
import contextlib
import importlib.util
import io
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch


spec = importlib.util.spec_from_file_location("ext", Path(__file__).with_name("build-ext-dicts.py"))
ext = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ext)


class BrandGuards(unittest.TestCase):
    def setUp(self):
        tmp = TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.input = self.root / "chanpin.tsv"
        self.input.write_text("通义千问\ttong yi qian wen\t100\n沃家云盘\two jia yun pan\t3\n"
                              "柴卡\tchai ka\t20\n", encoding="utf-8")
        # Simulate the short list putting both names ahead of scored Wikidata rows.
        (self.root / "chanpin.txt").write_text("通义千问\n沃家云盘\n", encoding="utf-8")
        self.rules = self.root / "brand-guards.tsv"
        self.rules.write_bytes((ext.SRC / self.rules.name).read_bytes())
        self.output = self.root / "ext_chanpin.dict.yaml"

    def generate(self, blocked=(), base=(), minus=()):
        with patch.object(ext, "SRC", self.root), contextlib.redirect_stdout(io.StringIO()):
            ext.build("chanpin", "wikidata", self.input, {}, {}, set(blocked), self.root,
                      shipped=set(base), minus=set(minus))
        rows = list(ext.rime_entries(self.output))
        self.assertEqual(len(rows), len({w for w, _, _ in rows}))
        return {w: (py, weight) for w, py, weight in rows}

    def test_after_normalization_and_no_cross_pack_leak(self):
        self.assertEqual(self.generate(), {
            "通义千问": ("tong yi qian wen", 9), "沃家云盘": ("wo jia yun pan", 5),
            "柴卡": ("chai ka", 3), "同意前文": ("tong yi qian wen", 1),
            "我家云盘": ("wo jia yun pan", 1), "拆卡": ("chai ka", 1)})
        first = self.output.read_bytes()
        self.generate()
        self.assertEqual(self.output.read_bytes(), first)

    def test_filters_and_missing_anchor(self):
        rows = self.generate(blocked={"通义千问", "拆卡"}, base={"我家云盘"})
        self.assertEqual(set(rows), {"沃家云盘", "柴卡"})
        self.assertIn("拆卡", (self.root / "chanpin-blocked.txt").read_text().splitlines())
        rows = self.generate(minus={"柴卡", "同意前文"})
        self.assertNotIn("拆卡", rows)
        self.assertNotIn("同意前文", rows)

    def test_existing_phrase_keeps_its_own_weight(self):
        with self.input.open("a", encoding="utf-8") as f:
            f.write("同意前文\ttong yi qian wen\t100\n")
        self.assertEqual(self.generate()["同意前文"], ("tong yi qian wen", 9))

    def test_bad_rules_and_changed_reading(self):
        first = "chanpin\t柴卡\tchai ka\t3\t拆卡\tchai ka\n"
        for invalid in (first * 2, first.replace("3", "10"), first.replace("chai ka", "chai"),
                        first.replace("chai ka", "chai la", 1), first.replace("chai ka", "chai la")):
            with self.subTest(rule=invalid):
                self.rules.write_text(invalid, encoding="utf-8")
                with self.assertRaises(ValueError):
                    self.generate()

    def test_packaged_data(self):
        out = ext.ROOT / "server" / "dicts"
        catalog = json.loads((out / "catalog.json").read_bytes())
        for pack in ext.SELF_FIRST:
            entry = next(d for d in catalog["dicts"] if d["id"] == pack)
            for key, value in ext.online_entry(out, pack, "wikidata").items():
                self.assertEqual(entry[key], value, (pack, key))
            rows = list(ext.rime_entries(out / f"ext_{pack}.dict.yaml"))
            self.assertEqual(len(rows), len({word for word, _, _ in rows}))
            words = {w: (py, weight) for w, py, weight in rows}
            for line in (ext.SRC / "brand-guards.tsv").read_text(encoding="utf-8").splitlines():
                if not line.startswith(pack + "\t"):
                    continue
                _, name, reading, override, phrase, code = line.split("\t")
                self.assertEqual(words[name][0], reading)
                self.assertEqual(words[phrase], (code, 1))
                if override != "-":
                    self.assertEqual(words[name][1], int(override))
            if pack == "chanpin":
                self.assertEqual(words["通义千问"], ("tong yi qian wen", 9))
            else:
                self.assertEqual(words["自己公司"], ("zi ji gong si", 1))
                self.assertEqual(words["好的软件"], ("hao de ruan jian", 1))


if __name__ == "__main__":
    unittest.main()
