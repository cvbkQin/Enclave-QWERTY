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
// 临时用户目录。对同一拼写分别走一般重输和真正的九宫格手选入口。
struct HandPicked: Encodable {
  var syllables = 0
  var additions = [String: Int]()
  var before = [String: [[String]]]()
  var after = [String: [[String]]]()
}

// 独立的临时用户目录。查表不调 Rime.select，也不能改变普通按键的候选、原码和学习。
func characterParts() throws {
  let engine = RimeEngine.shared
  let q = QueuedEngine.shared
  precondition(engine.prepare(schema: t9 ? RimeStore.nineKeySchemaID : RimeStore.schemaID, useShared: true))
  var report = [String: String]()
  let resource = URL(fileURLWithPath: CommandLine.arguments[0]).deletingLastPathComponent()
    .appendingPathComponent("character_parts.tsv")
  let table = CharacterPartsTable(url: resource)
  func enter(_ raw: String) {
    q.reset()
    for key in raw { precondition(q.input(String(key)) == nil, "unexpected direct commit " + raw) }
    precondition(q.rawInput == raw)
  }
  let controls = t9 ? ["8", "53", "6868"] : ["ui", "uv", "user", "usb", "url", "update", "umami", "ujinjinjin"]
  func expectedReturn(_ raw: String) -> String {
    t9 ? NineKeySpelling.committed(composition: q.composition, raw: raw, from: 0) : raw
  }
  var baseline = [String: [String]]()
  for raw in controls {
    enter(raw)
    baseline[raw] = q.candidates
    let expected = expectedReturn(raw)
    precondition(!expected.isEmpty && q.commitComposition() == expected)
  }
  func encode(_ parts: [String]) -> String {
    if t9 { return NineKeyContext.digits(parts.joined()) }
    return parts.map { scheme?.code(for: $0) ?? $0 }.joined()
  }
  let examples = [(["jin","jin","jin"], "鑫"), (["niu","niu","niu"], "犇"), (["shui","shui","shui"], "淼"),
                  (["mu","mu"], "林"), (["mu","mu"], "相")]
  var selected = ""
  var elapsed = [Int]()
  for (sounds, word) in examples {
    let raw = encode(sounds)
    var query = CharacterParts(nine: t9, scheme: scheme, traditional: false)
    for key in raw {
      let start = DispatchTime.now().uptimeNanoseconds
      query.type(String(key), table: table)
      elapsed.append(Int((DispatchTime.now().uptimeNanoseconds - start) / 1000))
    }
    guard let hit = query.visible.first(where: { $0.word == word }) else { fatalError("missing " + word) }
    let revision = query.revision
    if word == "林" || word == "相" {
      query.edit(0)
      query.choose("mu", form: "木")
      query.choose("mu", form: word == "林" ? "木" : "目")
      precondition(query.visible.map(\.word) == [word])
      precondition(query.selected(hit, revision: revision) == nil)
      report["stale"] = "blocked"
    }
    selected += query.selected(hit, revision: query.revision) ?? "?"
    report[word] = raw
    precondition(!q.isComposing)
    if let scheme {
      precondition(table.lookup(sounds.joined(), nine: false, scheme: scheme, traditional: false).contains { $0.word == word })
    }
  }
  for raw in controls {
    enter(raw)
    let original = q.candidates
    if !t9 && scheme == nil && raw.hasPrefix("u") {
      var query = CharacterParts(nine: false, scheme: nil, traditional: false, dedicated: false)
      query.type(String(q.rawInput.dropFirst()), table: table)
      if raw == "umami" { precondition(query.visible.map(\.word) == ["糜","縻"]) }
      if raw == "ujinjinjin" { precondition(query.visible.map(\.word) == ["鑫"]) }
      report[raw] = "\(original.count) + \(query.visible.count)"
    }
    let expected = expectedReturn(raw)
    precondition(original == baseline[raw] && original == q.candidates && q.commitComposition() == expected)
  }
  report["selected"] = selected
  report["controlCount"] = String(controls.count)
  report["lookupP95us"] = String(elapsed.sorted()[elapsed.count * 95 / 100])
  try JSONEncoder().encode(report).write(to: path("result.json"))
  engine.closeSession()
  enclave_rime_finalize()
}

