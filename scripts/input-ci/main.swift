import Foundation

// 临时模拟器进程不链接主 App，不接触共享容器。只替换存储、既往学习记录和本地化。
func L(_ zh: String, _ en: String, _ ja: String) -> String { zh }
let root = URL(fileURLWithPath: CommandLine.arguments[1], isDirectory: true)
let layout = CommandLine.arguments[2]
let scheme = DoublePinyin(rawValue: layout)
let t9 = layout == "t9"
let shared = root.appendingPathComponent("shared")
let user = root.appendingPathComponent("user")
enum RimeStore {
  struct Paths { let shared, user: URL }
  static let schemaID = "enclave", nineKeySchemaID = "enclave_t9"
  static let isDeployed = true
  static let deployedVersion: String? = "qa" + DoublePinyin.versionTag(scheme)
  static let paths: Paths? = Paths(shared: shared, user: user)
  static let bundled: (paths: Paths, version: String)? = nil
}
enum CommonWordStore {
  static func phraseTable(
    _ entries: [(text: String, code: String)], nineKey: Bool,
    priority: [(text: String, code: String)], doublePinyin: DoublePinyin? = nil
  ) -> String { fatalError() }
}
enum GrammarModel { static func linkBundled() {} }
enum CorrectionMemory {
  static func isRejected(_ input: String) -> Bool { false }
  static func accepted(_ input: String) {}
  static func declined(_ input: String) {}
  static func bias(_ input: String) -> Double { 0 }
}

struct Test: Decodable {
  let id, py: String
}
struct Input: Decodable {
  let tests: [Test]
  let ext: [String]
  let grammar: Bool
}
func path(_ name: String) -> URL { root.appendingPathComponent(name) }
func read(_ file: String) throws -> String { try String(contentsOf: path(file), encoding: .utf8) }
func save(_ file: String, _ text: String) throws {
  try text.write(to: path(file), atomically: true, encoding: .utf8)
}
let input = try JSONDecoder().decode(Input.self, from: Data(contentsOf: path("input.json")))
let fm = FileManager.default

func deploy() throws {
  precondition(!fm.fileExists(atPath: path("user").path))
  try fm.createDirectory(at: path("user"), withIntermediateDirectories: false)

  if !input.ext.isEmpty {
    let names = input.ext.map { "ext_dicts/ext_" + $0 }
    let texts = try names.map { try read("shared/" + $0 + ".dict.yaml") }
    for (name, text) in zip(names, ExtDictFormat.deduplicate(texts).texts) {
      try save("shared/" + name + ".dict.yaml", text)
    }
    let file = "shared/enclave.dict.yaml"
    try save(file, ExtDictFormat.patchImportTables(read(file), tables: names))
  }
  #if !REFERENCE
  // T142：先在同一进程部署 11 份内置词库，模拟第一轮期间模型到达，再走生产的暂存与替换。
  let live = RimeBuild(shared: shared, user: user)
  let followUp = t9 && input.grammar && input.ext.count == 11
  if followUp {
    precondition(enclave_rime_deploy(shared.path, user.path, root.path))
    precondition(live.valid(grammar: false, language: Patches.language))
    try live.seedTables()
  }
  #endif
  for schema in ["enclave", "enclave_t9"] {
    let file = "shared/" + schema + ".schema.yaml"
    var text = try read(file)
    if schema == "enclave", let scheme { text = scheme.patchSchema(text, mixFull: false) }
    if schema == "enclave_t9" { text = Patches.patchNineKeyDelimiter(text) }
    if input.grammar { text = Patches.patchSchema(text) }
    try save(file, text)
  }
  if input.grammar {
    try fm.createSymbolicLink(
      at: path("user/wanxiang-lts-zh-hans.gram"),
      withDestinationURL: path("wanxiang-lts-zh-hans.gram"))
  }
  #if REFERENCE
  precondition(enclave_rime_deploy(shared.path, user.path, root.path))
  #else
  let next = live.candidate
  try fm.createDirectory(at: next.user, withIntermediateDirectories: true)
  try fm.copyItem(at: shared, to: next.shared)
  precondition(enclave_rime_deploy(next.shared.path, next.user.path, root.path))
  precondition(next.valid(grammar: input.grammar, language: Patches.language))
  try live.publish()
  live.discardWork()
  precondition(live.valid(grammar: input.grammar, language: Patches.language))
  #endif
  for schema in ["enclave", "enclave_t9"] {
    let text = try read("user/build/" + schema + ".schema.yaml")
    precondition(text.contains("wanxiang-lts-zh-hans") == input.grammar)
  }
}

