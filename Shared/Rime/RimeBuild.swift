import Foundation

/// 部署只在自己的 shared、user 里编译。引擎升级用户词库的步骤也不会去开键盘正在用的库。
struct RimeBuild {
    let shared: URL
    let user: URL
    var build: URL { user.appendingPathComponent("build", isDirectory: true) }
    private var work: URL { shared.deletingLastPathComponent().appendingPathComponent(".deploy-next", isDirectory: true) }
    var candidate: RimeBuild {
        RimeBuild(shared: work.appendingPathComponent("shared", isDirectory: true),
                  user: work.appendingPathComponent("user", isDirectory: true))
    }

    /// 由键盘和部署检查共用。不能将仅有全键盘方案的半份编译结果交给键盘。
    var hasFiles: Bool {
        ["default.yaml", "enclave.schema.yaml", "enclave_t9.schema.yaml", "enclave.table.bin",
         "enclave.prism.bin", "enclave_t9.prism.bin"].allSatisfy {
            FileManager.default.fileExists(atPath: build.appendingPathComponent($0).path)
        }
    }

    /// 只在部署或回前台时读文件头，不在每次按键时读。模型另在正式用户目录检查。
    func valid(grammar: Bool, language: String) -> Bool {
        func text(_ file: String) -> String {
            (try? String(contentsOf: build.appendingPathComponent(file), encoding: .utf8)) ?? ""
        }
        let config = text("default.yaml")
        for name in ["enclave", "enclave_t9", "enclave_en", "enclave_en_t9"] {
            let schema = text(name + ".schema.yaml")
            guard schema.components(separatedBy: .newlines).contains(where: {
                $0.trimmingCharacters(in: .whitespaces) == "schema_id: " + name
            }) else { return false }
            if !name.hasPrefix("enclave_en") {
                guard config.components(separatedBy: .newlines).contains(where: {
                    $0.trimmingCharacters(in: .whitespaces) == "- schema: " + name
                }), schema.components(separatedBy: .newlines).contains("grammar:") == grammar,
                      !grammar || schema.contains(language) else { return false }
            }
            let kinds = name.hasSuffix("_t9") ? ["Prism"] : ["Prism", "Table", "Reverse"]
            for kind in kinds {
                let file = build.appendingPathComponent(name + "." + kind.lowercased() + ".bin")
                guard let handle = try? FileHandle(forReadingFrom: file) else { return false }
                defer { try? handle.close() }
                guard let data = try? handle.read(upToCount: 64), data.count == 64,
                      data.starts(with: "Rime::\(kind)/".utf8) else { return false }
            }
        }
        return true
    }

    /// 仅在基础方案刚编好、模型随后到达时使用。独立副本，不共享可写文件；
    /// librime 会再核对词典和反查表的 checksum，两个方案和 prism 都从头生成。
    func seedTables() throws {
        let fm = FileManager.default
        try fm.createDirectory(at: candidate.build, withIntermediateDirectories: true)
        for name in ["enclave", "enclave_en"] {
            for kind in ["table", "reverse"] {
                let file = name + "." + kind + ".bin"
                try fm.copyItem(at: build.appendingPathComponent(file), to: candidate.build.appendingPathComponent(file))
            }
        }
    }

    /// 同卷改名。已有的目录用 RENAME_SWAP 保证路径始终可用，首次安装用 RENAME_EXCL。
    private func exchange(_ new: URL, _ live: URL) throws {
        let flags: UInt32 = FileManager.default.fileExists(atPath: live.path) ? 0x2 : 0x4
        guard renamex_np(new.path, live.path, flags) == 0 else {
            throw POSIXError(POSIXErrorCode(rawValue: errno) ?? .EIO)
        }
    }

    private var ticket: URL { work.appendingPathComponent("publishing") }
    var pending: Bool { FileManager.default.fileExists(atPath: ticket.path) }

    /// 两次换名之间退出时，先还原 shared。两次都完成则保留新的一对，不回滚已发布的 build。
    /// 只有单个部署任务能访问 work，发生错误时保留现场，下一次先尝试恢复。
    func recover() throws {
        let fm = FileManager.default
        guard fm.fileExists(atPath: work.path) else { return }
        if pending {
            let id = try Data(contentsOf: ticket)
            func matches(_ dir: URL) throws -> Bool {
                let file = dir.appendingPathComponent(".deployment")
                guard fm.fileExists(atPath: file.path) else { return false }
                return try Data(contentsOf: file) == id
            }
            if try matches(shared) && !matches(build) {
                if fm.fileExists(atPath: candidate.shared.path) {
                    try exchange(candidate.shared, shared)
                } else {
                    try exchange(shared, candidate.shared)
                }
            }
        }
        try fm.removeItem(at: work)
    }

    func publish() throws {
        let fm = FileManager.default
        try fm.createDirectory(at: user, withIntermediateDirectories: true)
        let id = Data(UUID().uuidString.utf8)
        for file in [candidate.shared.appendingPathComponent(".deployment"),
                     candidate.build.appendingPathComponent(".deployment"), ticket] {
            try id.write(to: file, options: .atomic)
        }
        try exchange(candidate.shared, shared)
        do {
            try exchange(candidate.build, build)
        } catch {
            try recover()
            throw error
        }
    }

    func discardWork() {
        try? FileManager.default.removeItem(at: work)
    }
}
