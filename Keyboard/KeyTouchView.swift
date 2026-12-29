import SwiftUI
import UIKit

/// 盖在按键上方的透明触摸层，照系统键盘的手感处理触摸：
/// 多指连打（新手指按下时先上屏上一个键）、手指滑到别的键上会跟着换、
/// Shift 和 123 按下就生效、从 123 滑到符号上松手直接打出来、
/// 删除键长按连删并加速、长按空格进入光标移动模式。
final class KeyTouchView: UIView {
    weak var model: KeyboardModel?
    var layout = KeyLayoutResult()

    private final class Tracking {
        var key: KeySpec
        var fired = false
        var partsEpoch: UInt = 0
        var entry: KeyKind?
        var document: UUID?
        var dedicated = false

        @MainActor func permitsParts(_ model: KeyboardModel) -> Bool {
            entry == key.kind && partsEpoch == model.partsEpoch && document == model.partsDocument
        }
        var timer: Timer?
        var repeats = 0
        /// 长按空格变成触控板后，手指移动换成光标移动（第 61 条）。
        var trackpad: TrackpadCursor?
        /// 从 123 键按下后滑到了符号上。
        var slidFromLayer = false
        /// 长按弹出了备选条，松手时打出选中的那个。
        var alternates = false
        /// 回答卡里按住回车弹出了「上润色、左问答」十字（第 70 条），松手执行选中的那个。
        var enterCross = false
        /// 按下的位置，九宫格按住直接往外划用。
        var start: CGPoint = .zero
        /// iPad 11 寸字母键往下滑过了（PK1），松手打键帽上的灰色小字。
        var flickDown = false

        init(key: KeySpec) { self.key = key }
    }

    private var tracking: [UITouch: Tracking] = [:]
    /// 长按空格多久变成触控板。
    private static let trackpadDelay: TimeInterval = 0.35
    /// 九宫格按住划出多远算方向划：至少 24pt，键宽的四成（竖屏约 30pt）。
    /// 原来固定 16pt，打得快时手指往下一个键带一下就超过，打出的是划出来的字母而不是数字。
    private static let flickMinDistance: CGFloat = 24
    private static let flickWidthRatio: CGFloat = 0.4
    /// iPad 字母键往下滑多远算下滑：至少 14pt，键帽高的三成（竖屏 15、横屏 17），和原生差不多轻轻一拉。
    private static let padFlickMinDistance: CGFloat = 14
    private static let padFlickRatio: CGFloat = 0.3
    /// 回车弹出十字：按住 0.3 秒，或手指移动超过 16pt（和 ABC 键、逗号键一样，第 70 条）。
    private static let enterCrossDelay: TimeInterval = 0.3
    private static let enterCrossDistance: CGFloat = 16

    override init(frame: CGRect) {
        super.init(frame: frame)
        isMultipleTouchEnabled = true
        // 不能用 .clear：完全透明的地方（键之间的缝）系统不把触摸交给键盘，按了没反应。
        backgroundColor = UIColor(white: 0, alpha: 0.001)
    }

    required init?(coder: NSCoder) { fatalError("init(coder:) has not been implemented") }

    /// 九宫格的拼音选择栏盖在这一层上面，那块区域的触摸交给它。
    override func point(inside point: CGPoint, with event: UIEvent?) -> Bool {
        if let column = layout.pinyinColumn, column.contains(point) { return false }
        if let column = layout.operatorColumn, column.contains(point) { return false }
        if let middle = layout.middle, middle.contains(point) { return false }
        if let upper = layout.padUpper, upper.contains(point) { return false }
        return super.point(inside: point, with: event)
    }

    private func key(at point: CGPoint) -> KeySpec? {
        let hit = layout.keys.first(where: { $0.frame.contains(point) })
            // 落在缝隙或边缘外：取最近的键。
            ?? layout.keys.min { distance($0.frame, point) < distance($1.frame, point) }
        // 打拼音：交界附近按拼音规律判给更可能的字母（动态热区）；学到了手指习惯时，按挪过的键中心判。
        guard let hit else { return nil }
        if model?.inParts == true { return hit }
        let raw = model?.pinyinContextForTouch
        guard raw != nil || TouchCalibration.hasShifts else { return hit }
        return TouchPrior.resolve(point: point, hit: hit, keys: layout.keys, raw: raw, doublePinyin: model?.touchDoublePinyin)
    }