struct Result: Encodable {
  var menu = [String: [String]]()
  var keys = [String: String]()
  var first = [String: [String]]()
  var milliseconds = [Double]()
  var peak = 0
  var model = false
  var marked = [String: String]()
  var corrected = [String: String]()
}

func score() throws {
  let engine = RimeEngine.shared
  let schema = t9 ? RimeStore.nineKeySchemaID : RimeStore.schemaID
  precondition(engine.prepare(schema: schema, useShared: true))
  precondition(KeyLM.bundled(nineKey: t9) != nil)
  let digits = Dictionary(
    uniqueKeysWithValues: zip("abcdefghijklmnopqrstuvwxyz", "22233344455566677778889999"))
  let model = (try read("user/build/" + schema + ".schema.yaml")).contains("wanxiang-lts-zh-hans")
  precondition(model == input.grammar)
  if model {
    precondition(fm.fileExists(atPath: path("user/wanxiang-lts-zh-hans.gram").path))
  }
  var results = Result()
  results.model = model
  for c in input.tests {
    try autoreleasepool {
      let syllables = c.py.split(separator: " ").map(String.init)
      let text =
        scheme.map { sp in syllables.map { sp.code(for: $0)! }.joined() } ?? syllables.joined()
      let keys = t9 ? String(text.map { digits[$0]! }) : text
      results.keys[c.id] = keys
      if results.menu[keys] != nil { return }
      engine.reset()
      var first = [String]()
      for letter in keys {
        let start = DispatchTime.now().uptimeNanoseconds
        _ = engine.input(String(letter))
        let elapsed = DispatchTime.now().uptimeNanoseconds - start
        results.milliseconds.append(Double(elapsed) / 1e6)
        first.append(engine.candidates.first ?? "")
      }
      results.first[keys] = first
      results.menu[keys] = Array(engine.candidates.prefix(10))
      results.marked[keys] = engine.composition
      results.corrected[keys] = engine.pendingCorrection?.corrected
    }
  }
  var usage = rusage()
  getrusage(RUSAGE_SELF, &usage)
  results.peak = Int(usage.ru_maxrss)
  let enc = JSONEncoder()
  enc.outputFormatting = [.sortedKeys, .withoutEscapingSlashes]
  try enc.encode(results).write(to: path("result.json"))
  engine.closeSession()
  enclave_rime_finalize()
}

func learning() throws {
  // 与 09 repeat.c 同一顺序。走实际 RimeEngine 菜单，要求每次提交的内容等于手选词。
  let engine = RimeEngine.shared
  precondition(engine.prepare(schema: RimeStore.nineKeySchemaID, useShared: true))
  var rows = [[String]]()
  for sample in input.tests {
    let labels = sample.id.split(separator: "|").map(String.init)
    for i in 0...6 {
      let word = labels[i == 0 ? 0 : 1]
      engine.reset()
      for key in sample.py { _ = engine.input(String(key)) }
      let menu = Array(engine.candidates.prefix(10))
      let index = menu.firstIndex(of: word)
      var picked = ""
      if let index, i < 6 {
        picked = engine.select(index) ?? "未提交"
        if picked != word {
          print("MISMATCH", sample.py, word, picked, menu)
          exit(2)
        }
      }
      rows.append([
        sample.py, labels[0], labels[1], String(i), menu.first ?? "", String((index ?? -1) + 1),
        picked, menu.prefix(3).joined(separator: "｜"),
      ])
      if index == nil { break }
    }
  }
  try JSONEncoder().encode(rows).write(to: path("result.json"))
  engine.closeSession()
  enclave_rime_finalize()
}

