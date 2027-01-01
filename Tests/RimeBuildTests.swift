import Foundation
import XCTest

/// T142。用固定时刻和临时目录模拟中断，不等待真实的两分钟，不访问 App Group。
final class RimeBuildTests: XCTestCase {
    private let start = Date(timeIntervalSince1970: 1_800_000_000)
    private let language = "wanxiang-lts-zh-hans"
    private let fm = FileManager.default

    func testLongForegroundWaitDoesNotEndTheRound() {
        for stage in [RimeDeployment.Stage.waitingForEngine, .compiling, .finishingEngine] {
            var log = RimeDeployment(round: 1, foreground: true, at: start)
            log.record(stage, foreground: true, at: start + 5)
            XCTAssertFalse(log.isLongWait(at: start + RimeDeployment.longWait - 1))
            XCTAssertTrue(log.isLongWait(at: start + RimeDeployment.longWait))
            XCTAssertTrue(log.isLongWait(at: start + 10_800))
            XCTAssertTrue(log.running)
            XCTAssertEqual(log.stage, stage)
            XCTAssertEqual(log.elapsed(at: start + 10_800), 10_800)
            log.record(.failed, foreground: true, at: start + 10_801)
            log.record(.done, foreground: true, at: start + 10_802)
            XCTAssertEqual(log.stage, .failed)
            XCTAssertFalse(log.running)
            XCTAssertFalse(log.isLongWait(at: start + 11_000))
            XCTAssertEqual(log.elapsed(at: start + 11_000), 10_801)
        }
    }

    func testInterruptedRoundPreservesStageTimesAndForegroundChanges() throws {
        var log = RimeDeployment(round: 2, foreground: true, recovering: true, at: start)
        log.record(.dictionaries, foreground: true, at: start + 1)
        log.record(.waitingForEngine, foreground: true, at: start + 3)
        log.record(.waitingForEngine, foreground: true, at: start + 4)
        log.record(.compiling, foreground: true, at: start + 6)
        log.record(.compiling, foreground: false, at: start + 8)
        log.record(.compiling, foreground: true, at: start + 12)
        let data = try JSONEncoder().encode(log)
        var restored = try JSONDecoder().decode(RimeDeployment.self, from: data)
        XCTAssertEqual(restored, log)
        XCTAssertTrue(restored.running)
        XCTAssertEqual(restored.events.map { $0.at.timeIntervalSince(start) }, [0, 1, 3, 6, 8, 12])
        XCTAssertEqual(restored.events.map(\.foreground), [true, true, true, true, false, true])
        restored.record(.done, foreground: true, at: start + 30)
        XCTAssertFalse(restored.running)
        XCTAssertEqual(restored.elapsed(at: start + 200), 30)
    }

    private func temporaryBuild() throws -> RimeBuild {
        let root = fm.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        try fm.createDirectory(at: root, withIntermediateDirectories: false)
        addTeardownBlock { try FileManager.default.removeItem(at: root) }
        return RimeBuild(shared: root.appendingPathComponent("shared"), user: root.appendingPathComponent("user"))
    }

    private func write(_ text: String, to dir: URL, _ file: String) throws {
        let url = dir.appendingPathComponent(file)
        try fm.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        try Data(text.utf8).write(to: url)
    }

    private func read(_ dir: URL, _ file: String) throws -> String {
        try String(contentsOf: dir.appendingPathComponent(file), encoding: .utf8)
    }

    /// 只造校验需要的配置和文件头。真实引擎的候选另由 Input quality 验证。
    private func populate(_ target: RimeBuild, grammar: Bool) throws {
        try write("schema_list:\n  - schema: enclave\n  - schema: enclave_t9\n", to: target.build, "default.yaml")
        for name in ["enclave", "enclave_t9", "enclave_en", "enclave_en_t9"] {
            var schema = "schema:\n  schema_id: \(name)\n"
            if grammar && !name.hasPrefix("enclave_en") { schema += "grammar:\n  language: \(language)\n" }
            try write(schema, to: target.build, name + ".schema.yaml")
            for kind in (name.hasSuffix("_t9") ? ["Prism"] : ["Prism", "Table", "Reverse"]) {
                let header = "Rime::\(kind)/1.0" + String(repeating: "\0", count: 64)
                try write(header, to: target.build, name + "." + kind.lowercased() + ".bin")
            }
        }
    }

