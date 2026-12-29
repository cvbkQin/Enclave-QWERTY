"""T146 host boundary. Swift runs the production parts dispatcher with isolated, synthetic targets."""
from pathlib import Path
import subprocess as sp
import tempfile

ROOT = Path(__file__).resolve().parents[2]
stub = r'''
import Foundation
enum RimeStore { static let deployedVersion: String? = nil }
func L(_ a: String, _ b: String, _ c: String) -> String { a }
struct UIDevice {
    enum Family { case phone, pad }
    static var current = UIDevice()
    var userInterfaceIdiom = Family.phone
}
struct UIAccessibility {
    enum Notice { case announcement }
    static func post(notification: Notice, argument: String) {}
}
struct PartsText {
    static let title = "拆字输入"
    static func help(_ q: CharacterParts) -> String { "" }
}
struct TouchTrail { static func clear() {} }
enum KeyKind: Equatable {
    case letter(String), nine(String), layer, toggleChinese, quickWords, emoji, globe, dismiss
    case space, delete, returnKey, emoticon, shift
}
final class KeyboardViewController {
    var partsDocument: UUID? = UUID()
    var partsVisible = true
}
class FakeEngine {
    var rawInput = ""
    var selections = [String]()
    func reset() { rawInput = "" }
}
final class QueuedEngine: FakeEngine {
    static let shared = QueuedEngine()
    var pending = 0
    func drain() -> Int { pending = 0; return 0 }
}
final class KeyboardModel {
    enum Layer { case letters, numbers }
    enum Shift { case off, on }
    enum Direction { case down }
    struct Cross { var options = [Direction: String]() }
    struct Row { var options = [String]() }
    struct Options { var traditionalOutput = false }
    var parts: CharacterParts?
    var partsEpoch: UInt = 0, quickEntryGeneration: UInt = 0
    var partsHost: UUID?
    var layer = Layer.letters, shift = Shift.off, settings = Options()
    var pinyinReady = true, chineseMode = true, showsNineKey = true, practiceActive = false
    var candidatesExpanded = false, trackpadActive = false, pinyinPopoverOpen = false
    var askHoldShowing = false, hasMarkedText = false, helpWaiting = false
    var keysPanel: Int?, aiRow: Int?, gate: Int?, askMenu: Int?, candidateMenu: Int?, layoutMenu: Int?, enterCross: Int?
    var cross: Cross?, alternates: Row?, doublePinyin: DoublePinyin?
    var recentPick: Int?, recentCorrection: Int?, keyEventTime: Int?
    var lastMarkedText = "", composition = "", candidates = [String]()
    var controller: AnyObject? = KeyboardViewController()
    let engine: FakeEngine = QueuedEngine.shared
    var isComposing: Bool { !composition.isEmpty || QueuedEngine.shared.pending > 0 }
    var host = [String]()
    func dismissPredictions() {}
    func closePinyinPickers() { pinyinPopoverOpen = false }
    func dismissCandidateMenu() { candidateMenu = nil }
    func closeCandidateUndo() {}
    func keyFeedback(for key: KeyKind) {}
    func syncEngine() { composition = engine.rawInput; syncParallelParts() }
    func commit(_ value: String) { host.append(value) }
}
'''
cases = r'''
let m = KeyboardModel()
let view = m.controller as! KeyboardViewController
var count = 0
func check(_ ok: Bool, line: Int = #line) { precondition(ok, "line \(line)"); count += 1 }
func type(_ code: String) {
    for key in code { check(m.handleParts(m.showsNineKey ? .nine(String(key)) : .letter(String(key)))) }
}
check(m.partsAction(.nine("8")))
check(!m.partsAction(.nine("7")))
UIDevice.current.userInterfaceIdiom = .pad
check(!m.partsAction(.nine("8")))
UIDevice.current.userInterfaceIdiom = .phone
m.layer = .numbers; check(!m.canStartParts); m.layer = .letters
m.chineseMode = false; check(!m.canStartParts); m.chineseMode = true
m.candidatesExpanded = true; check(!m.canStartParts); m.candidatesExpanded = false
QueuedEngine.shared.pending = 1; check(!m.canStartParts); QueuedEngine.shared.pending = 0
m.startParts()
type("546546546")
check(m.host.isEmpty && m.parts?.visible.first?.word == "鑫")
let first = m.parts!
check(m.handleParts(.space) && m.parts?.editing == 0 && m.host.isEmpty)
m.selectPartHit(first.visible[0], revision: first.revision)
check(m.host.isEmpty)
m.selectPartHit(first.visible[0], revision: m.parts!.revision)
check(m.host == ["鑫"] && !m.inParts)
m.selectPartHit(first.visible[0], revision: first.revision)
check(m.host == ["鑫"])
m.startParts()
type("6868")
check(m.handleParts(.space))
m.changeParts(m.parts!.revision) { $0.choose("mu", form: "木") }
m.changeParts(m.parts!.revision) { $0.choose("mu", form: "目") }
let previous = m.parts!
check(previous.visible.map(\.word) == ["相"])
view.partsDocument = UUID()
m.selectPartHit(previous.visible[0], revision: previous.revision)
check(m.host == ["鑫"])
check(m.handleParts(.delete) && !m.inParts)
m.startParts()
type("6868")
check(m.handleParts(.emoticon) && m.parts?.raw == "")
check(m.handleParts(.delete) && !m.inParts)
m.startParts()
type("68")
for _ in 0..<2 { check(m.handleParts(.delete) && m.inParts) }
check(m.handleParts(.delete) && !m.inParts)
for action in [KeyKind.layer, .toggleChinese, .quickWords, .emoji, .globe] {
    m.startParts()
    type("8")
    check(!m.handleParts(action) && !m.inParts && m.host == ["鑫"])
}
m.showsNineKey = false
m.shift = .on; check(!m.canStartParts); m.shift = .off
for (scheme, keys) in [(DoublePinyin.flypy,"jbjbjb"),(.ziranma,"jnjnjn")] {
    m.doublePinyin = scheme
    m.beginParallelParts()
    check(m.parts == nil)
    m.startParts()
    type(keys)
    let query = m.parts!
    m.selectPartHit(query.visible[0], revision: query.revision)
}
check(m.host == ["鑫","鑫","鑫"])
m.doublePinyin = nil
m.beginParallelParts()
m.engine.rawInput = "umami"
m.syncEngine()
let parallel = m.parallelParts!
check(m.partsSpaceDisabled)
m.candidates = ["umami", "简码"]
check(!m.partsSpaceDisabled)
QueuedEngine.shared.pending = 1
m.selectPartHit(parallel.visible[0], revision: parallel.revision)
check(m.host.count == 3)
QueuedEngine.shared.pending = 0
m.selectPartHit(parallel.visible[0], revision: parallel.revision)
check(m.host == ["鑫","鑫","鑫","糜"] && m.engine.rawInput.isEmpty)
m.beginParallelParts()
m.engine.rawInput = "ujinjinjin"
m.syncEngine()
m.startParts(from: m.parallelParts!.revision)
check(m.inParts && m.parts?.raw == "jinjinjin" && m.engine.rawInput.isEmpty)
check(m.handleParts(.returnKey) && m.host.count == 4 && !m.inParts)
m.startParts()
type("jinjinjin")
view.partsVisible = false
m.selectPartHit(m.parts!.visible[0], revision: m.parts!.revision)
check(m.host.count == 4)
print("T146", count, "synthetic host checks passed", m.host.joined())
'''

with tempfile.TemporaryDirectory(prefix="parts-host-") as temp:
    folder = Path(temp)
    source = (ROOT / "Keyboard/KeyboardModel+Parts.swift").read_text()
    (folder / "main.swift").write_text(stub + source.replace("import UIKit", "") + cases)
    (folder / "character_parts.tsv").symlink_to(ROOT / "Keyboard/character_parts.tsv")
    sp.run(["swiftc", "-module-cache-path", folder / "cache", "Shared/CharacterParts.swift",
            "Shared/DoublePinyin.swift", "Shared/NineKeyContext.swift", "Shared/Correction/PinyinTable.swift",
            folder / "main.swift", "-o", folder / "check"], cwd=ROOT, check=True)
    sp.run([folder / "check"], check=True)