func emoji() throws {
  // 与 T132 同一批原始按键。不点选，避免学习串扰。
  let engine = RimeEngine.shared
  let q = QueuedEngine.shared
  precondition(engine.prepare(schema: RimeStore.nineKeySchemaID, useShared: true))
  var records = [String: [String]]()
  for sample in input.tests {
    q.reset()
    for c in sample.py { _ = q.input(String(c)) }
    var menu = q.candidates
    let indices = menu.indices.filter(q.isInsertedCandidate)
    precondition(indices.count <= 1 && indices.first != 0)
    var icon = ""
    var source = ""
    if let at = indices.first {
      icon = menu.remove(at: at)
      source = menu[at - 1]
    }
    precondition(menu == engine.candidates)
    records[sample.id] =
      [sample.py, source, icon, String((indices.first ?? -1) + 1)] + Array(menu.prefix(10))
  }
  try JSONEncoder().encode(records).write(to: path("result.json"))
  engine.closeSession()
  enclave_rime_finalize()
}

#if !REFERENCE
func interactions() throws {
  // Production engine, queue, snapshot and emoji matching. No host or keyboard install.
  let inner = RimeEngine.shared
  let q = QueuedEngine.shared
  let schema = RimeStore.nineKeySchemaID
  precondition(inner.prepare(schema: schema, useShared: true))
  var report = [[String]]()
  func row(_ label: String, _ result: String = "") {
    report.append([
      label, q.rawInput, q.composition, q.candidates.prefix(6).joined(separator: "｜"), result,
    ])
  }
  func verify(_ ok: Bool, _ message: String) {
    if !ok {
      print("FAIL", message, q.rawInput, q.composition, q.candidates.prefix(6), report.suffix(3))
      fflush(stdout)
      exit(2)
    }
  }
  func enter(_ raw: String) {
    q.reset()
    for key in raw { _ = q.input(String(key)) }
  }
  func pick(_ index: Int, _ expected: String) {
    let value = q.select(index)
    verify(value == expected && !q.isComposing, "commit \(expected) actual \(value ?? "-")")
  }
  func slot() -> Int? { q.candidates.indices.first(where: q.isInsertedCandidate) }
  func tap(_ word: String) {
    guard let i = q.candidates.firstIndex(of: word) else {
      verify(false, "not found " + word)
      return
    }
    row("点选", "\(i+1) · \(word)")
    pick(i, word)
  }
  let code = NineKeyContext.digits("wo tong yi qian wen")
  let word = "我同意前文"
  enter(code)
  verify(q.candidates.first == word && q.pendingCorrection == nil && slot() == nil, "context")
  let menu = q.candidates
  row("重组")
  verify(
    q.backspace() && q.rawInput == String(code.dropLast()) && q.candidates.first != word,
    "shortened")
  row("退格")
  _ = q.input(String(code.last!))
  verify(q.candidates == menu && !q.deleteCandidate(0), "restore synthetic")
  q.loadMoreCandidates()
  verify(q.candidates.starts(with: menu) && q.candidates.filter { $0 == word }.count == 1, "page")
  row("翻页", "\(menu.count) → \(q.candidates.count)")
  pick(0, word)
  verify(q.lastCorrection == nil && inner.lastCorrection == nil, "no false correction")
  enter(code)
  row("重输")
  verify(q.commitComposition() == "wotongyiqianwen", "spelling")
  enter(code)
  q.replaceInput("wo'tong'yi'qian'wen", keeping: [])
  verify(q.rawInput == "wo'tong'yi'qian'wen" && slot() == nil, "selected pinyin")
  row("显式拼音")
  q.replaceInput("96'" + String(code.dropFirst(2)), keeping: [])
  verify(q.rawInput.contains("'"), "delimiter")
  row("分隔")
  enter(code)
  guard let segment = q.candidates.firstIndex(of: "我同意") else { fatalError("missing segment") }
  verify(q.select(segment) == nil && !q.selections.isEmpty && slot() == nil, "partial")
  row("分段")
  let kept = q.selections
  q.replaceInput(String(code.prefix(kept.last!.end)) + "qian'wen", keeping: kept)
  verify(q.selections.first?.text == kept.first?.text, "keep")
  row("保留分段")
  verify(q.backspace() && q.isComposing, "undo segment key")
  row("分段退格")
  enter(code)
  if let i = q.candidates.firstIndex(of: "我同意") {
    verify(q.select(i) == nil && q.isComposing, "partial repeat")
    row("分段首选")
    if q.candidates.first == "前文" { pick(0, word) }
  }
  let conflict = NineKeyContext.digits("tong yi qian wen de guan dian")
  enter(conflict)
  row("原首选轮换")
  verify(q.candidates.first == "同意前文的观点", "context top")
  if q.candidates[1].count == q.candidates[0].count {
    let previous = q.candidates[1]
    pick(1, previous)
    enter(conflict)
    verify(q.candidates.first == previous, "declined")
    row("改选后重输")
  }
  enter("62326783736")
  verify(q.candidates.first == "拿到确认", "bare")
  tap("麻烦确认")
  enter("242452")
  row("拆卡与柴卡")
  tap("柴卡")
  enter("242452")
  row("柴卡重输")
  tap("拆卡")
  q.reset()
  q.willSync = { _ = q.drain() }
  for key in code { q.inputLater(String(key)) }
  pick(0, word)
  row("队列选定", word)
  q.willSync = nil
  enter("53")
  row("表情")
  guard let icon = slot() else {
    verify(false, "icon")
    exit(2)
  }
  verify(q.candidates[icon] == "🉑" && q.candidates[icon - 1] == "可", "icon source")
  let before = q.candidates
  verify(!q.deleteCandidate(icon) && q.candidates == before, "delete icon")
  q.loadMoreCandidates()
  verify(
    q.candidates.starts(with: before) && q.candidates.count > before.count && slot() == icon,
    "emoji page")
  tap(q.candidates[icon + 1])
  for raw in ["535", "539", "5394", "5353"] {
    enter(raw)
    row("前缀或整词")
    if raw.count == 3 {
      verify(slot() == nil, "incomplete")
    } else {
      verify(q.candidates.contains(raw == "5394" ? "👌" : "🥤"), "whole")
    }
  }
  enter("539")
  verify(q.backspace() && q.rawInput == "53" && q.candidates.contains("🉑"), "erase prefix")
  q.replaceInput("ke", keeping: [])
  row("选 ke")
  verify(q.candidates.prefix(2) == ["可", "🉑"], "ke")
  q.replaceInput("le", keeping: [])
  row("选 le")
  verify(!q.candidates.contains("🉑"), "le")
  q.replaceInput("ke'xi", keeping: [])
  row("选 ke'xi")
  verify(slot() == nil && q.candidates.contains("可"), "ke xi")
  verify(
    q.select(q.candidates.firstIndex(of: "可")!) == nil && !q.selections.isEmpty && slot() == nil,
    "select 可")
  pick(0, "可惜")
  enter("53")
  tap("🉑")
  EmojiTable.enabled = false
  enter("53")
  verify(slot() == nil && inner.candidates == q.candidates, "emoji off")
  row("关闭表情")
  EmojiTable.enabled = true
  enter("53")
  let next = slot()! + 1
  let following = q.candidates[next]
  verify(following == inner.candidates[next - 1], "mapped delete")
  let deleted = q.deleteCandidate(next)
  row("删除相邻文字", "\(following) · \(deleted)")
  q.reset()
  precondition(inner.prepare(schema: RimeStore.schemaID, useShared: true))
  enter("rq")
  verify(q.isInsertedCandidate(1), "quick date")
  pick(1, q.candidates[1])
  enter("v")
  q.inputNumberKey("3")
  verify(q.commitComposition() == "3", "quick number")
  enter("nihoa")
  if let correction = q.pendingCorrection {
    let idx = correction.place - 1
    row("原纠错", correction.typed)
    let target = q.candidates[idx]
    pick(idx, target)
    verify(q.lastCorrection?.typed == "nihoa", "undo metadata")
    q.replaceInput(correction.typed, keeping: [])
    verify(q.rawInput == "nihoa", "undo restore")
    row("恢复原按键")
  }
  try JSONEncoder().encode(report).write(to: path("result.json"))
  inner.closeSession()
  enclave_rime_finalize()
}

#endif

switch CommandLine.arguments[3] {
case "deploy": try deploy()
case "score": try score()
case "learning": try learning()
case "emoji": try emoji()
#if !REFERENCE
case "interactions": try interactions()
#endif
default: fatalError("Unknown test")
}
