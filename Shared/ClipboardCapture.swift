import Foundation

/// T97：一次手动检查只属于当时可见的剪贴板栏。切走再回来，即使复制计数没变也是一次新的打开。
struct ClipboardCapture {
    struct Request: Equatable {
        let changeCount: Int
        let keyboard: UUID
        /// nil 表示独立的自动保存轮询，不随面板开关取消。
        let column: UUID?
        let consentAt: Date?
    }

    private var keyboard: UUID? = UUID()
    private(set) var visibleColumn: UUID?
    private var pending: Request?

    mutating func hideKeyboard() {
        keyboard = nil
        pending = nil
        visibleColumn = nil
    }

    mutating func showKeyboard() {
        if keyboard == nil { keyboard = UUID() }
    }

    mutating func showColumn() -> UUID {
        hideColumn()
        let id = UUID()
        // 收起时旧视图迟到的 onAppear 不能在重唤后发起读取。
        if keyboard != nil { visibleColumn = id }
        return id
    }

    /// 旧视图的 onDisappear 可能晚于新视图的 onAppear。
    mutating func hideColumn(_ id: UUID? = nil) {
        guard id == nil || id == visibleColumn else { return }
        visibleColumn = nil
        if pending?.column != nil { pending = nil }
    }

    mutating func begin(changeCount: Int, auto: Bool, autoSaveActive: Bool = true, consentAt: Date? = nil) -> Request? {
        guard let keyboard, auto ? autoSaveActive : visibleColumn != nil else { return nil }
        if let pending, pending.changeCount == changeCount,
           isCurrent(pending, autoSaveActive: autoSaveActive, consentAt: consentAt) { return nil }
        let request = Request(changeCount: changeCount, keyboard: keyboard, column: auto ? nil : visibleColumn,
                              consentAt: auto ? consentAt : nil)
        pending = request
        return request
    }

    /// 系统询问粘贴权限期间也能收键盘或关掉自动保存。同一次复制不能沿用上次弹出或授权的结果。
    func isCurrent(_ request: Request, autoSaveActive: Bool, consentAt: Date?) -> Bool {
        guard request.keyboard == keyboard else { return false }
        if let column = request.column { return column == visibleColumn }
        return autoSaveActive && request.consentAt == consentAt
    }

    /// 先核对身份再清掉在途检查，避免旧回调抹掉重新打开时的同一次复制。
    mutating func finish(_ request: Request, hasFullAccess: Bool, enabled: Bool, autoSaveActive: Bool,
                         consentAt: Date? = nil) -> Bool {
        guard pending == request else { return false }
        pending = nil
        return hasFullAccess && enabled && isCurrent(request, autoSaveActive: autoSaveActive, consentAt: consentAt)
    }
}
