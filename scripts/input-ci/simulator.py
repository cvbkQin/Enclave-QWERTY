"""T132/T134: use a disposable iOS simulator, never the App Group or a signed IPA."""
import argparse
import importlib.util
import json
import platform
import re
import shutil
import subprocess as sp
import tempfile
from pathlib import Path

from fixtures import (BASE, HERE, PACKS, ROOT, SUGGEST, EMOJI, DIGITS, cases,
                      check, emoji_cases, git, prepare, sha, table, verify)

VENDOR = ROOT / "Vendor"
MODEL = "wanxiang-lts-zh-hans.gram"
MODEL_SHA = "e9ddd501b7d536bc5ea1346f8f900ae49a719a05be349e0a17cb27e717143ca5"
KEYLM = {
    "qw": "72d11fae5f914960cd7c04c149b2f32120a8ed4e295374f73716c013e0e88db2",
    "t9": "f9596cd9896b37fc09088424128d796edddf6f2947eb729d5741ffff1b6d9d25",
}
# Fixed 675 top 1/3/5. Each pair is grammar off/on. Numbers describe the combined T134 version.
FLOORS = {
    ("t9", False): ((468, 526, 544), (472, 530, 548)),
    ("t9", True): ((472, 531, 549), (477, 536, 554)),
    ("qw", True): ((571, 593, 597), (574, 596, 600)),
    ("flypy", True): ((572, 593, 597), (577, 598, 602)),
    ("ziranma", True): ((572, 593, 597), (577, 598, 602)),
}
# 帮我大哥定位 and 帮我发个定位 share nine-key digits. The added everyday phrase now wins on purpose.
ACCEPTED = {"t9": {"X35"}}
CONTRAST = {False: (15, 12), True: (26, 19)}


def load_model():
    spec = json.loads((ROOT / "server/dicts/catalog.json").read_bytes())["grammar"]
    check(spec["sha256"] == MODEL_SHA and spec["size"] == 390786092, "model changed")
    path = ROOT / ".ci-model" / MODEL
    path.parent.mkdir(exist_ok=True)

    def valid():
        return path.is_file() and path.stat().st_size == spec["size"] and sha(path) == MODEL_SHA

    if not valid():
        # The rolling LTS asset can move past the pinned manifest. Try its matching mirror first.
        for key, prefix in (("cn", "https://enclavekb.cn/grammar/"),
                            ("global", "https://github.com/amzxyz/rime-wanxiang-data/releases/download/")):
            url = spec["urls"][key]
            check(url.startswith(prefix), "unexpected model origin")
            result = sp.run(["curl", "--proto", "=https", "--proto-redir", "=https", "--retry", "2",
                             "--retry-all-errors", "--retry-max-time", "240",
                             "--max-time", "180", "-fsSL", "-o", path, url])
            if result.returncode == 0 and valid():
                break
        else:
            raise RuntimeError("Could not obtain the model matching the pinned manifest")
    print("Model validated", spec["size"], MODEL_SHA)
    return path


def patch_helpers(src, dest):
    # Reuse production schema transforms without importing App/SwiftUI.
    def method(file, signature):
        code = (src / file).read_text()
        start = code.index("static func " + signature + "(")
        return code[start:code.index("\n    }", start) + 6]

    header = 'import Foundation\nenum Patches {\n    static let language = "' + MODEL[:-5] + '"\n'
    header += method("App/RimeDeployer.swift", "patchNineKeyDelimiter") + "\n"
    header += method("Shared/GrammarModel.swift", "patchSchema") + "\n}\n"
    catalog = (src / "Keyboard/KeysPanelData.swift").read_text()
    body = catalog.split("enum EmojiCatalog {", 1)[1].split("\n}", 1)[0]
    dest.write_text(header + "enum EmojiCatalog {" + body + "\n}\n")


