#!/usr/bin/env python3
"""打字性能基准的结果：合并几次、和基线比。

  compare.py --merge run1.json run2.json ...   几次结果每项取中位数，输出一份（JSON 到标准输出）
  compare.py baseline.json result.json         和基线比：没超门槛 0；按键变慢、内存变大超过门槛，或有一组出过错、有几次键盘报错 1；
                                               没有基线（且没出错）、两边有一边少一组、双拼方案或完全访问不同、或缺字段 2；
                                               没别的出错、只有几次是模拟器环境问题没出数（envRunErrors）3

分组：全键盘全拼（老字段名 keyMedianMs …）、九宫格（nineKey…）、全键盘双拼（doublePinyin…，部署了双拼时代替全拼）。
每组同样的门槛（模拟器上同一台机器前后比；模拟器的绝对数和手机不一样，只看变化）：
  按键耗时中位数  比基线多 20% 且多 0.5 ms 以上
  按键耗时 P95    比基线多 30% 且多 2 ms 以上
  内存峰值        比基线多 10 MB 以上
基线里没有的组（比如 0.98 以前的基线没有九宫格）列出这次的数，但这组没比过，以 2 退出（有变慢时仍是 1）。
某一次有一组出错（groupErrors，比如九宫格超时）：merge 记进 failedGroups；某一次键盘报错没出数（run-bench.sh 交来只有 runError 的记录）：
记进 runErrors。几次里完全访问有开有关：merge 记进 fullAccessMixed。这几种都让 compare 以 1 退出（没有基线时也是），
run-bench.sh 也不存成基线；没开完全访问（fullAccess: false）时 run-bench.sh 也不存，compare 最后会提示。
首选变了（firstCandidates）只提示、不算失败：改词库、改排序时本来就会变。
"""
import json
import statistics
import sys

# (名字, 每项的字段：中位数, P95, 内存峰值, 首选, 其余只列出来的)
GROUPS = [
    ("全键盘全拼", {
        "median": "keyMedianMs", "p95": "keyP95Ms", "mem": "memPeakMB", "first": "firstCandidates",
        "info": [("engineMedianMs", "引擎耗时中位数", "ms"), ("engineP95Ms", "引擎耗时 P95", "ms"),
                 ("keyMaxMs", "最慢一个键", "ms"), ("coldSentenceMs", "冷启动第一句", "ms"),
                 ("memStartMB", "开始打时内存", "MB"), ("memEndMB", "打完内存", "MB")],
    }),
    ("九宫格", {
        "median": "nineKeyMedianMs", "p95": "nineKeyP95Ms", "mem": "nineKeyMemPeakMB", "first": "nineKeyFirstCandidates",
        "info": [("nineKeyEngineMedianMs", "引擎耗时中位数", "ms"), ("nineKeyEngineP95Ms", "引擎耗时 P95", "ms"),
                 ("nineKeyMaxMs", "最慢一个键", "ms"), ("nineKeyColdSentenceMs", "切过来第一句", "ms"),
                 ("nineKeyMemStartMB", "开始打时内存", "MB"), ("nineKeyMemEndMB", "打完内存", "MB")],
    }),
    ("全键盘双拼", {
        "median": "doublePinyinMedianMs", "p95": "doublePinyinP95Ms", "mem": "doublePinyinMemPeakMB",
        "first": "doublePinyinFirstCandidates", "scheme": "doublePinyinScheme",
        "info": [("doublePinyinEngineMedianMs", "引擎耗时中位数", "ms"), ("doublePinyinEngineP95Ms", "引擎耗时 P95", "ms"),
                 ("doublePinyinMaxMs", "最慢一个键", "ms"), ("doublePinyinColdSentenceMs", "冷启动第一句", "ms"),
                 ("doublePinyinMemStartMB", "开始打时内存", "MB"), ("doublePinyinMemEndMB", "打完内存", "MB")],
    }),
]
# (字段的键, 名字, 单位, 比例门槛, 绝对门槛)
THRESHOLDS = [
    ("median", "按键耗时中位数", "ms", 0.20, 0.5),
    ("p95", "按键耗时 P95", "ms", 0.30, 2.0),
    ("mem", "内存峰值", "MB", None, 10.0),
]


def load(path):
    with open(path, encoding="utf-8") as f:
        return json.load(f)


def number(value):
    return isinstance(value, (int, float)) and not isinstance(value, bool)


# 组名（结果里的前缀 → 中文）。
NAMES = {"qwerty": "全键盘全拼", "doublePinyin": "全键盘双拼", "nineKey": "九宫格"}


