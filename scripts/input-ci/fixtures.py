"""Materialize only the files required by the staged T132/T134 regression in a scratch tree."""
import csv
import hashlib
import json
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
BASE = "48d2da318a12abfa5ab172c9b1464861b73d72fd"
EMOJI = "85e346a9fa1a2c7b7a8e8b794ed83474cc6dea7d"
SUGGEST = "73c6d63b13e5e47b06446ee6a7e610e64697ad4a"
# The reviewed parent is resolved by Git rather than by a moving remote branch.
REVIEW = "f8061c8b943af1ae471d4fae48ca85a37a10451b"
BRAND = "fec6b89c948dfe4f0f7106c6e3d2df66a93f7e68"
CONTEXT = "b7b9680cb8e1a3f290620d8be7f1f0807df206be"
PACKS = ("pinpai", "chanpin")
DIGITS = str.maketrans("abcdefghijklmnopqrstuvwxyz", "22233344455566677778889999", " ")


def check(ok, detail):
    if not ok:
        raise ValueError(detail)


def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT)


def sha(file):
    digest = hashlib.sha256()
    with file.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def table(name, count):
    with (HERE / (name + ".tsv")).open(encoding="utf-8") as stream:
        data = list(csv.reader(stream, delimiter="\t"))
    check(len(data) == count, f"{name} has {len(data)} rows, expected {count}")
    return data


def cases():
    fixed = table("fixed", 409)
    chunks = json.loads((ROOT / "Tests/Correction/chunks.json").read_bytes())
    fixed[184:184] = [(f"C{i:03}", t["text"], t["py"]) for i, t in enumerate(chunks, 1)]
    contrast = table("contrast", 40)
    check(len(fixed) == 675 and len({i for i, _, _ in fixed + contrast}) == 715, "case IDs")
    check(len({py.translate(DIGITS) for _, _, py in contrast}) == 40, "contrast inputs")
    check(not {py.translate(DIGITS) for _, _, py in fixed}.intersection(
        py.translate(DIGITS) for _, _, py in contrast), "contrast overlaps fixed")
    return fixed, contrast


def emoji_cases(fixed):
    # The fixed set already contains S10. Give each input collection its own namespace.
    wanted = table("emoji", 144)
    tests = [(f"target-{i}", "", keys) for i, (keys, _, _) in enumerate(wanted)]
    tests += [(f"ordinary-{i}", "", py.translate(DIGITS)) for i, _, py in fixed[:450]]
    tests += [(f"boundary-{i}", "", keys) for i, (keys,) in enumerate(table("boundaries", 23))]
    check(len({i for i, _, _ in tests}) == 617, "emoji identifiers")
    return wanted, tests


def overlay(dest, revision, marker, paths):
    # An integrated feature is always tested as checked out. Refuse silent restoration after deletion.
    integrated = (ROOT / marker).is_file()
    print(marker, "checkout" if integrated else revision, flush=True)
    if not integrated:
        check(subprocess.call(["git", "merge-base", "--is-ancestor", revision, "HEAD"],
                              cwd=ROOT) == 1, f"Missing {marker} after integration")
    for name in paths:
        path = dest / name
        path.parent.mkdir(parents=True, exist_ok=True)
        if integrated:
            # A preceding overlay may have patched this exact checkout file.
            if not path.exists():
                shutil.copyfile(ROOT / name, path)
        else:
            data = git("show", f"{revision}:{name}")
            # Both #318 and #323 edit RimeEngine. Preserve branch edits, fail on conflicts.
            if not path.exists() and (ROOT / name).is_file():
                shutil.copyfile(ROOT / name, path)
            if path.exists() and path.read_bytes() != data:
                with tempfile.TemporaryDirectory() as scratch:
                    old, new = Path(scratch) / "old", Path(scratch) / "new"
                    old.write_bytes(git("show", f"{BASE}:{name}"))
                    new.write_bytes(data)
                    data = git("merge-file", "-p", str(path), str(old), str(new))
            path.write_bytes(data)