    /// 打出一个键：字母键记下落点（之后没被删掉才算进手指习惯），删除键撤掉上一个，别的键确认前面的都没打错。
    /// 落点同时记进 TouchTrail，纠错按它判断是不是按到了邻键。
    private func noteFired(_ key: KeySpec, at point: CGPoint) {
        guard model?.inParts != true else { return }
        if let entry = TouchPrior.trailEntry(for: key, at: point) {
            TouchTrail.record(entry.0, entry.1)
        } else {
            switch key.kind {
            case .delete: TouchTrail.dropLast()
            case .shift, .layer, .globe, .padMiddle, .swapNineSide: break
            default: TouchTrail.clear()
            }
        }
        switch key.kind {
        case .delete: TouchCalibration.undo()
        case .shift, .layer, .globe, .padMiddle, .swapNineSide: break
        default:
            if let name = TouchPrior.calibrationKey(for: key) {
                TouchCalibration.observe(key: name,
                                         dx: Double((point.x - key.frame.midX) / key.frame.width),
                                         dy: Double((point.y - key.frame.midY) / key.frame.height))
            } else {
                TouchCalibration.confirm()
            }
        }
    }

    private func distance(_ rect: CGRect, _ p: CGPoint) -> CGFloat {
        let dx = max(rect.minX - p.x, 0, p.x - rect.maxX)
        let dy = max(rect.minY - p.y, 0, p.y - rect.maxY)
        return dx * dx + dy * dy
    }