def merge(paths):
    loaded = [load(p) for p in paths]
    # 键盘报错没出数的那几次（run-bench.sh 写的只有 runError 的记录）不参与取中位数，记进 runErrors。
    # 环境问题（键盘被收起、不在中文字母页、写不了 bench.json；run-bench.sh 标了 envError）单独记进 envRunErrors：只有这种时以 3 退出。
    run_errors = [f"第 {r.get('runIndex', '?')} 次：{r['runError']}" for r in loaded if "runError" in r and not r.get("envError")]
    env_errors = [f"第 {r.get('runIndex', '?')} 次：{r['runError']}" for r in loaded if "runError" in r and r.get("envError")]
    runs = [r for r in loaded if "runError" not in r]
    # 有的次某一组出错（groupErrors）只带测完的组：字段取所有次的并集，每项用有这项的那几次取中位数。
    merged = {}
    for run in runs:
        for key, value in run.items():
            merged.setdefault(key, value)
    for key in list(merged):
        values = [r[key] for r in runs if number(r.get(key))]
        if values and number(merged[key]):
            merged[key] = round(statistics.median(values), 2)
    merged.pop("groupErrors", None)
    merged.pop("runIndex", None)
    errors = [f"第 {r.get('runIndex', i)} 次{NAMES.get(group, group)}那组出错：{reason}"
              for i, r in enumerate(runs, 1) for group, reason in r.get("groupErrors", {}).items()]
    failed_groups = sorted({group for r in runs for group in r.get("groupErrors", {})})
    if failed_groups:
        merged["failedGroups"] = failed_groups
    if run_errors:
        merged["runErrors"] = run_errors
    if env_errors:
        merged["envRunErrors"] = env_errors
    # 完全访问有开有关：读的词库不一样，中位数混在一起没有意义，当失败（复核 7）；fullAccess 不写，免得看着像全开或全关。
    access = {r.get("fullAccess") for r in runs if "fullAccess" in r}
    if len(access) > 1:
        merged.pop("fullAccess", None)
        merged["fullAccessMixed"] = [r.get("fullAccess") for r in runs]
    merged["layouts"] = list(dict.fromkeys(layout for r in runs for layout in r.get("layouts", [])))
    merged["notes"] = list(dict.fromkeys(n for r in runs for n in r.get("notes", []))) + errors
    if not merged["notes"]:
        merged.pop("notes")
    merged["runs"] = len(runs)
    for _, fields in GROUPS:
        for key in (fields["median"], fields["mem"]):
            if any(key in r for r in runs):
                merged[key + "Runs"] = [r.get(key) for r in runs]
    json.dump(merged, sys.stdout, ensure_ascii=False, indent=2, sort_keys=True)
    print()


def problems(result):
    """这次自己出的错（不用和基线比就算失败）：先打出来，返回 (失败项, 环境问题)。"""
    for note in result.get("notes", []):
        print(f"  注意：{note}")
    failed = []
    for group in result.get("failedGroups", []):
        name = NAMES.get(group, group)
        print(f"  ✗ {name}那组有几次出错（见上面的注意），这组的数不全，不能当没变慢。")
        failed.append(f"{name}出错")
    for error in result.get("runErrors", []):
        print(f"  ✗ {error}（这次没出数）")
    if result.get("runErrors"):
        failed.append(f"{len(result['runErrors'])} 次键盘报错")
    if result.get("fullAccessMixed"):
        print("  ✗ 几次里完全访问有开有关（" + "、".join({True: "开", False: "关"}.get(a, "?") for a in result["fullAccessMixed"]) +
              "），数字混在一起了。开着完全访问重跑。")
        failed.append("完全访问有开有关")
    env = result.get("envRunErrors", [])
    for error in env:
        print(f"  ⚠ {error}（模拟器环境问题，这次没出数）")
    return failed, env


def access_summary(result):
    """最后的总结里也写上没开完全访问（复核实跑）：关着时读的词库、内存都和平常不一样。"""
    if result.get("fullAccess") is False:
        print("注意：这次没开完全访问（模拟器 设置 › 通用 › 键盘 › 键盘 › 飞地输入法 › 允许完全访问）。基线要开着跑。")


def compare(baseline_path, result_path):
    result = load(result_path)
    code = compare_with(baseline_path, result)
    access_summary(result)
    return code


