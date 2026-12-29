import CoreGraphics

/// 大爆炸划选时手指划到了哪个词（WordGridView 用；bug #75）。
///
/// 划选从按下的那个词按阅读顺序选到手指下的词，能跨行。原来手指下是哪一行按离哪一行的中线近算：横着划时手指难免往下（或往上）偏，
/// 偏过两行正中（离这一行中线 18pt，按在词块下半边时偏几 pt 就到）就换到了下一行，这一行剩下的词连下一行开头一下全选上
/// （12-16 真机录屏：在第二行从「是」往右划，划到「哪」后一下选到第三行的「说」，已选从 6 个跳到 17 个）。
/// 现在换行要手指明显进到别的行：离现在这一行的中线超过 switchDistance 才换（大约进到那一行词块的三分之一），
/// 在这之前一直按现在这一行、手指的横坐标找词。
enum WordSweep {
    /// 手指在 point 时划到哪个词、它在哪一行（行的中线 y）。
    /// - row：现在在哪一行（上一次的结果，开始时是按下的那个词那一行）；nil 时直接取离手指最近的一行。
    /// - 在一行里：手指横坐标落在哪个词上（两边各放宽 slack，词块之间的空隙对半分），落在行外取最近的那头。
    /// - last：上一次划到的词。手指还在它两边 stick 以内就不换，停在两个词交界处时不来回选上、取消、一直震
    ///   （12-16 录屏里「跟」「你」之间 0.1 秒里来回变了三次）。
    static func target(frames: [CGRect], at point: CGPoint, row: CGFloat?, switchDistance: CGFloat,
                       last: Int? = nil, slack: CGFloat = 2.5, stick: CGFloat = 6.5) -> (index: Int, row: CGFloat)? {
        guard !frames.isEmpty else { return nil }
        let rows = Set(frames.map(\.midY))
        guard let nearest = rows.min(by: { abs($0 - point.y) < abs($1 - point.y) }) else { return nil }
        var line = nearest
        if let row, rows.contains(row), abs(point.y - row) <= switchDistance { line = row }
        let members = frames.indices.filter { frames[$0].midY == line }
        guard let first = members.first else { return nil }
        let x = point.x
        if let last, last < frames.count, frames[last].midY == line,
           frames[last].minX - stick <= x, x <= frames[last].maxX + stick {
            return (last, line)
        }
        let index = members.first { frames[$0].minX - slack <= x && x <= frames[$0].maxX + slack }
            ?? members.last { frames[$0].minX <= x }
            ?? first
        return (index, line)
    }
}