    // MARK: - 触摸

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard let model else { return }
        for touch in touches {
            // 另一根手指不能沿用前一触点的拆字权限。
            for other in tracking.values { other.entry = nil }
            // 另一根手指按下：之前还没松开的字符键先上屏，快速连打不丢字。先打出来，下面判定新键时就算上它。
            for (_, other) in tracking where !other.fired && other.key.kind.typesCharacter {
                other.fired = true
                model.keyEventTime = touch.timestamp
                fire(other)
                model.keyReleased(other.key.id)
            }
            guard let key = key(at: touch.location(in: self)) else { continue }
            let state = Tracking(key: key)
            state.partsEpoch = model.partsEpoch
            state.dedicated = model.inParts
            if tracking.isEmpty, model.partsAction(key.kind), key.frame.contains(touch.location(in: self)) {
                state.entry = key.kind
                state.document = model.partsDocument
            }
            state.start = touch.location(in: self)
            tracking[touch] = state
            model.keyPressed(key)

            switch key.kind {
            case .globe:
                model.invalidateParts()
                state.partsEpoch = model.partsEpoch
                model.controller?.handleInputModeList(from: self, with: event ?? UIEvent())
                state.fired = true
            case .shift:
                // 系统键盘按下就切换，方便接着滑到别的键上。
                model.perform(key.kind)
                state.fired = true
            case .layer:
                model.perform(key.kind)
                state.partsEpoch = model.partsEpoch
                state.fired = true
                // 切页后新页面上同名的键不在原处（九宫格从数字符号页按「拼音」回来，左上角的「123」也叫 layer）：
                // 手指底下已经不是它了，不再画按下，免得那个键亮一下。
                let next = KeyLayout.cachedBuild(model.layoutState, size: bounds.size)
                if next.keys.first(where: { $0.id == key.id })?.frame != key.frame { model.keyReleased(key.id) }
            case .delete:
                if !state.dedicated { TouchCalibration.undo() }
                model.perform(.delete)
                state.fired = true
                startRepeating(state)
            case .space:
                if state.dedicated { break }
                // 接近系统键盘：按住 0.35 秒变成触控板（原来 0.45 秒，用起来总觉得慢半拍）。
                state.timer = Timer.scheduledTimer(withTimeInterval: Self.trackpadDelay, repeats: false) { [weak self, weak state] _ in
                    Task { @MainActor in
                        guard let self, let state, !state.fired, self.model?.isComposing == false, self.model?.partsEpoch == state.partsEpoch else { return }
                        state.trackpad = TrackpadCursor(x: touch.location(in: self).x, time: touch.timestamp)
                        state.fired = true
                        self.model?.setTrackpad(true)
                    }
                }
            case .toggleChinese:
                // 长按「中/英」弹出拼音布局菜单（P11）；短按照常切中英。
                state.timer = Timer.scheduledTimer(withTimeInterval: 0.4, repeats: false) { [weak self, weak state] _ in
                    Task { @MainActor in
                        guard let self, let state, !state.fired,
                              self.tracking.values.contains(where: { $0 === state }) else { return }
                        self.model?.showLayoutMenu(for: state.key, containerWidth: self.bounds.width)
                        state.alternates = true
                        state.fired = true
                    }
                }
            case .returnKey:
                guard !state.dedicated, model.enterAI.map({ !$0.running && !$0.empty }) == true else { break }
                state.timer = Timer.scheduledTimer(withTimeInterval: Self.enterCrossDelay, repeats: false) { [weak self, weak state] _ in
                    Task { @MainActor in
                        guard let self, let state, !state.fired,
                              self.tracking.values.contains(where: { $0 === state }),
                              self.model?.showEnterCross(for: state.key, containerWidth: self.bounds.width,
                                                         origin: state.start) == true else { return }
                        state.enterCross = true
                        state.fired = true
                    }
                }
            default:
                if key.kind.typesCharacter { scheduleAlternates(state) }
            }
        }
    }

    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard let model else { return }
        for touch in touches {
            guard let state = tracking[touch], state.partsEpoch == model.partsEpoch else { continue }
            let point = touch.location(in: self)
            if state.alternates {
                model.moveAlternates(to: point)
                continue
            }
            if state.enterCross {
                model.moveEnterCross(to: point)
                continue
            }
            if !state.fired, !state.dedicated, state.key.kind == .returnKey,
               hypot(point.x - state.start.x, point.y - state.start.y) > Self.enterCrossDistance,
               model.showEnterCross(for: state.key, containerWidth: bounds.width, origin: state.start) {
                state.timer?.invalidate()
                state.enterCross = true
                state.fired = true
                model.moveEnterCross(to: point)
                continue
            }
            // iPad 11 寸字母键（PK1）：往下拉过一小段，灰色小字换到正中，松手打它；推回去还是原来的字。
            // 往下拉的时候不换到下面一排的键上。
            if !state.fired, state.key.flick != nil {
                let dy = point.y - state.start.y
                let dx = abs(point.x - state.start.x)
                let down = dy > max(Self.padFlickMinDistance, state.key.cap.height * Self.padFlickRatio) && dy > dx
                if down != state.flickDown {
                    state.flickDown = down
                    if down { state.timer?.invalidate() }
                    model.setFlicked(state.key.id, down)
                }
                if down || (dy > 0 && dy >= dx) { continue }
            }
            // 九宫格和原生一样：按住直接往上下左右划，不用等长按，十字马上出来并选中那个方向。
            if !state.fired, state.key.kind.flicks(composing: model.isComposing),
               hypot(point.x - state.start.x, point.y - state.start.y)
                > max(Self.flickMinDistance, state.key.frame.width * Self.flickWidthRatio),
               model.showAlternates(for: state.key, containerWidth: bounds.width, origin: state.start,
                                    allowParts: state.permitsParts(model)) {
                state.timer?.invalidate()
                state.alternates = true
                state.fired = true
                model.moveAlternates(to: point)
                continue
            }
            if state.key.kind == .globe {
                model.controller?.handleInputModeList(from: self, with: event ?? UIEvent())
                continue
            }
            // 光标移动：慢慢划每 10pt 一个字，好对准；划得快每个字只要 4pt，长距离不用来回搓（见 TrackpadCursor）。
            if let steps = state.trackpad?.move(to: point.x, at: touch.timestamp) {
                if steps != 0 { model.queueCursorMove(steps) }
                continue
            }
            // 换页键（123、#@¥）按下就换了页，新页面上手指底下可能正好是个符号：九宫格 #@¥ 的位置在数字符号页上
            // 压着「-」「/」。手指还在原来那颗键的范围里，只是点的时候手指轻微一动，不算滑过去；
            // 不然点一下 #@¥ 就打出「/」又跳回九宫格（第 62 条）。滑出这颗键才算从换页键滑到符号上。
            let isLayerSlide: Bool = {
                if case .layer = state.key.kind { return !state.key.frame.contains(point) }
                return state.slidFromLayer
            }()
            if state.entry == .nine("8"), point.y > state.start.y,
               point.y - state.start.y > abs(point.x - state.start.x) { continue }
            guard (state.key.kind.typesCharacter && !state.fired) || isLayerSlide,
                  let next = key(at: point), next.id != state.key.id, next.kind.typesCharacter else { continue }
            // 手指滑到别的字符键上：气泡跟着换，松手时打出最后停留的那个。
            model.keyReleased(state.key.id)
            model.keyPressed(next, feedback: false)
            if isLayerSlide {
                state.slidFromLayer = true
                state.fired = false
            }
            state.entry = nil
            state.key = next
            state.start = point
            state.timer?.invalidate()
            scheduleAlternates(state)
        }
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard let model else { return }
        for touch in touches {
            guard let state = tracking.removeValue(forKey: touch) else { continue }
            state.timer?.invalidate()
            guard state.partsEpoch == model.partsEpoch else {
                if state.trackpad != nil { model.setTrackpad(false) }
                if state.alternates { model.cross = nil; model.alternates = nil; model.layoutMenu = nil }
                model.keyReleased(state.key.id)
                continue
            }
            if state.key.kind == .globe {
                model.controller?.handleInputModeList(from: self, with: event ?? UIEvent())
            } else if state.alternates {
                if model.cross?.options[.down] == "拆" { model.moveAlternates(to: touch.location(in: self)) }
                if state.entry == .letter("u"), let row = model.alternates,
                   row.options.last == "拆", row.selected == row.options.count - 1 {
                    model.moveAlternates(to: touch.location(in: self))
                }
                model.commitAlternate(allowParts: state.permitsParts(model))
            } else if state.enterCross {
                model.commitEnterCross()
            } else if state.trackpad != nil {
                model.setTrackpad(false)
            } else if !state.fired {
                model.keyEventTime = touch.timestamp
                fire(state)
                // 从 123 滑过来打的符号，打完回到字母。
                if state.slidFromLayer { model.switchLayer(.letters) }
            }
            model.keyReleased(state.key.id)
        }
    }

    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard let model else { return }
        for touch in touches {
            guard let state = tracking.removeValue(forKey: touch) else { continue }
            state.timer?.invalidate()
            if state.trackpad != nil { model.setTrackpad(false) }
            if state.alternates {
                model.alternates = nil
                model.cross = nil
                model.layoutMenu = nil
            }
            if state.enterCross { model.enterCross = nil }
            model.keyReleased(state.key.id)
        }
    }

    /// 松手（或另一根手指按下）时打出这个键：往下滑过了的打灰色小字，当一个标点算（不记进手指习惯）。
    private func fire(_ state: Tracking) {
        guard let model, state.partsEpoch == model.partsEpoch else { return }
        if state.flickDown, let flick = state.key.flick {
            let symbol = KeySpec(id: state.key.id, kind: .padSymbol(flick, shifted: flick), frame: state.key.frame)
            noteFired(symbol, at: state.start)
            model.perform(symbol.kind)
        } else {
            noteFired(state.key, at: state.start)
            model.perform(state.key.kind)
        }
    }

    /// 字符键按住 0.4 秒弹出备选。下滑已生效时，即使计时回调已排队也不再开浮条。
    private func scheduleAlternates(_ state: Tracking) {
        state.timer = Timer.scheduledTimer(withTimeInterval: 0.4, repeats: false) { [weak self, weak state] _ in
            Task { @MainActor in
                guard let self, let state, !state.fired, !state.flickDown,
                      let touch = self.tracking.first(where: { $0.value === state })?.key else { return }
                // 按住到弹出前手指也可能挪动。下滑小字从浮条出现那一刻的触点开始选。
                let origin = state.key.flick == nil ? state.start : touch.location(in: self)
                guard let model = self.model, state.partsEpoch == model.partsEpoch,
                      model.showAlternates(for: state.key, containerWidth: self.bounds.width,
                                           origin: origin, held: true, allowParts: state.permitsParts(model)) else { return }
                state.alternates = true
                state.fired = true
            }
        }
    }

    /// 删除键：按住 0.45 秒后开始连删，越删越快。
    private func startRepeating(_ state: Tracking) {
        state.timer = Timer.scheduledTimer(withTimeInterval: 0.45, repeats: false) { [weak self, weak state] _ in
            Task { @MainActor in
                guard let self, let state else { return }
                self.repeatDelete(state)
            }
        }
    }

    private func repeatDelete(_ state: Tracking) {
        guard tracking.values.contains(where: { $0 === state }), state.partsEpoch == model?.partsEpoch else { return }
        if state.dedicated {
            guard model?.inParts == true, model?.parts?.raw.isEmpty == false else { return }
        } else {
            TouchCalibration.undo()
        }
        model?.perform(.delete)
        state.repeats += 1
        let interval = state.repeats > 20 ? 0.04 : (state.repeats > 8 ? 0.07 : 0.1)
        state.timer = Timer.scheduledTimer(withTimeInterval: interval, repeats: false) { [weak self, weak state] _ in
            Task { @MainActor in
                guard let self, let state else { return }
                self.repeatDelete(state)
            }
        }
    }
}

struct KeyTouchLayer: UIViewRepresentable {
    var model: KeyboardModel
    var layout: KeyLayoutResult

    func makeUIView(context: Context) -> KeyTouchView {
        let view = KeyTouchView(frame: .zero)
        view.model = model
        view.layout = layout
        return view
    }

    func updateUIView(_ view: KeyTouchView, context: Context) {
        view.model = model
        view.layout = layout
    }
}
