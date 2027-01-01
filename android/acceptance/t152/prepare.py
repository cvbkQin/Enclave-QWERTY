"""Validation branch only. Compare two pinned Android generators using the identical source."""
import hashlib
import importlib.util
import json
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
SCRIPTS = ROOT / "scripts"
APP = ROOT / "android/app/src"
BASE = "d041587a5578f00c7c80bed40f9ee0c527e7df95"
DELIVERY = "7cddc1e88e11ce975e032ee86a15b894d2f409d1"
WANXIANG = "f9e2d6cf4d63bf2637ab5662e6a94fc0c13bac9f"


def require(test, name):
    if not test:
        raise ValueError(name)


def sha(path, expected=None):
    digest = hashlib.sha256(path.read_bytes()).hexdigest()
    print("T152", path.name, digest)
    if expected:
        require(expected == digest, path.name)
    return digest


def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT)


def fixture():
    sha(HERE / "fixed.tsv", "2a15221daea8d671fbc9b3d1b20c9bf19bb111afd1b78db195cdba2740192a6d")
    sha(HERE / "contrast.tsv", "11a884a7bb19926d658a3dfb626a1bd5fc4591536f3965b89e96556646622d1b")
    chunks = ROOT / "Tests/Correction/chunks.json"
    sha(chunks, "ee6afe78bf92164abd9f7ceb893889dc89d9c887a6f086181c2c060c3da1e8a2")
    rows = (HERE / "fixed.tsv").read_text().splitlines()
    rows[184:184] = [f"C{i:03}\t{r['text']}\t{r['py']}" for i, r in enumerate(json.loads(chunks.read_bytes()), 1)]
    require(len(rows) == 675, "fixed")
    rows.extend((HERE / "contrast.tsv").read_text().splitlines())
    require(len(rows) == 715 == len({row.split("\t")[0] for row in rows}), "incomplete IDs")
    return rows


def module(name):
    spec = importlib.util.spec_from_file_location(name, SCRIPTS / (name + ".py"))
    result = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(result)
    return result


def compare_rows(build, tests, before, after):
    old, new = build.corrections()
    require(len(old) == 12 and len(new) == 28, "patch size")
    require(build.swap_rows(before, old, new) == after, "unrelated changes")
    require(set(before) - set(after) == set(old) and set(after) - set(before) == set(new), "table delta")
    expected = set(new + [(t, build.strip_tones(p), w) for t, p, w in tests.UPSTREAM])
    codes = {t: (p.translate(tests.DIGITS), w) for t, p, w in after if (t, p, w) in expected}
    for a, b in tests.PAIRS:
        require(codes[a][0] == codes[b][0] and codes[a][1] > codes[b][1], "weight order")
    print("T152 generated", len(before), len(after), "reading fixes", len(old), "pairs", len(tests.PAIRS))


def learning_inputs(out):
    # #321: all twenty reverse targets come from these two optional dictionaries.
    # Pin test-only inputs to the same revision as the 993 comparisons.
    ref = "07d54bbce84ec115310dd19d04d75439b2b7d0bc"
    if subprocess.run(["git", "cat-file", "-e", ref], cwd=ROOT, capture_output=True).returncode:
        git("fetch", "--quiet", "--no-tags", "--depth=1", "origin", ref)
    # Read the two *directional* write floors from the approved reference, not by array index.
    refcode = git("show", ref + ":scripts/input-ci/simulator.py")
    require(hashlib.sha256(refcode).hexdigest() ==
            "7f89e9966ac45de67906a588ea0f4815b8fd0c9253068b335205b3fab7f7c250", "unexpected 993 scoring code")
    import re
    match = re.search(rb"writes >= \((\d+) if reverse else (\d+)\)", refcode)
    require(match and match.groups() == (b"98", b"96"), "993 write order")
    backward, forward = (int(n) for n in match.groups())
    (out / "floors.tsv").write_text(f"forward\t{forward}\nreverse\t{backward}\n")
    builtins = json.loads((ROOT / "Configs/ExtDicts/builtin.json").read_bytes())["dicts"]
    require(len(builtins) == 11, "builtin count")
    for item in builtins:
        f = ROOT / "Configs/ExtDicts" / ("ext_" + item["id"] + ".dict.yaml")
        require(f.stat().st_size == item["size"], "builtin size")
        sha(f, item["sha256"])
    catalog = json.loads(git("show", ref + ":server/dicts/catalog.json"))["dicts"]
    optional = ["pinpai", "chanpin"]
    words = set()
    for name in optional:
        item = next(entry for entry in catalog if entry["id"] == name)
        filename = "ext_" + name + ".dict.yaml"
        data = git("show", ref + ":server/dicts/" + filename)
        require(len(data) == item["size"], "pack size")
        path = out / filename
        path.write_bytes(data)
        sha(path, item["sha256"])
        lines = [line for line in data.decode().split("\n...\n", 1)[1].splitlines()
                 if line and not line.startswith("#")]
        require(len(lines) == item["entries"], "pack count")
        words.update(row.split("\t")[0] for row in lines)
    samples = [line.split("\t") for line in (HERE / "learning.tsv").read_text().splitlines()]
    require(len(samples) == 20 and all(b in words for _, b, _ in samples), "missing learning targets")
    (out / "packs.txt").write_text("\n".join([entry["id"] for entry in builtins] + optional))
    print("T152 learning: 11 builtins and 2 optional packs, 20/20 reverse targets present")


