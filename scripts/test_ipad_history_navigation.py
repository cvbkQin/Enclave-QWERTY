#!/usr/bin/env python3
"""PA2 历史导航回归。macOS 上用 python3 -B scripts/test_ipad_history_navigation.py [提交]。
从 App 提取真实的路由和列表更新方法，用内存记录替代读写，无需启动 App 或模拟器。
"""
from pathlib import Path
import subprocess
import sys
import tempfile

root = Path(__file__).resolve().parents[1]


def source(name):
    if len(sys.argv) == 2:
        return subprocess.check_output(["git", "show", sys.argv[1] + ":" + name], cwd=root, text=True)
    return (root / name).read_text(encoding="utf-8")


def method(src, name):
    start = src.index("    func " + name + "(")
    return src[start:src.index("\n    }", start) + 6] + "\n"


def declaration(src, token):
    return next(line for line in src.splitlines() if token in line) + "\n"


router = source("App/EnclaveApp.swift")
history = source("App/HistoryView.swift")
swift = """
import SwiftUI

struct AIHistoryEntry { let id: String }
enum AIHistory {
    static var succeeds = true
    static func delete(_ id: String) -> Bool { succeeds }
    static func clear() -> Bool { succeeds }
}
final class HistoryStore {
    static let shared = HistoryStore()
    var entries: [AIHistoryEntry] = []
    var loadRevision = 0
""" + method(history, "delete") + method(history, "clear") + declaration(history, "func entry(_ id:") + """
}
final class AppRouter: ObservableObject {
    enum Segment { case api, prompts }
    var aiSegment = Segment.api
    var tab = Tab.history
    func markScreen() {}
""" + "".join(declaration(router, field) for field in (
    "enum Tab:", "enum HistoryPage:", "var wideLayout", "var historySelection:", "var historyPath"
)) + method(router, "setWideLayout") + method(router, "openHistory") + r"""
}

let store = HistoryStore.shared
let a = AppRouter.HistoryPage.detail("A")
let b = AppRouter.HistoryPage.detail("B")
let settings = AppRouter.HistoryPage.settings
var tested = 0, failed = 0

// 让同一组用例也能在改动前使用 NavigationPath 的提交上运行。
func path(_ value: NavigationPath) -> NavigationPath { value }
func path(_ pages: [AppRouter.HistoryPage]) -> NavigationPath { NavigationPath(pages) }

func expect(_ name: String, _ router: AppRouter, _ expected: [AppRouter.HistoryPage]) {
    tested += 1
    if path(router.historyPath) != NavigationPath(expected) {
        failed += 1
        print("FAIL", name, "expected", expected, "got count", router.historyPath.count)
    }
}
func fresh(wide: Bool = true) -> AppRouter {
    store.entries = ["A", "B"].map { AIHistoryEntry(id: $0) }
    AIHistory.succeeds = true
    let router = AppRouter()
    router.setWideLayout(wide)
    router.openHistory("A")
    return router
}
let current = fresh()
current.setWideLayout(false)
expect("valid A", current, [a])
let deleted = fresh()
precondition(store.delete("A"))
deleted.setWideLayout(false)
expect("delete A", deleted, [])
let cleared = fresh()
precondition(store.clear())
cleared.setWideLayout(false)
expect("clear", cleared, [])
let other = fresh()
precondition(store.delete("B"))
other.setWideLayout(false)
expect("delete B", other, [a])
let failure = fresh()
AIHistory.succeeds = false
precondition(!store.delete("A"))
failure.setWideLayout(false)
expect("failed delete", failure, [a])
let pushed = fresh()
pushed.historyPath.append(settings)
pushed.setWideLayout(false)
expect("settings over A", pushed, [settings])
print("primary", tested-failed, "/", tested)

let repeated = fresh()
for i in 0..<4 {
    repeated.setWideLayout(false)
    repeated.setWideLayout(false)
    expect("valid roundtrip \(i)", repeated, [a])
    repeated.setWideLayout(true)
    repeated.setWideLayout(true)
}
precondition(store.delete("A"))
repeated.setWideLayout(false)
expect("removed after roundtrips", repeated, [])
let compact = fresh(wide: false)
compact.setWideLayout(true)
precondition(store.clear())
compact.setWideLayout(false)
expect("compact detail widened then cleared", compact, [])
let prior = fresh(wide: false)
prior.setWideLayout(true)
prior.historyPath.append(settings)
precondition(store.delete("A"))
prior.setWideLayout(false)
expect("settings after removal", prior, [settings])
let refused = fresh()
AIHistory.succeeds = false
precondition(!store.clear())
refused.setWideLayout(false)
expect("failed clear", refused, [a])
let another = fresh()
another.openHistory("B")
precondition(store.delete("A"))
another.setWideLayout(false)
expect("current B", another, [b])
let settingsCleared = fresh()
settingsCleared.historyPath.append(settings)
precondition(store.clear())
settingsCleared.setWideLayout(false)
expect("clear while viewing settings", settingsCleared, [settings])
let back = fresh(wide: false)
back.historyPath.removeLast()
back.setWideLayout(true)
back.setWideLayout(false)
expect("after back", back, [])
let phone = fresh(wide: false)
phone.setWideLayout(false)
expect("compact detail", phone, [a])
phone.historyPath.removeLast()
expect("compact back", phone, [])
phone.historyPath.append(settings)
phone.setWideLayout(false)
expect("compact settings", phone, [settings])
phone.historyPath.removeLast()
expect("compact back from settings", phone, [])

let settingRoundtrip = fresh()
settingRoundtrip.historyPath.append(settings)
for i in 0..<3 {
    settingRoundtrip.setWideLayout(false)
    expect("settings roundtrip \(i)", settingRoundtrip, [settings])
    settingRoundtrip.setWideLayout(true)
}
settingRoundtrip.historyPath.removeLast()
settingRoundtrip.openHistory("B")
settingRoundtrip.setWideLayout(false)
expect("select B after settings", settingRoundtrip, [b])

let refreshed = fresh()
store.entries.removeAll { $0.id == "A" }
refreshed.setWideLayout(false)
expect("selection invalidated by reload", refreshed, [])

let removedAfterFailure = fresh()
AIHistory.succeeds = false
precondition(!store.delete("A"))
removedAfterFailure.setWideLayout(false)
expect("still viewing A after failure", removedAfterFailure, [a])
removedAfterFailure.setWideLayout(true)
AIHistory.succeeds = true
precondition(store.delete("A"))
removedAfterFailure.setWideLayout(false)
expect("successful retry", removedAfterFailure, [])

print("all", tested - failed, "/", tested)
if failed > 0 { exit(1) }
"""

with tempfile.TemporaryDirectory(prefix="pa2-history-") as scratch:
    result = subprocess.run(["xcrun", "swift", "-module-cache-path", scratch, "-"], input=swift, text=True)
    sys.exit(result.returncode)
