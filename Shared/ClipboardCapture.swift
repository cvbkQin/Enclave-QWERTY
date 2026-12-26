import Foundation

/// T97：一次手动检查只属于当时可见的剪贴板栏。切走再回来，即使复制计数没变也是一次新的打开。
struct ClipboardCapture {
    struct Request: Equatable {
        let changeCount: Int
        /// nil 表示独立的自动保存轮询，不随面板开关取消。
        let column: UUID?
    }

    private(set) var visibleColumn: UUID?
    private var pending: Request?

    mutating func showColumn() -> UUID {
        hideColumn()
        let id = UUID()
        visibleColumn = id
        return id
    }

    /// 旧视图的 onDisappear 可能晚于新视图的 onAppear。
    mutating func hideColumn(_ id: UUID? = nil) {
        guard id == nil || id == visibleColumn else { return }
        visibleColumn = nil
        if pending?.column != nil { pending = nil }
    }

    mutating func begin(changeCount: Int, auto: Bool) -> Request? {
        guard auto || visibleColumn != nil, pending?.changeCount != changeCount else { return nil }
        let request = Request(changeCount: changeCount, column: auto ? nil : visibleColumn)
        pending = request
        return request
    }

    /// 先核对身份再清掉在途检查，避免旧回调抹掉重新打开时的同一次复制。
    mutating func finish(_ request: Request, hasFullAccess: Bool, enabled: Bool, autoSaveActive: Bool) -> Bool {
        guard pending == request else { return false }
        pending = nil
        guard hasFullAccess, enabled else { return false }
        return request.column == nil ? autoSaveActive : request.column == visibleColumn
    }
}