    func testRequiresBothLayoutsAndMatchingGrammar() throws {
        let candidate = try temporaryBuild().candidate
        try populate(candidate, grammar: false)
        XCTAssertTrue(candidate.valid(grammar: false, language: language))
        XCTAssertFalse(candidate.valid(grammar: true, language: language))
        try populate(candidate, grammar: true)
        XCTAssertTrue(candidate.hasFiles)
        XCTAssertTrue(candidate.valid(grammar: true, language: language))
        XCTAssertFalse(candidate.valid(grammar: false, language: language))
        XCTAssertFalse(candidate.valid(grammar: true, language: "other-model"))
        for name in ["enclave", "enclave_t9"] {
            let file = name + ".schema.yaml"
            let schema = try read(candidate.build, file)
            try write("schema:\n  schema_id: \(name)\n", to: candidate.build, file)
            XCTAssertFalse(candidate.valid(grammar: true, language: language), name)
            try fm.removeItem(at: candidate.build.appendingPathComponent(file))
            XCTAssertFalse(candidate.hasFiles, name)
            try write(schema, to: candidate.build, file)
        }
        try write("schema_list:\n  - schema: enclave_t9\n", to: candidate.build, "default.yaml")
        XCTAssertFalse(candidate.valid(grammar: true, language: language))
    }

    func testRejectsTruncatedAndWrongBinaryHeaders() throws {
        let live = try temporaryBuild()
        try populate(live, grammar: true)
        for file in ["enclave.prism.bin", "enclave_t9.prism.bin", "enclave.table.bin",
                     "enclave.reverse.bin", "enclave_en.prism.bin", "enclave_en_t9.prism.bin", "enclave_en.table.bin", "enclave_en.reverse.bin"] {
            let good = try read(live.build, file)
            try write(String(good.prefix(63)), to: live.build, file)
            XCTAssertFalse(live.valid(grammar: true, language: language), file)
            try write(String(repeating: "?", count: 64), to: live.build, file)
            XCTAssertFalse(live.valid(grammar: true, language: language), file)
            try write(good, to: live.build, file)
        }
        XCTAssertTrue(live.valid(grammar: true, language: language))
    }

    private func markPair(_ target: RimeBuild, _ generation: String) throws {
        try write(generation, to: target.shared, "data_version.txt")
        try write(generation, to: target.build, "default.yaml")
    }

    private func checkPair(_ live: RimeBuild, _ generation: String) throws {
        XCTAssertEqual(try read(live.shared, "data_version.txt"), generation)
        XCTAssertEqual(try read(live.build, "default.yaml"), generation)
        XCTAssertEqual(try read(live.user, "enclave.userdb/CURRENT"), "keep")
        XCTAssertFalse(live.pending)
    }

    func testFailureBeforeFirstRenameKeepsPreviousBuildAndLearning() throws {
        let live = try temporaryBuild()
        try write("keep", to: live.user, "enclave.userdb/CURRENT")
        try markPair(live, "old")
        try write("new", to: live.candidate.shared, "data_version.txt")
        // 候选 build 未产出，不能动正式目录。
        XCTAssertThrowsError(try live.publish())
        try live.recover()
        try checkPair(live, "old")
    }

    func testInterruptionBetweenRenamesRollsBackOnlyShared() throws {
        for upgrading in [false, true] {
            let live = try temporaryBuild()
            try write("keep", to: live.user, "enclave.userdb/CURRENT")
            if upgrading { try markPair(live, "old") }
            try markPair(live.candidate, "new")
            try live.publish()
            XCTAssertTrue(live.pending)
            // 撤销第二次换名，留下 shared 已换、build 未换的现场和真实发布标记。
            if upgrading {
                XCTAssertEqual(renamex_np(live.build.path, live.candidate.build.path, 0x2), 0)
            } else {
                try fm.moveItem(at: live.build, to: live.candidate.build)
            }
            try live.recover()
            try live.recover()
            if upgrading {
                try checkPair(live, "old")
            } else {
                XCTAssertFalse(fm.fileExists(atPath: live.shared.path))
                XCTAssertFalse(fm.fileExists(atPath: live.build.path))
                XCTAssertFalse(live.pending)
                XCTAssertEqual(try read(live.user, "enclave.userdb/CURRENT"), "keep")
            }
        }
    }