def compare_with(baseline_path, result):
    try:
        base = load(baseline_path)
    except FileNotFoundError:
        print(f"还没有基线（{baseline_path}）。这次的数：")
        for group, fields in GROUPS:
            if number(result.get(fields["median"])):
                print(f"  {group}：" + "，".join(f"{name} {result.get(fields[key])} {unit}" for key, name, unit, *_ in THRESHOLDS))
        failed, env = problems(result)
        if failed:
            print("出错：" + "、".join(failed) + "。先把出错的原因查清楚（以 1 退出）。")
            return 1
        if env:
            print(f"有 {len(env)} 次是模拟器环境问题、没出数（以 3 退出）：跑的时候别动模拟器，按上面的提示改好再跑。")
            return 3
        print("没有基线，什么都没比（以 2 退出）。确认没问题后用 run-bench.sh --save-baseline 存一份。")
        return 2
    print(f"基线 {base.get('version')}（{base.get('build')}，{base.get('date', '')[:10]}，{base.get('device')}）"
          f" → 这次 {result.get('version')}（{result.get('build')}，{result.get('device')}）")
    if base.get("device") != result.get("device"):
        print("  注意：模拟器和基线不是同一台，数字只能大概参考。")
    (failed, env), missing, compared = problems(result), [], 0
    # 完全访问开没开，读的词库不一样（开了读 App 部署的），数字不能比。老结果没有这个字段时不管。
    access_differs = "fullAccess" in base and "fullAccess" in result and base["fullAccess"] != result["fullAccess"]
    if access_differs:
        print(f"  ⚠ 完全访问和基线不同（基线{'开' if base['fullAccess'] else '没开'}，这次{'开' if result['fullAccess'] else '没开'}），"
              "读的词库不一样，各组都不比（以 2 退出）。")
    for group, fields in GROUPS:
        in_base = any(number(base.get(fields[key])) for key, *_ in THRESHOLDS)
        in_result = any(number(result.get(fields[key])) for key, *_ in THRESHOLDS)
        if not in_base and not in_result:
            continue
        print(f"{group}：")
        if access_differs:
            print("  完全访问和基线不同，不比。")
            missing.append(group)
            continue
        if not in_result:
            print("  这次没测这组，没法比。")
            missing.append(group)
            continue
        if not in_base:
            print("  ⚠ 基线里没有这组，这组没比过（以 2 退出）。这次的数：" +
                  "，".join(f"{name} {result.get(fields[key])} {unit}" for key, name, unit, *_ in THRESHOLDS))
            missing.append(group)
            continue
        lacking = [name for key, name, *_ in THRESHOLDS
                   if not number(base.get(fields[key])) or not number(result.get(fields[key]))]
        if lacking:
            print("  基线或这次结果缺这几项，没法比：" + "、".join(lacking))
            missing.append(group)
            continue
        scheme = fields.get("scheme")
        if scheme and base.get(scheme) != result.get(scheme):
            print(f"  双拼方案不同（基线 {base.get(scheme)}，这次 {result.get(scheme)}），这组不比。")
            missing.append(group)
            continue
        compared += 1
        for key, name, unit, ratio, absolute in THRESHOLDS:
            old, new = base[fields[key]], result[fields[key]]
            diff = new - old
            bad = diff > absolute and (ratio is None or diff > old * ratio)
            pct = f"{diff / old * 100:+.0f}%" if old else ""
            print(f"  {'✗' if bad else '✓'} {name}：{old} → {new} {unit}（{diff:+.2f} {unit} {pct}）")
            if bad:
                failed.append(f"{group}{name}")
        for key, name, unit in fields["info"]:
            if key in base and key in result:
                print(f"    {name}：{base[key]} → {result[key]} {unit}")
        changed = [(a, b) for a, b in zip(base.get(fields["first"], []), result.get(fields["first"], [])) if a != b]
        if changed:
            print(f"  提示：{len(changed)} 句的首选变了（改词库、排序时正常）：" + "；".join(f"{a} → {b}" for a, b in changed[:5]))
    if failed:
        print("变慢、变大或出错：" + "、".join(failed) + "。先再跑一次排除偶然；还在就报给用户（交 01 查）。")
        return 1
    if env:
        print(f"有 {len(env)} 次是模拟器环境问题、没出数（以 3 退出）：跑的时候别动模拟器，按上面的提示改好再跑。")
        return 3
    if missing or compared == 0:
        print("有的组没法和基线比（以 2 退出）：" + ("、".join(missing) if missing else "一组都没比上") + "。")
        return 2
    print("没有变慢。")
    return 0


def main(argv):
    if len(argv) >= 2 and argv[0] == "--merge":
        merge(argv[1:])
        return 0
    if len(argv) == 2:
        return compare(argv[0], argv[1])
    print(__doc__)
    return 64


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