func handPickedEmoji(_ mode: String) throws {
  let inner = RimeEngine.shared
  let q = QueuedEngine.shared
  let keyboard: InputEngine = q
  precondition(inner.prepare(schema: RimeStore.nineKeySchemaID, useShared: true))
  func enter(_ digits: String) {
    q.reset()
    for digit in digits { _ = q.input(String(digit)) }
  }
  func choose(_ spelling: String, manual: Bool = true) {
    if manual { keyboard.choosePinyin(spelling, keeping: []) }
    else { keyboard.replaceInput(spelling, keeping: []) }
  }
  func slot() -> Int? {
    let slots = q.candidates.indices.filter(q.isInsertedCandidate)
    precondition(slots.count <= 1 && slots.first != 0)
    var words = q.candidates
    if let i = slots.first { words.remove(at: i) }
    precondition(words == inner.candidates)
    return slots.first
  }
  defer {
    inner.closeSession()
    enclave_rime_finalize()
  }
  if mode == "handPicked" {
    var report = HandPicked()
    for syllable in PinyinTable.syllables.sorted() {
      let digits = NineKeyContext.digits(syllable)
      enter(digits)
      let direct = q.candidates
      choose(syllable, manual: false)
      let old = q.candidates
      let previous = slot()
      let originalWords = inner.candidates
      enter(digits)
      choose(syllable)
      report.syllables += 1
      let index = slot()
      precondition(originalWords == inner.candidates)
      if previous == nil {
        let expected = originalWords.indices.prefix(6).dropFirst(4).first { i in
          guard let icon = EmojiTable.emoji(for: originalWords[i]), !originalWords.contains(icon) else { return false }
          return inner.canAttachEmoji(at: i, raw: syllable)
        }
        precondition(index == expected.map { $0 + 1 }, "manual coverage: " + syllable)
      }
      if previous != nil || index == nil {
        precondition(q.candidates == old)
        if let index { precondition(!q.isSupplementaryEmoji(index)) }
        continue
      }
      let at = index!
      precondition((at == 5 || at == 6) && q.isSupplementaryEmoji(at))
      let menu = q.candidates
      let icon = menu[at]
      precondition(icon == EmojiTable.emoji(for: menu[at - 1]))
      precondition(inner.canAttachEmoji(at: at - 1, raw: syllable))
      precondition(!q.deleteCandidate(at) && q.candidates == menu)
      q.loadMoreCandidates()
      precondition(q.candidates.starts(with: menu) && slot() == at)
      // 点图标不能学到来源文字。数字和手选两种复输的整页都必须不变。
      precondition(q.select(at) == icon && !q.isComposing && q.rawInput.isEmpty)
      enter(digits)
      precondition(q.candidates == direct)
      choose(syllable)
      precondition(q.candidates == menu)
      report.additions[syllable] = at
      q.inputLater("2")
      _ = q.drain()
      precondition(!q.candidates.indices.contains(where: q.isSupplementaryEmoji))
      precondition(q.backspace())
      if q.rawInput == syllable { precondition(q.candidates == menu) }
      q.replaceInput(digits, keeping: [])
      precondition(q.candidates == direct)
      EmojiTable.enabled = false
      choose(syllable)
      precondition(q.candidates == originalWords && slot() == nil)
      EmojiTable.enabled = true
      choose(syllable, manual: false)
      precondition(q.candidates == old)
    }
    // 30 个此前未直接命中的目标，逐音节尝试。后缀仍为数字时不得扩大范围。
    for sample in input.tests {
      let parts = sample.py.split(separator: " ").map(String.init)
      for manual in [false, true] {
        enter(NineKeyContext.digits(sample.py))
        var pairs = [[String]]()
        for end in 1...parts.count {
          let suffix = NineKeyContext.digits(parts.dropFirst(end).joined())
          let raw = parts.prefix(end).joined(separator: "'") + (suffix.isEmpty ? "" : "'" + suffix)
          choose(raw, manual: manual)
          if let i = slot() {
            if parts.count > 1 { precondition(!q.isSupplementaryEmoji(i)) }
            pairs.append([q.candidates[i - 1], q.candidates[i]])
          }
        }
        if manual { report.after[sample.id] = pairs } else { report.before[sample.id] = pairs }
      }
    }
    try JSONEncoder().encode(report).write(to: path("result.json"))
    return
  }

  // 每种操作各跑两份空白用户词库，比较点选/删除的实际返回和学习后的文字菜单。
  let manual = mode.hasPrefix("withIcon")
  var rows = [[String]]()
  for test in input.tests {
    let at = Int(test.id)!
    let digits = NineKeyContext.digits(test.py)
    enter(digits)
    choose(test.py, manual: manual)
    precondition(slot() == (manual ? at : nil))
    let source = mode.hasSuffix("Source") ? at - 1 : at
    let shown = manual && source >= at ? source + 1 : source
    let word = inner.candidates[source]
    precondition(q.candidates[shown] == word)
    if mode.hasSuffix("Delete") {
      rows.append([word, String(q.deleteCandidate(shown))] + inner.candidates)
    } else {
      precondition(q.select(shown) == word && !q.isComposing)
      rows.append([word])
    }
    enter(digits)
    rows.append(inner.candidates)
    choose(test.py, manual: manual)
    rows.append(inner.candidates)
  }
  // 已有表情仍和点来源字一样学习。
  enter("53")
  let icon = slot()!
  precondition(!q.isSupplementaryEmoji(icon) && q.candidates[icon] == "🉑")
  precondition(q.select(manual ? icon : icon - 1) == (manual ? "🉑" : "可"))
  enter("53")
  rows.append(inner.candidates)
  try JSONEncoder().encode(rows).write(to: path("result.json"))
}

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