def compile_program(src, dest, reference=False):
    dest.mkdir()
    files = ["Keyboard/" + n for n in ("QueuedEngine", "RimeEngine", "InputEngine", "EmojiTable", "QuickInput")]
    files += ["Shared/" + n for n in ("NineKeySpelling", "DoublePinyin", "ExtDictFormat", "EmojiCandidate",
              "Correction/Corrector", "Correction/TouchTrail", "Correction/PinyinTable", "Correction/KeyLM")]
    sources = [src / (f + ".swift") for f in files] + sorted((src / "Shared").glob("NineKeyContext*.swift"))
    if not reference:
        sources.extend([src / "Shared/Rime/RimeBuild.swift", src / "Shared/WholeWord.swift"])
    panel = dest / "Panel.swift"
    if not reference:
        sources.append(src / "Shared/CharacterParts.swift")
        shutil.copyfile(src / "Keyboard/character_parts.tsv", dest / "character_parts.tsv")
    patch_helpers(src, panel)
    libs = sorted((VENDOR / "Frameworks").glob("*.xcframework/ios-arm64_x86_64-simulator/*.a"))
    check(len(libs) == 10, "incomplete simulator libraries")
    inc = next(p.parent / "Headers" for p in libs if p.name == "librime.a")
    x = ["xcrun", "--sdk", "iphonesimulator"]
    sdk = sp.check_output(x + ["--show-sdk-path"], text=True).strip()
    target = ["-target", platform.machine() + "-apple-ios17.0-simulator"]
    bridge = src / "Shared/Rime/EnclaveRime"
    obj = dest / "bridge.o"
    sp.run([*x, "clang", *target, "-isysroot", sdk, "-I", inc, "-c", bridge.with_suffix(".c"),
            "-o", obj], check=True)
    exe = dest / "test"
    sp.run([*x, "swiftc", *target, "-sdk", sdk, "-module-cache-path", dest.parent / "modules", "-O",
            *(["-DREFERENCE"] if reference else []), "-import-objc-header", bridge.with_suffix(".h"),
            *sources, HERE / "main.swift", panel, obj, *libs, "-lc++", "-o", exe], check=True)
    for file in ("zh_emoji.tsv", "emoji_panel.tsv"):
        shutil.copyfile(src / "Keyboard/Emoji" / file, dest / file)
    (dest / "KeyLM").mkdir()
    for layout, digest in KEYLM.items():
        name = layout + ".eklm"
        check(sha(VENDOR / "KeyLM" / name) == digest, "KeyLM changed: " + name)
        shutil.copyfile(VENDOR / "KeyLM" / name, dest / "KeyLM" / name)
    return exe


def reference_tree(dest):
    # T132 with the engine before T134. No dependency on the unpublished local integration branch.
    dest.mkdir()
    data = git("archive", BASE, "--", "Shared", "Keyboard", "App/RimeDeployer.swift", "Configs/Rime")
    sp.run(["tar", "-xf", "-", "-C", dest], check=True, input=data)
    for rev, paths in ((EMOJI, ["Keyboard/Emoji/zh_emoji.tsv"]),
                       (SUGGEST, ["Shared/EmojiCandidate.swift", "Keyboard/EmojiTable.swift",
                                  "Keyboard/QueuedEngine.swift", "Keyboard/RimeEngine.swift",
                                  "Shared/Rime/EnclaveRime.c", "Shared/Rime/EnclaveRime.h",
                                  "Configs/Rime/lua/enclave_t9_state.lua"])):
        for name in paths:
            (dest / name).write_bytes(git("show", f"{rev}:{name}"))


