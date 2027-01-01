"""Rebuild the offline parts table without any network access.

Pass the folder containing kfcd/chaizi at e177ab54ce4edf255315a60593ffecbd8167e96b
and the zi.dict.yaml built by scripts/fetch-rime.sh. See Licenses/LICENSE-chaizi.
"""
from argparse import ArgumentParser
from collections import defaultdict
from hashlib import sha256
from pathlib import Path
import re
import unicodedata

ROOT = Path(__file__).resolve().parents[1]
DIGITS = str.maketrans("abcdefghijklmnopqrstuvwxyz", "22233344455566677778889999")


def verified(path, digest):
    data = path.read_bytes()
    if sha256(data).hexdigest() != digest:
        raise ValueError(f"Unexpected version of {path.name}")
    return data.decode().splitlines()


def build(folder, zi):
    pronunciations = {}
    for row in verified(zi, "6c5ca2c60950c8f78d0c39dbde548d04254149986b38c762c6b7cc6fa4d94ce2"):
        fields = row.split("\t")
        if len(fields) != 3 or not re.fullmatch("[a-z]+", fields[1]):
            continue
        char, reading, weight = fields
        if int(weight) > pronunciations.get(char, ("", -1))[1]:
            pronunciations[char] = reading, int(weight)
    rows = defaultdict(int)
    for mask, filename, digest in [
        (1, "chaizi-jt.txt", "c341a99fc6a4a4f3169279c451ca55057a22603a5d7a520094378f65e817ad26"),
        (2, "chaizi-ft.txt", "474659d99bd43573f24c62cc5c4b19b67169f4e1647ebf0249b0762a59f4d2b7"),
    ]:
        for line in verified(folder / filename, digest):
            word, *splits = line.split("\t")
            if len(word) != 1 or not unicodedata.name(word, "").startswith("CJK UNIFIED IDEOGRAPH-"):
                continue
            for split in splits:
                parts = split.split()
                if len(parts) < 2 or any(p not in pronunciations for p in parts):
                    continue
                sounds = [pronunciations[p][0] for p in parts]
                digits = "".join(sounds).translate(DIGITS)
                reading, weight = pronunciations.get(word, ("", 0))
                rows[digits, word, reading, " ".join(sounds), " ".join(parts), weight] |= mask
    print(len(rows), "forms,", len({r[1] for r in rows}), "characters,",
          len({(r[1], r[3]) for r in rows}), "readings,", len({r[0] for r in rows}), "digit strings")
    return "".join("\t".join(map(str, (*row, rows[row]))) + "\n" for row in sorted(rows)).encode()


if __name__ == "__main__":
    parser = ArgumentParser(description=__doc__)
    parser.add_argument("folder", type=Path)
    parser.add_argument("zi", type=Path, nargs="?", default=ROOT / "Vendor/RimeData/cn_dicts/zi.dict.yaml")
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    table = ROOT / "Keyboard/character_parts.tsv"
    output = build(args.folder, args.zi)
    if args.check:
        if output != table.read_bytes():
            raise SystemExit("Regenerate character_parts.tsv")
    else:
        table.write_bytes(output)