def make():
    print("T152 checkout", git("rev-parse", "HEAD").decode().strip(), "delivery", DELIVERY, "base", BASE)
    git("diff", "--exit-code", DELIVERY, "HEAD", "--", "android/app/src/main", "android/logic", "android/engine", "Configs", "scripts", "Shared/Rime", "Keyboard/Emoji")
    sha(SCRIPTS / "build-dict.py", "540a8fccc0955cd04444e10a921829a4a66a0fb80d071cc471f09427e5012ae2")
    sha(SCRIPTS / "test_build_dict.py", "c45bc114be417f3e3fa759541537f4308b5a8074743217ededb99c5e49bf0bfd")
    sha(SCRIPTS / "fetch-rime-android.sh", "4732e14c8e512d1a706d6137555caf025a487f458cefdecf778eae3edf2e5254")
    sha(SCRIPTS / "fetch-rime.sh", "180841735b4a094bba074b645c75fff6b843045f5474b9e856d66a21cfd61700")
    data = APP / "main/assets/rime"
    require((data / "data_version.txt").read_text().startswith(WANXIANG + "-"), "wrong source")
    out = APP / "androidTest/assets/t152"
    out.mkdir(exist_ok=True, parents=True)
    sha(ROOT / "Keyboard/Emoji/zh_emoji.tsv", "29c7b5b6035d5ea93d3ae974967545c7952657b81f3fb82b633945babda8b5b5")
    sha(HERE / "emoji.tsv", "b1c3c97f10da5f3ecf04d4c056148ee3ee954eb59e2b1819bd2a170f4a14f5df")
    sha(HERE / "emoji-readings.tsv", "c095e5b0f4e7346ab7840b7164342831a505dd8f338ad4d0e0045108634f36c5")
    sha(HERE / "boundaries.tsv", "aa370344b02eefa042086a054e96cebfaba85a2f347a024c4d555bfa9d2c919b")
    sha(HERE / "learning.tsv", "d2b4e21ba8bfb4ba1c20386ee090cd17ad331796459a30ab3da7bc7f4d63384d")
    for sample in ("emoji.tsv", "emoji-readings.tsv", "boundaries.tsv", "learning.tsv"):
        shutil.copyfile(HERE / sample, out / sample)
    learning_inputs(out)
    rows = fixture()
    tab = out / "cases.tsv"
    tab.write_text("\n".join(rows) + "\n")
    sha(tab)
    build = module("build-dict")
    tests = module("test_build_dict")
    old, new = build.corrections()
    (out / "targets.tsv").write_text("".join(f"{t}\t{p}\n" for t, p, _ in new))
    (out / "pairs.tsv").write_text("".join(f"{a}\t{b}\n" for a, b in tests.PAIRS))
    with tempfile.TemporaryDirectory() as folder:
        scratch = Path(folder)
        original = scratch / "original.py"
        original.write_bytes(git("show", f"{BASE}:scripts/build-dict.py"))
        sha(original, "9b353e5660c727b92f840dccdc78ce213abc2869eb60ab24c0cbe597cb9c8f5f")
        source = scratch / "upstream"
        git("init", "-q", str(source))
        git("-C", str(source), "fetch", "--quiet", "--depth", "1", "https://github.com/amzxyz/rime_wanxiang.git", WANXIANG)
        git("-C", str(source), "checkout", "--quiet", "--detach", "FETCH_HEAD")
        require(git("-C", str(source), "rev-parse", "HEAD").decode().strip() == WANXIANG, "source SHA")
        sha(source / "dicts/jichu.dict.yaml")
        baseline = scratch / "base"
        subprocess.run([sys.executable, "-I", original, source, baseline], check=True)
        filename = "cn_dicts/jichu.dict.yaml"
        for f in baseline.rglob("*"):
            if f.is_file() and f != baseline / filename:
                require(f.read_bytes() == (data / f.relative_to(baseline)).read_bytes(), "unexpected changed file")
        before = list(build.entries(baseline / filename))
        after = list(build.entries(data / filename))
        compare_rows(build, tests, before, after)
        sha(baseline / filename)
        sha(data / filename)
        shutil.copyfile(baseline / filename, out / "previous.yaml")
        subprocess.run([sys.executable, "-I", SCRIPTS / "correction/build_keylm.py", baseline / "cn_dicts", out], check=True)
        for name in ("qw.eklm", "t9.eklm"):
            sha(out / name)
            sha(APP / "main/assets/logic/keylm" / name)


if __name__ == "__main__":
    make()
