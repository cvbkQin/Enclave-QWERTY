"""离线验收 T132 词表。python3 -B scripts/test-build-emoji.py"""
import hashlib
import importlib.util
import tempfile
import unittest
from pathlib import Path

spec = importlib.util.spec_from_file_location('emoji', Path(__file__).with_name('build-emoji.py'))
emoji = importlib.util.module_from_spec(spec)
spec.loader.exec_module(emoji)
OUTPUT = emoji.PANEL.with_name('zh_emoji.tsv')
# 48d2da31，CLDR release-49 和 Emoji 17.0，包含原有 EXTRA。
BASE_SHA256 = 'da7d1c958b43e7816e988a12354dd9308cab48d07e47bcd80353f614bc08545e'


class TableTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.lines = OUTPUT.read_text(encoding='utf-8').splitlines()
        cls.table = dict(line.split('\t') for line in cls.lines)
        cls.versions = {line.split('\t')[0]: float(line.split('\t')[1])
                        for line in emoji.PANEL.read_text(encoding='utf-8').splitlines()
                        if line and not line.startswith('#')}
        cls.standard = {emoji.strip(cp): cp for cp in cls.versions}
        cls.add = emoji.load_additions(emoji.ADDITIONS, emoji.PANEL, cls.standard)

    def test_only_additions_and_stable_output(self):
        base = [line for line in self.lines if line.split('\t')[0] not in self.add]
        data = ('\n'.join(base) + '\n').encode('utf-8')
        self.assertEqual(hashlib.sha256(data).hexdigest(), BASE_SHA256)
        self.assertEqual(len(self.lines), len(self.table))
        self.assertEqual(len(self.table), 5041 + len(self.add))
        self.assertGreaterEqual(len(self.add), 144)
        rebuilt = emoji.merge_additions(base, self.add)
        self.assertEqual(OUTPUT.read_bytes(), ('\n'.join(rebuilt) + '\n').encode('utf-8'))

    def test_exact_forms_and_priority(self):
        for word, glyph in {
            '可': '🉑', '祝': '㊗️', '秘': '㊙️', '禁': '🈲', '满': '🈵', '空': '🈳',
            '可乐': '🥤', '冰可乐': '🥤', '可以的': '🉑', '好嘞': '👌', '严禁': '🈲',
            '谢谢啦': '🙏', '申请中': '🈸', '喝奶茶': '🧋',
        }.items():
            self.assertEqual(self.table[word], glyph)
        self.assertEqual(self.table['可以'], '👌 🙆‍♀️ 🙆‍♂️')
        self.assertEqual(self.table['问题'].split()[0], '🙋')
        self.assertEqual({w for w in self.add if len(w) == 1}, set('兔可晴满火牛猴瓜祝禁秘空羊茶虎雨雪鸭'))
        self.assertTrue(self.add.keys().isdisjoint({'好累', '可是', '可能', '可惜', '可疑', '了', '乐'}))

    def test_panel_compatibility(self):
        for word, field in self.table.items():
            icons = field.split(' ')
            self.assertTrue(1 <= len(icons) <= emoji.KEEP, word)
            self.assertEqual(len(icons), len(set(icons)), word)
            for icon in icons:
                self.assertIn(icon, self.versions, word)
                self.assertNotIn(icon, emoji.EXCLUDE, word)
                self.assertFalse(any(ord(c) in emoji.TONES for c in icon), word)
                if word in self.add:
                    self.assertLessEqual(self.versions[icon], 14.0, word)

    def test_conflicts_are_not_silent(self):
        for cp in ('👌', '🉑'):
            with self.subTest(icon=cp), self.assertRaises(ValueError):
                emoji.merge_additions(['可以\t👌'], {'可以': cp})

    def test_invalid_source(self):
        with tempfile.TemporaryDirectory() as root:
            path = Path(root) / 'source.tsv'
            for text in ('可\t🉑\n可\t🉑', '可\t🉑\n可\t👌', '祝\t㊗', '秘\t㊙',
                         '可\t', '祝 ㊗️', '可\t🉑\t', 'abc\t🉑', '\t🉑',
                         '合格\t🈴 🉑', '赞\t👍🏻', '爱\t❤', '错\t字'):
                path.write_text(text, encoding='utf-8')
                with self.subTest(text=text), self.assertRaises(ValueError):
                    emoji.load_additions(path, emoji.PANEL, self.standard)

    def test_qualification_from_unicode_data(self):
        with tempfile.TemporaryDirectory() as root:
            path = Path(root) / 'emoji-test.txt'
            path.write_text('3297 FE0F ; fully-qualified # ㊗️\n3297 ; unqualified # ㊗\n'
                            '1F44D 1F3FB ; fully-qualified # 👍🏻\n', encoding='utf-8')
            self.assertEqual(emoji.load_qualified(path), {'㊗': '㊗️'})


if __name__ == '__main__':
    unittest.main()