def base_table():
    spec = importlib.util.spec_from_file_location("build_dict", ROOT / "scripts/build-dict.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def restore_base(shared):
    # Undo the reviewed readings and added words. Everything else stays identical.
    build = base_table()
    path = shared / "cn_dicts/jichu.dict.yaml"
    old, new = build.corrections()
    build.write_dict(path, "jichu", build.swap_rows(list(build.entries(path)), new, old))


def install_packs(shared, brands, enabled):
    folder = shared / "ext_dicts"
    folder.mkdir(exist_ok=True)
    builtins = ROOT / "Configs/ExtDicts"
    entries = json.loads((builtins / "builtin.json").read_bytes())["dicts"]
    check(len(entries) == 11, "built-in pack count")
    online = brands / "server/dicts"
    catalog = json.loads((online / "catalog.json").read_bytes())["dicts"]
    extra = [next(item for item in catalog if item["id"] == k) for k in PACKS] if enabled else []
    for item in entries + extra:
        name = "ext_" + item["id"] + ".dict.yaml"
        file = (online if item in extra else builtins) / name
        verify(file, item)
        shutil.copyfile(file, folder / name)
    return [item["id"] for item in entries + extra]


def simulator():
    devices = json.loads(sp.check_output(["xcrun", "simctl", "list", "devices", "available", "-j"]))["devices"]
    ios = sorted((k for k in devices if ".iOS-" in k),
                 key=lambda k: [int(n) for n in re.findall(r"\d+", k.split("iOS-")[-1])], reverse=True)
    udid = next(d["udid"] for runtime in ios for d in devices[runtime] if d["name"].startswith("iPhone"))
    sp.run(["xcrun", "simctl", "bootstatus", udid, "-b"], check=True, timeout=300)
    return udid


def run_job(udid, exe, folder, layout, mode, model, tests, packs=()):
    spec = dict(grammar=bool(model), ext=packs, tests=[dict(id=i, py=py) for i, _, py in tests])
    (folder / "input.json").write_text(json.dumps(spec))
    with (folder / "sim.log").open("w") as log:
        proc = sp.run(["xcrun", "simctl", "spawn", udid, exe, folder, layout, mode],
                      stdout=log, stderr=sp.STDOUT, timeout=480)
    if proc.returncode:
        print("Failed", layout, mode, proc.returncode)
        for line in (folder / "sim.log").read_text(errors="replace").splitlines()[-20:]:
            print("  |", line[:220])
        proc.check_returncode()
    if mode != "deploy":
        return json.loads((folder / "result.json").read_bytes())


def session(udid, scratch, src, brands, exe, layout, enabled, model, previous=False):
    # A fresh writable user directory for every run. Keep the deployed template immutable.
    shared = scratch / "shared"
    shutil.copytree(VENDOR / "RimeData", shared)
    shutil.copyfile(src / "Configs/Rime/lua/enclave_t9_state.lua", shared / "lua/enclave_t9_state.lua")
    if previous:
        restore_base(shared)
    packs = install_packs(shared, brands, enabled)
    if model:
        (scratch / MODEL).symlink_to(model)
    run_job(udid, exe, scratch, layout, "deploy", model, [], packs)

    def run(program, mode, tests):
        with tempfile.TemporaryDirectory(dir=scratch) as work:
            folder = Path(work)
            (folder / "shared").symlink_to(shared)
            shutil.copytree(scratch / "user", folder / "user", symlinks=True,
                            ignore=shutil.ignore_patterns(MODEL))
            if model:
                (folder / "user" / MODEL).symlink_to(model)
            return run_job(udid, program, folder, layout, mode, model, tests)
    return run


def ranks(data, samples, model):
    check(data["model"] == bool(model), "wrong grammar state")
    check(len(data["keys"]) == len(samples), "incomplete sample set")
    check(len(data["milliseconds"]) == sum(map(len, data["menu"])), "incomplete key replay")
    result = {}
    for i, target, _ in samples:
        keys = data["keys"][i]
        menu = data["menu"][keys]
        check(keys and menu and len(data["first"][keys]) == len(keys)
              and data["first"][keys][-1] == menu[0], "inconsistent menu " + i)
        result[i] = menu.index(target) + 1 if target in menu else 11
    return result


def compare(run, reference, candidate, samples, model, floors, name):
    old, new = [ranks(run(exe, "score", samples), samples, model) for exe in (reference, candidate)]
    def counts(r):
        return [sum(v <= n for v in r.values()) for n in (1, 3, 5)]
    lost = [i for i, rank in old.items() if rank <= 5 and new[i] > rank]
    row = dict(suite=name, total=len(samples), baseline=counts(old), actual=counts(new),
               lower=lost, misses=[i for i, rank in new.items() if rank != 1])
    print(name, len(samples), row["baseline"], "->", row["actual"], "lower ranks", len(lost))
    row["passed"] = not lost and all(n >= floor for n, floor in zip(row["actual"], floors))
    return row, new


def compare_tables(run, program, samples, model, current, name, limit, accepted):
    # Same engine, same inputs, only the reviewed base-table rows differ.
    old = ranks(run(program, "score", samples), samples, model)
    build = base_table()
    readings = {text for text, *_ in build.READING_FIXES}
    added = {text for text, *_ in build.ADDED_WORDS}
    targets = {text: current[i] for i, text, _ in samples if text in readings | added}
    late = {text: rank for text, rank in targets.items() if rank > (2 if text in readings else limit)}
    check(len(targets) >= 20, "missing base-table targets")
    lost = [i for i, rank in old.items() if rank <= 5 and current[i] > rank]
    counts = [[sum(v <= n for v in r.values()) for n in (1, 3, 5)] for r in (old, current)]
    changed = {i: [old[i], current[i]] for i in old if old[i] != current[i]}
    print(name, len(samples), counts[0], "->", counts[1], "lower ranks", lost,
          "accepted", sorted(accepted), "late", late)
    print("  changed", json.dumps(changed))
    return dict(suite=name, total=len(samples), baseline=counts[0], actual=counts[1], lower=lost,
                changed=changed, passed=not set(lost) - accepted and not late)


def emoji(run, reference, candidate, fixed):
    wanted, tests = emoji_cases(fixed)
    old, new = [run(exe, "emoji", tests) for exe in (reference, candidate)]
    changed = [i for i, _, _ in tests if old[i][1:4] != new[i][1:4]]
    hit = sum(new[f"target-{i}"][1:3] == [word, icon] for i, (_, word, icon) in enumerate(wanted))
    check(not changed and hit >= 114, f"T132 emoji {hit}/144, changed IDs: {changed}")
    print(f"T132 {hit}/144, 617 sources and slots verified")
    # 仅对实际未直接命中的目标逐步选音。用目标编号核对拼写与原数字串。
    readings = table("emoji-readings", 30)
    missing = {str(i) for i, (_, word, icon) in enumerate(wanted)
               if new[f"target-{i}"][1:3] != [word, icon]}
    check({i for i, _ in readings} == missing, "unexpected T132 direct misses")
    for i, py in readings:
        check(py.translate(DIGITS) == wanted[int(i)][0], f"wrong reading {i}")
    result = run(candidate, "handPicked", [(i, "", py) for i, py in readings])
    before, after = [{i for i, pairs in result[phase].items() if wanted[int(i)][1:3] in pairs}
                     for phase in ("before", "after")]
    check(before <= after and hit + len(before) >= 135 and hit + len(after) >= 138,
          f"manual reach: {hit + len(before)} -> {hit + len(after)}, lost {sorted(before - after)}")
    check({"yu", "hou", "ya"} <= {py for i, py in readings if i in after - before},
          "missing new T132 hits")
    additions = result["additions"]
    check(result["syllables"] == 412 and len(additions) >= 16, "incomplete manual syllable coverage")
    print(f"T132 manual {hit + len(before)} -> {hit + len(after)}/144, "
          f"{len(additions)} additions in {result['syllables']} syllables, emoji replay unchanged")
    return hit, additions, dict(before=hit + len(before), after=hit + len(after),
                                syllables=result["syllables"], additions=len(additions))


def hand_picked_learning(run, exe, additions):
    trials = [(str(slot), "", syllable) for syllable, slot in sorted(additions.items())]
    for action in ("Source", "Next", "Delete"):
        control, changed = [run(exe, prefix + action, trials) for prefix in ("withoutIcon", "withIcon")]
        check(len(control) == 3 * len(trials) + 1 and changed == control,
              f"T132 {action}: word selection or learning changed")
    print("T132 source, next word, delete and replay matched controls:", len(trials))
    return len(trials)


def learn(run, exe, model):
    result = []
    for reverse in (False, True):
        tests = [("|".join((b, a) if reverse else (a, b)), "", keys)
                 for a, b, keys in table("learning", 20)]
        data = run(exe, "learning", tests)
        # A successful pair must include a source selection and five confirmed target writes.
        complete = [r for r in data if r[3] == "6" and r[5] != "0"]
        top = sum(r[4] == r[2] for r in complete)
        writes = sum(bool(r[6]) for r in data)
        check(len(complete) >= 16 and writes >= (98 if reverse else 96)
              and top >= ((14 if reverse else 9) if model else 16), "learning regression")
        result.append([len(complete), writes, top])
    print("learning [pairs, writes, promoted]", result)
    return result


GROUPS = {
    "t9": [("t9", False)],
    "brands": [("t9", True)],
    "letters": [("qw", True), ("flypy", True), ("ziranma", True)],
}


def run_suite(tmp, group, rows):
    src = tmp / "candidate"
    src.mkdir()
    brands = prepare(src, engine=True)
    ref = tmp / "reference"
    reference_tree(ref)
    model_file = load_model()
    fixed, contrast = cases()
    if group == "letters":
        sp.run(["python3", "-B", HERE / "parts-host.py"], check=True)
    print("Compiling T132 reference + T134 candidate for the simulator")
    reference = compile_program(ref, tmp / "old", True)
    candidate = compile_program(src, tmp / "new")
    udid = simulator()
    try:
        for layout, enabled in GROUPS[group]:
            floors = FLOORS[layout, enabled]
            for state, model in enumerate((None, model_file)):
                label = f"{layout} packs={int(enabled)} model={state}"
                print(label)
                with tempfile.TemporaryDirectory(dir=tmp) as work:
                    run = session(udid, Path(work), src, brands, candidate, layout, enabled, model)
                    parts = run(candidate, "characterParts", [])
                    check(parts["selected"] == "鑫犇淼林相" and parts["stale"] == "blocked", "T146 incomplete")
                    print("T146", label, json.dumps(parts, ensure_ascii=False, sort_keys=True))
                    row, current = compare(run, reference, candidate, fixed, model, floors[state], label + " fixed")
                    row["characterParts"] = parts
                    rows.append(row)
                    words = run(candidate, "wholeWords", [])
                    check(words["coverage"] == [20, 15, 3] and len(words["measurements"]) == 4,
                          "T154 whole word coverage or measurements incomplete")
                    row["wholeWords"] = words
                    print("T154", label, json.dumps(words, sort_keys=True))
                    if layout == "t9":
                        row, extra = compare(run, reference, candidate, contrast, model,
                                             [CONTRAST[enabled][state]] * 3, label + " contrast")
                        rows.append(row)
                        current.update(extra)
                        hit, additions, selected = emoji(run, reference, candidate, fixed)
                        rows[-1].update(emoji=hit, selected=selected)
                        if enabled:
                            selected["learning_pairs"] = hand_picked_learning(run, candidate, additions)
                            actions = run(candidate, "interactions", [])
                            check(len(actions) >= 20, "incomplete selection test")
                            rows[-1]["actions"] = len(actions)
                            rows[-1]["learning"] = learn(run, candidate, model)
                with tempfile.TemporaryDirectory(dir=tmp) as work:
                    run = session(udid, Path(work), src, brands, candidate, layout, enabled, model, True)
                    samples = fixed + contrast if layout == "t9" else fixed
                    rows.append(compare_tables(run, candidate, samples, model, current, label + " base table",
                                               3 if layout == "t9" else 2, ACCEPTED.get(layout, set())))
    finally:
        sp.run(["xcrun", "simctl", "shutdown", udid], check=True)
    check(len(rows) == (12 if group == "letters" else 6), "missing configuration")
    failures = [r["suite"] for r in rows if not r["passed"]]
    check(not failures, "regressions: " + repr(failures))
    print("All input checks passed", len(rows))


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--group", choices=GROUPS, required=True)
    parser.add_argument("--report", type=Path, required=True)
    args = parser.parse_args()
    report = dict(sha=git("rev-parse", "HEAD").decode().strip(), group=args.group,
                  complete=False, results=[])
    try:
        with tempfile.TemporaryDirectory() as scratch:
            run_suite(Path(scratch).resolve(), args.group, report["results"])
        report["complete"] = True
    finally:
        # Preserve partial results on any failure without marking the suite as successful.
        args.report.write_text(json.dumps(report, indent=2) + "\n")
