import SwiftUI
import UIKit

// iPad 适配（PA1–PA4，11-22）：横向 regular（全屏、半屏）时六个标签，提示词、历史、设置左右两栏，
// 首页、接口、键盘标签宽屏排法；窗口窄到 iPhone 那么宽（分屏 1/3、台前调度小窗口）时一切照 iPhone。

/// 这台设备叫什么：「只存在这台 iPad 上」（PA2 ④）。
enum DeviceName {
    static var current: String { UIDevice.current.userInterfaceIdiom == .pad ? "iPad" : "iPhone" }
}

/// 右栏（两栏的右边、一列的宽屏页）内容最宽 640，居中（PA1–PA4）；解锁页 560。
enum PadWidth {
    static let content: CGFloat = 640
    static let unlock: CGFloat = 560
    /// 一长串设置排成两列要的最小宽度：11 寸横屏的内容区约 1180，竖屏 820 时一列。
    static let twoColumns: CGFloat = 960
    /// 两栏左边那一栏（PA4 ⑧：11 寸竖屏 330；PA2 横屏约 400）：跟着窗口宽，330～420。
    static func sidebar(_ windowWidth: CGFloat) -> CGFloat {
        min(max((windowWidth * 0.34).rounded(), 330), 420)
    }
}

extension View {
    /// 量自己的宽度（两栏的左栏跟着窗口宽）。
    func readWidth(_ width: Binding<CGFloat>) -> some View {
        background(GeometryReader { geo in
            Color.clear
                .onAppear { width.wrappedValue = geo.size.width }
                .onChange(of: geo.size.width) { width.wrappedValue = $0 }
        })
    }
}

private struct PadSplitKey: EnvironmentKey {
    static let defaultValue = false
}

private struct SelectedPromptKey: EnvironmentKey {
    static let defaultValue: UUID? = nil
}

extension EnvironmentValues {
    /// 这一页在 iPad 两栏里（左边列表、右边内容）：列表点一行换右边，不往里推一页。
    var padSplit: Bool {
        get { self[PadSplitKey.self] }
        set { self[PadSplitKey.self] = newValue }
    }

    /// 提示词两栏（PA2 ③）：右边正在编辑的那条，左边这一行紫底白字。
    var selectedPromptID: UUID? {
        get { self[SelectedPromptKey.self] }
        set { self[SelectedPromptKey.self] = newValue }
    }
}

extension View {
    /// 宽屏时内容最宽 maxWidth、居中，两边露出分组页的底色。窄屏（iPhone）不变。
    @ViewBuilder
    func padReadable(_ enabled: Bool = true, maxWidth: CGFloat = PadWidth.content) -> some View {
        if enabled {
            self.frame(maxWidth: maxWidth)
                .frame(maxWidth: .infinity)
                .background(Color(.systemGroupedBackground).ignoresSafeArea())
        } else {
            self
        }
    }

    /// 和 padReadable 一样，但宽窄切换时视图结构不变（不用 if / else），里面页面的 @State 留着：
    /// 窄屏时最宽不限、底色透明，和不加一样（0.99 复审 R3）。
    func padReadableKeepingState(_ enabled: Bool, maxWidth: CGFloat = PadWidth.content) -> some View {
        self.frame(maxWidth: enabled ? maxWidth : .infinity)
            .frame(maxWidth: .infinity)
            .background(Color(.systemGroupedBackground).opacity(enabled ? 1 : 0).ignoresSafeArea())
    }

    /// iPadOS 18 起标签栏照系统 iPad 的样子（sidebarAdaptable）：标签在顶上居中，左上角按钮可以换成侧边栏（PA1 ③）。
    @ViewBuilder
    func padTabStyle() -> some View {
        if #available(iOS 18.0, *) {
            // 默认标签在顶上（PA1 ③）：iPadOS 27 横屏默认是侧边栏，侧边栏 + 列表 + 详情三栏太挤，接口、键盘页也排不成两列。
            self.tabViewStyle(.sidebarAdaptable)
                .defaultAdaptableTabBarPlacement(.tabBar)
        } else {
            self
        }
    }
}

/// 一长串设置排成两列（PA1 ② 接口、PA3 ⑥ 键盘）：宽屏且够宽时左右两个分组列表，各自滚动；
/// 宽屏但不够宽（竖屏）时一列、最宽 640 居中；iPhone 照旧一列。
struct PadColumns<Left: View, Right: View>: View {
    @EnvironmentObject private var router: AppRouter
    @ViewBuilder var left: Left
    @ViewBuilder var right: Right

    var body: some View {
        if router.wideLayout {
            GeometryReader { geo in
                if geo.size.width >= PadWidth.twoColumns {
                    HStack(alignment: .top, spacing: 0) {
                        Form { left }
                        Form { right }
                    }
                } else {
                    Form {
                        left
                        right
                    }
                    .padReadable()
                }
            }
        } else {
            Form {
                left
                right
            }
        }
    }
}