def prepare(dest, *, engine=False):
    print("Testing checkout", git("rev-parse", "HEAD").decode().strip())
    # Keep the approved optional packs isolated from the checkout's 94-pack catalog.
    if (ROOT / "scripts/test_brand_guards.py").exists():
        brands = ROOT
    else:
        check(subprocess.call(["git", "merge-base", "--is-ancestor", BRAND, "HEAD"],
                              cwd=ROOT) == 1, "brand tests removed")
        brands = dest / "brand-snapshot"
        pin = [
            "scripts/build-ext-dicts.py", "scripts/test_brand_guards.py",
            "scripts/ext-dicts/brand-guards.tsv", "server/dicts/catalog.json",
            *(f"server/dicts/ext_{name}.dict.yaml" for name in PACKS),
        ]
        for name in pin:
            target = brands / name
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(git("show", f"{BRAND}:{name}"))
    print("brand tests:", "checkout" if brands == ROOT else BRAND)
    if engine:
        for name in ("Shared", "Keyboard", "Configs/Rime", "Configs/ExtDicts"):
            shutil.copytree(ROOT / name, dest / name)
        (dest / "App").mkdir()
        shutil.copyfile(ROOT / "App/RimeDeployer.swift", dest / "App/RimeDeployer.swift")
        overlay(dest, SUGGEST, "Shared/EmojiCandidate.swift", [
            "Configs/Rime/lua/enclave_t9_state.lua", "Keyboard/EmojiTable.swift",
            "Keyboard/QueuedEngine.swift", "Keyboard/RimeEngine.swift",
            "Shared/EmojiCandidate.swift", "Shared/Rime/EnclaveRime.c", "Shared/Rime/EnclaveRime.h"])
        overlay(dest, CONTEXT, "Shared/NineKeyContext.swift",
                ["Keyboard/RimeEngine.swift", "Shared/NineKeyContext.swift"])
    else:
        (dest / "Keyboard/Emoji").mkdir(parents=True)
        shutil.copyfile(ROOT / "Keyboard/Emoji/emoji_panel.tsv", dest / "Keyboard/Emoji/emoji_panel.tsv")
    overlay(dest, EMOJI, "scripts/test-build-emoji.py", [
        "scripts/build-emoji.py", "scripts/test-build-emoji.py",
        "scripts/emoji-additions.tsv", "Keyboard/Emoji/zh_emoji.tsv"])
    return brands


def verify(path, entry):
    check(path.stat().st_size == entry["size"] and sha(path) == entry["sha256"],
          f"size/digest mismatch: {path.name}")
    data = path.read_text(encoding="utf-8").split("\n...\n", 1)[1]
    rows = [line for line in data.splitlines() if line and not line.startswith("#")]
    check(len(rows) == entry["entries"], f"wrong row count: {path.name}")


def manifests():
    builtins = ROOT / "Configs/ExtDicts"
    entries = json.loads((builtins / "builtin.json").read_bytes())["dicts"]
    check(len(entries) == len({e["id"] for e in entries}) == 11, "builtin packs")
    for entry in entries:
        verify(builtins / ("ext_" + entry["id"] + ".dict.yaml"), entry)
    folder = ROOT / "server/dicts"
    catalog = json.loads((folder / "catalog.json").read_bytes())
    listed = catalog["dicts"] + catalog["builtinUpdates"]
    paths = set()
    for entry in listed:
        name, version = entry["url"].split("?v=")
        path = (folder / name).resolve()
        check(folder in path.parents and version == entry["sha256"][:8], "invalid catalog path/version")
        verify(path, entry)
        paths.add(path)
    check(len(paths) == len(listed) and paths == set(folder.rglob("*.dict.yaml")), "catalog coverage")
    print("Verified", len(entries), "builtins and", len(listed), "server files")


def words(blob):
    return {line.split("\t")[0] for line in blob.decode().split("\n...\n", 1)[1].splitlines()
            if line and not line.startswith("#")}


def test_words(brands):
    removed, present = set(), set()
    for pack in PACKS:
        name = f"server/dicts/ext_{pack}.dict.yaml"
        accepted = words(git("show", f"{REVIEW}:{name}"))
        removed.update(words(git("show", f"{REVIEW}^:{name}")) - accepted)
        present.update(words((brands / name).read_bytes()))
    check(len(removed) == 178 and not removed & present, "reviewed removals changed")
    print("All 178 previous removals remain excluded")


if __name__ == "__main__":
    fixed, _ = cases()
    emoji_cases(fixed)
    print("Preflight: 675 fixed cases, 40 contrast sentences, 617 unique emoji test IDs")
    manifests()
    subprocess.run([sys.executable, "-B", ROOT / "server/dict-sync/test_dict_sync.py", "-v"], check=True)
    with tempfile.TemporaryDirectory() as folder:
        dest = Path(folder)
        brands = prepare(dest)
        test_words(brands)
        for test in (brands / "scripts/test_brand_guards.py", dest / "scripts/test-build-emoji.py",
                     ROOT / "scripts/test_build_dict.py"):
            subprocess.run([sys.executable, "-B", test, "-v"], check=True)