#if !REFERENCE
// T154 走产品 QueuedEngine；部署、查询与点选均使用临时词库和合成样本。
func wholeWords() throws {
  let engine = RimeEngine.shared
  let q = QueuedEngine.shared
  let schema = t9 ? RimeStore.nineKeySchemaID : RimeStore.schemaID
  let start = DispatchTime.now().uptimeNanoseconds
  precondition(engine.prepare(schema: schema, useShared: true))
  let cold = Int((DispatchTime.now().uptimeNanoseconds - start) / 1000)
  let terms = "iPhone hello good home ChatGPT PDF app Wi-Fi can he AI USB iPad GitHub iOS OpenAI meeting world office zoom".split(separator: " ").map(String.init)
  var timings = [Int]()
  func englishCode(_ word: String) -> String {
    let text = WholeWord.Query.spelling(word)
    return t9 ? NineKeyContext.digits(text) : text
  }
  func chineseCode(_ pinyin: String) -> String {
    if t9 { return NineKeyContext.digits(pinyin) }
    return pinyin.split(separator: " ").map { scheme?.code(for: String($0)) ?? String($0) }.joined()
  }
  func enter(_ keys: String) {
    q.reset()
    for key in keys {
      let before = DispatchTime.now().uptimeNanoseconds
      _ = q.input(String(key))
      timings.append(Int((DispatchTime.now().uptimeNanoseconds - before) / 1000))
    }
  }
  func verify(_ ok: Bool, _ name: String) {
    precondition(ok, "T154 " + layout + " " + name)
  }
  func rank(_ term: String) -> Int { q.candidates.firstIndex(of: term).map { $0 + 1 } ?? 0 }
  func select(_ word: String, learn: Bool = false) -> WholeWord.Memory.Undo? {
    guard let i = q.candidates.firstIndex(of: word) else { fatalError("T154 missing " + word) }
    let id = q.menuID
    let choice = q.explicitChoice(i, menu: id)
    let committed = q.select(i)
    verify(committed == word && !q.isComposing && q.rawInput.isEmpty, "select " + word)
    verify(q.explicitChoice(i, menu: id) == nil, "stale snapshot")
    if learn, let choice { return q.record(choice, committed: committed!) }
    return nil
  }

  var result = [String: [Int]]()
  q.configureEnglish(.off)
  var baseline = [String: [String]]()
  for word in terms { enter(englishCode(word)); baseline[word] = q.candidates }
  let originalTimes = timings.sorted()
  var baselineUsage = rusage()
  getrusage(RUSAGE_SELF, &baselineUsage)
  timings = []
  q.configureEnglish(.personalized)
  var hits = 0
  for word in terms {
    enter(englishCode(word))
    let old = baseline[word]!
    let current = q.candidates
    let r = rank(word)
    result[word] = [(old.firstIndex(of: word) ?? -1) + 1, r]
    guard r != 0 else { continue }
    hits += 1
    verify(q.isEnglishWord(r - 1) && current.filter { $0 == word }.count == 1, "source " + word)
    verify(current.first == old.first || old.isEmpty, "first " + word)
    verify(current.filter { !$0.allSatisfy(\.isASCII) } == old.filter { !$0.allSatisfy(\.isASCII) }, "order " + word)
    verify(!q.deleteCandidate(r - 1), "delete " + word)
    let token = q.menuID
    q.loadMoreCandidates()
    verify(q.candidates.starts(with: current) && q.menuID == token &&
           q.candidates.filter { $0 == word }.count == 1, "page " + word)
    _ = select(word)
  }
  let targetTimes = timings.sorted()
  print("T154", layout, "target ranks", terms.map { result[$0]! }, "hits", hits)
  verify(hits == terms.count, "missing " + terms.filter { result[$0]![1] == 0 }.joined(separator: ","))
  for input in ["ni hao","wo ai ni","wo yong","cha xun","shou ji","bei jing","xie xie","wo men","shi","hao","ta","you","shi wu","jin tian","zhong guo"] {
    let keys = chineseCode(input)
    q.configureEnglish(.off)
    enter(keys)
    let original = q.candidates
    q.configureEnglish(.personalized)
    enter(keys)
    verify(!original.isEmpty && q.candidates.first == original.first, "Chinese first " + input)
  }
  for word in ["he", "AI", "women"] {
    let keys = englishCode(word)
    enter(keys)
    let top = q.candidates.first
    for _ in 0..<2 { _ = select(word, learn: true); enter(keys) }
    if let top, top.contains(where: { !$0.isASCII }), scheme == nil || keys.count <= 3 {
      verify(q.candidates.first == top, "strong Chinese " + word)
    }
  }
  let code = englishCode("home")
  enter(code)
  let initial = rank("home")
  guard let undo = select("home", learn: true) else { fatalError("T154 learning") }
  enter(code)
  let once = rank("home")
  verify(once > 0 && once <= 2, "promote")
  q.rollback(undo)
  enter(code)
  verify(rank("home") == initial, "rollback")
  _ = select("home", learn: true)
  enter(code)
  _ = select("home", learn: true)
  enter(code)
  result["learning"] = [initial, once, rank("home")]
  verify(rank("home") > 0 && rank("home") <= once, "second promotion")
  q.configureEnglish(.words)
  enter(code)
  verify(rank("home") == initial && q.explicitChoice(initial - 1, menu: q.menuID) == nil, "private")
  if t9 {
    verify(rank("good") > 0 && rank("gone") > 0, "same code")
    enter("53")
    q.choosePinyin("ke", keeping: [])
    verify(!q.candidates.indices.contains(where: q.isEnglishWord), "pinyin")
    enter("474663")
    q.choosePinyin("i'74663", keeping: [])
    verify(rank("iPhone") > 0, "explicit first letter")
  }
  for raw in ["a","iph","hel"] {
    enter(t9 ? NineKeyContext.digits(raw) : raw)
    verify(rank("iPhone") == 0 && rank("hello") == 0, "no completion")
  }
  var sentence = ""
  for (keys, word) in [(chineseCode("wo yong"), "我用"), (englishCode("iPhone"), "iPhone"), (chineseCode("cha xun"), "查询")] {
    enter(keys)
    if rank(word) == 0 { q.loadMoreCandidates() }
    guard let i = q.candidates.firstIndex(of: word), let committed = q.select(i), committed == word else {
      fatalError("T154 three selections " + layout + " " + word)
    }
    sentence += committed
  }
  verify(sentence == "我用iPhone查询", "no extra space")
  var usage = rusage()
  getrusage(RUSAGE_SELF, &usage)
  result["measurements"] = [cold, originalTimes[originalTimes.count * 95 / 100],
                            targetTimes[targetTimes.count * 95 / 100], Int(usage.ru_maxrss)]
  result["baselinePeak"] = [Int(baselineUsage.ru_maxrss)]
  result["coverage"] = [hits, 15, 3]
  try JSONEncoder().encode(result).write(to: path("result.json"))
  engine.closeSession()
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
case "wholeWords": try wholeWords()
case "handPicked", "withIconSource", "withoutIconSource", "withIconNext", "withoutIconNext",
     "withIconDelete", "withoutIconDelete":
  try handPickedEmoji(CommandLine.arguments[3])
case "characterParts": try characterParts()
#endif
default: fatalError("Unknown test")
}