    func testInterruptionAfterBothRenamesKeepsNewBuildAndLearning() throws {
        let live = try temporaryBuild()
        try write("keep", to: live.user, "enclave.userdb/CURRENT")
        for generation in ["first", "second"] {
            try markPair(live.candidate, generation)
            try write("temporary", to: live.candidate.user, "enclave.userdb/CURRENT")
            try live.publish()
            XCTAssertTrue(live.pending)
            try live.recover()
            try checkPair(live, generation)
            XCTAssertFalse(fm.fileExists(atPath: live.candidate.user.path))
        }
    }
}

extension RimeBuildTests {
    func testModelArrivingDuringFirstDeploymentSeedsOnlyTables() throws {
        let live = try temporaryBuild()
        try populate(live, grammar: false)
        try live.seedTables()
        let files = try fm.contentsOfDirectory(atPath: live.candidate.build.path)
        XCTAssertEqual(Set(files), ["enclave.table.bin", "enclave.reverse.bin", "enclave_en.table.bin", "enclave_en.reverse.bin"])
        try write("changed", to: live.candidate.build, "enclave.table.bin")
        XCTAssertTrue(live.valid(grammar: false, language: language))
    }

    func testBackgroundReplacementChangesKeyboardGenerationEvenWithExtensions() throws {
        let live = try temporaryBuild()
        let target = live.user.appendingPathComponent("x.gram")
        let staging = live.user.appendingPathComponent("x.gram.download")
        try write("Rime::Grammar/1.0 A", to: live.user, "x.gram")
        let first = try XCTUnwrap(GrammarModel.generation(of: target))
        XCTAssertThrowsError(try GrammarModel.replace(target, with: staging))
        XCTAssertEqual(GrammarModel.generation(of: target), first)
        try write("Rime::Grammar/1.0 B", to: live.user, "x.gram.download")
        try GrammarModel.replace(target, with: staging)
        let second = try XCTUnwrap(GrammarModel.generation(of: target))
        XCTAssertNotEqual(first, second)
        let old = "base+gram:\(first)+ext:a@1"
        let new = "base+gram:\(second)+ext:a@1"
        XCTAssertTrue(GrammarModel.onlyModelReplaced(from: old, to: new))
        XCTAssertTrue(GrammarModel.onlyModelReplaced(from: "base+gram+ext:a@1", to: new))
        XCTAssertFalse(GrammarModel.onlyModelReplaced(from: old, to: old))
        XCTAssertFalse(GrammarModel.onlyModelReplaced(from: old, to: new + ",b@1"))
        XCTAssertFalse(GrammarModel.onlyModelReplaced(from: "base+ext:a@1", to: new))
        XCTAssertTrue(GrammarModel.addingModel(from: "base+ext:a@1", to: new))
        XCTAssertFalse(GrammarModel.addingModel(from: nil, to: new))
        XCTAssertFalse(GrammarModel.addingModel(from: "different+ext:a@1", to: new))
        XCTAssertEqual(GrammarModel.tag(in: "base+grammar+ext:gram"), "")
    }
}

extension RimeBuildTests {
    func testWaitingForNewModelIsNotTheCurrentDeployment() {
        typealias Step = GrammarModel.InstallationStep
        XCTAssertEqual(Step.deployment(active: "+gram:2", running: nil, foreground: true), .awaitingDeployment)
        XCTAssertEqual(Step.deployment(active: "+gram:2", running: "+gram:1", foreground: true), .awaitingDeployment)
        XCTAssertEqual(Step.deployment(active: "+gram:2", running: nil, foreground: false), .awaitingForeground)
        XCTAssertEqual(Step.deployment(active: "+gram:2", running: "+gram:2", foreground: true), .deploying)
    }

    func testHeaderIsNotSHAVerificationAndProofDoesNotSurviveReplacement() throws {
        let live = try temporaryBuild()
        let file = live.user.appendingPathComponent("model.gram")
        try write("Rime::Grammar/1.0", to: live.user, "model.gram")
        XCTAssertTrue(GrammarModel.isValid(file))
        XCTAssertNil(GrammarModel.VerifiedFile(file, matchedSHA: false))
        let proof = try XCTUnwrap(GrammarModel.VerifiedFile(file, matchedSHA: true))
        let data = try JSONEncoder().encode(proof)
        let restored = try JSONDecoder().decode(GrammarModel.VerifiedFile.self, from: data)
        XCTAssertTrue(restored.matches(file))
        try write("Rime::Grammar/1.0", to: live.user, "next")
        try GrammarModel.replace(file, with: live.user.appendingPathComponent("next"))
        XCTAssertFalse(restored.matches(file))
    }
}