/// 两栏右边还没选东西时的空白页。
struct SplitPlaceholder: View {
    let systemImage: String
    let text: String

    var body: some View {
        VStack(spacing: 10) {
            Image(systemName: systemImage)
                .font(.system(size: 34, weight: .regular))
                .foregroundStyle(.tertiary)
            Text(text)
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
        }
        .padding(24)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Color(.systemGroupedBackground).ignoresSafeArea())
    }
}

/// 一行几张卡按比例分宽（PA1 ①：AI 卡 2、接口卡 1），高度取最高的那张。
struct RatioRow: Layout {
    var ratios: [CGFloat]
    var spacing: CGFloat = 12

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = proposal.width ?? 600
        let widths = columnWidths(width, count: subviews.count)
        let height = zip(subviews, widths).map { $0.sizeThatFits(ProposedViewSize(width: $1, height: nil)).height }.max() ?? 0
        return CGSize(width: width, height: height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let widths = columnWidths(bounds.width, count: subviews.count)
        var x = bounds.minX
        for (subview, width) in zip(subviews, widths) {
            subview.place(at: CGPoint(x: x, y: bounds.minY), proposal: ProposedViewSize(width: width, height: bounds.height))
            x += width + spacing
        }
    }

    private func columnWidths(_ width: CGFloat, count: Int) -> [CGFloat] {
        let used = Array(ratios.prefix(count)) + Array(repeating: 1, count: max(count - ratios.count, 0))
        let total = used.reduce(0, +)
        let room = max(width - spacing * CGFloat(max(count - 1, 0)), 0)
        return used.map { total > 0 ? room * $0 / total : 0 }
    }
}

extension View {
    /// iPad 宽屏时首次打开的隐私说明、引导、功能演示改成居中的表单窗口（PA4 ⑦），iPhone 照旧整屏盖住。
    /// 不能下滑关掉（和整屏时一样，要点里面的按钮）。
    func padCover<Item: Identifiable, Content: View>(item: Binding<Item?>, wide: Bool, onDismiss: (() -> Void)? = nil,
                                                     @ViewBuilder content: @escaping (Item) -> Content) -> some View {
        modifier(PadCoverItem(item: item, wide: wide, onDismiss: onDismiss, cover: content))
    }

    func padCover<Content: View>(isPresented: Binding<Bool>, wide: Bool, onDismiss: (() -> Void)? = nil,
                                 @ViewBuilder content: @escaping () -> Content) -> some View {
        modifier(PadCoverFlag(isPresented: isPresented, wide: wide, onDismiss: onDismiss, cover: content))
    }
}

/// 表单窗口和整屏两个都挂上，只让其中一个弹：不用 if / else 换着挂。padCover 挂在整个 App（RootView）上，
/// 原来宽窄一换（分屏、台前调度改窗口宽度）整个 App 换了一棵视图，各页的 @State 全丢，编辑到一半的接口配置也丢了（0.99 复审 R3）。
/// 弹着的时候改窗口宽度也不换样子（shownWide 记的是弹出时的）；整屏弹着拉宽了，内容最宽 640 居中，不铺满（0.99 三审 N21，02 定）。
private struct PadCoverFlag<Cover: View>: ViewModifier {
    @Binding var isPresented: Bool
    let wide: Bool
    let onDismiss: (() -> Void)?
    let cover: () -> Cover
    @State private var shownWide: Bool?

    func body(content: Content) -> some View {
        let asSheet = shownWide ?? wide
        content
            .sheet(isPresented: Binding(get: { asSheet && isPresented }, set: { isPresented = $0 }), onDismiss: onDismiss) {
                cover().interactiveDismissDisabled()
            }
            .fullScreenCover(isPresented: Binding(get: { !asSheet && isPresented }, set: { isPresented = $0 }), onDismiss: onDismiss) {
                cover().padReadableKeepingState(wide)
            }
            .onAppear { if isPresented { shownWide = wide } }
            .onChange(of: isPresented) { shownWide = $0 ? wide : nil }
    }
}

private struct PadCoverItem<Item: Identifiable, Cover: View>: ViewModifier {
    @Binding var item: Item?
    let wide: Bool
    let onDismiss: (() -> Void)?
    let cover: (Item) -> Cover
    @State private var shownWide: Bool?

    func body(content: Content) -> some View {
        let asSheet = shownWide ?? wide
        content
            .sheet(item: Binding(get: { asSheet ? item : nil }, set: { item = $0 }), onDismiss: onDismiss) { item in
                cover(item).interactiveDismissDisabled()
            }
            .fullScreenCover(item: Binding(get: { asSheet ? nil : item }, set: { item = $0 }), onDismiss: onDismiss) { item in
                cover(item).padReadableKeepingState(wide)
            }
            .onAppear { if item != nil { shownWide = wide } }
            .onChange(of: item != nil) { shownWide = $0 ? wide : nil }
    }
}
