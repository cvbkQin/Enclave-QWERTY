import StoreKit
import SwiftUI

/// 一次买断和 14 天试用：StoreKit 2 读商品、购买、恢复，结果写进 App Group 给键盘用。
/// 试用是 0 元的非消耗型商品（审核指南 3.1.1，05 上架风险报告高 2）：点「开始 14 天免费试用」才开始，试用开始日取它的购买日，
/// 记录在 App Store，删了重装、换手机都不会重来。
@MainActor
final class UnlockStore: ObservableObject {
    static let shared = UnlockStore()

    @Published private(set) var access = AIAccess.current
    @Published private(set) var product: Product?
    @Published private(set) var trialProduct: Product?
    @Published private(set) var purchasing = false
    /// 供功能标记判断本次运行的渠道。只复用下方已验证的环境，不从上次安装的缓存推断。
    @Published private(set) var verifiedProduction = false
    /// 购买或恢复之后给用户的一句话；用户在系统弹窗里取消时不提示。
    @Published var message: Message? {
        didSet { messageProduct = nil }
    }
    /// 报错提示是哪个商品的（买断、试用）：后来到的交易只收掉同一个商品的提示，试用的交易不收买断的报错（0.99 审查清单 22）。
    /// nil：恢复购买这种不分商品的，哪个交易到了都收。设 message 时清掉，购买、试用报错后再记上。
    private var messageProduct: String?
    /// 这次买断、试用开始以后，Transaction.updates 收到的交易（商品 id）：reply() 等本机记录的时候交易到了，
    /// updates 那边先收了提示，reply 回来别再把「还没确认购买结果」设上去（0.99 审查清单 22）。
    private var arrived: Set<String> = []

    enum Message: Identifiable, Equatable {
        /// unavailable：连上了 App Store，但没给这个商品（App Store Connect 里没配好，开发版、沙盒里常见）。
        /// 买成功、试用开始了都不提示：Apple 自己会弹「已完成」，解锁页原地变成新状态（DESIGN.md，R5 ②）。unlocked 只给「恢复购买」用。
        /// offline 只用在确定没扣款的时候；买断时付完款才断网用 unconfirmed（bug #55）。
        case unlocked, pending, notFound, offline, unconfirmed, unavailable, failed(String)
        var id: String { "\(self)" }
    }

    private var updates: Task<Void, Never>?

    private init() {
        updates = Task { [weak self] in
            for await result in Transaction.updates {
                if case .verified(let transaction) = result {
                    if transaction.revocationDate == nil { self?.arrived.insert(transaction.productID) }
                    await transaction.finish()
                    await self?.refresh()
                    // bug #55：付完款断网时先报了错，交易后来才到。解锁页已经原地变成新状态，还开着的报错收掉。
                    if transaction.revocationDate == nil { self?.dismissPurchaseError(product: transaction.productID) }
                }
            }
        }
        AIAccess.applyDevDefault()
        #if DEBUG
        let args = ProcessInfo.processInfo.arguments
        // 启动参数只在截图时给；不给时保留解锁页「测试」块里选的状态。
        if let i = args.firstIndex(of: "-aiAccess"), args.indices.contains(i + 1) {
            AIAccess.setDebug(args[i + 1])
        }
        #endif
    }

    /// 设置里改了测试用的购买状态：马上更新解锁页和设置卡片。
    func reloadAccess() {
        access = AIAccess.current
    }

    /// 价格用 StoreKit 给的本地化价格；还没拿到时显示美元档位。
    /// StoreKit 给的本地价格（中国区 ¥18）；商品还没加载出来时为 nil，按钮只写「解锁」，不写死美元价。
    var displayPrice: String? { product?.displayPrice }

    /// 解锁页的买断按钮：「US$2.99 一次买断」，没拿到价格时只写「一次买断」。
    var buyTitle: String {
        guard let price = displayPrice else { return L("一次买断", "Buy once", "買い切りで購入") }
        return L("\(price) 一次买断", "Buy once for \(price)", "\(price) で買い切り")
    }

    /// 「¥18 解锁」，没拿到价格时只写「解锁」。
    var unlockTitle: String {
        guard let price = displayPrice else { return L("解锁", "Unlock", "購入") }
        return L("\(price) 解锁", "Unlock \(price)", "\(price) で購入")
    }

    /// App 启动和回到前台时调用：读试用开始了没有、买过没有，更新键盘能看到的记录。
    func refresh() async {
        if case .verified(let app) = try? await AppTransaction.shared {
            verifiedProduction = app.environment == .production && app.bundleID == Bundle.main.bundleIdentifier
            AIAccess.recordStoreEnvironment(app.environment.rawValue)
            #if !DEBUG
            // 沙盒（TestFlight、App 审核）也按 App Store 的记录走，不再自动算已解锁：审核要能看到试用和购买流程，
            // 测试的人在沙盒里买是免费的。以前版本自动解锁时写下的状态清掉。
            if app.environment == .production ? AIAccess.debugValue != nil : AIAccess.debugValue == AIAccess.testFlightUnlock {
                AIAccess.setDebug(nil)
            }
            #endif
        }
        var purchased: Date?
        if case .verified(let transaction)? = await Transaction.currentEntitlement(for: AIAccess.productID),
           transaction.revocationDate == nil {
            purchased = transaction.purchaseDate
        }
        AIAccess.recordPurchase(unlocked: purchased != nil, date: purchased)
        // 试用商品：有记录就从它的购买日算；退款了当没领过。
        var trialStart: Date?
        if case .verified(let transaction)? = await Transaction.currentEntitlement(for: AIAccess.trialProductID),
           transaction.revocationDate == nil {
            trialStart = transaction.purchaseDate
        }
        AIAccess.recordTrial(start: trialStart)
        access = AIAccess.current
        if product == nil || trialProduct == nil {
            let products = (try? await Product.products(for: [AIAccess.productID, AIAccess.trialProductID])) ?? []
            if product == nil { product = products.first { $0.id == AIAccess.productID } }
            if trialProduct == nil { trialProduct = products.first { $0.id == AIAccess.trialProductID } }
        }
    }

    /// 「开始 14 天免费试用」：买 0 元的试用商品。系统会弹购买确认（价格 0）。
    func startTrial() async {
        guard !purchasing else { return }
        purchasing = true
        defer { purchasing = false }
        arrived.remove(AIAccess.trialProductID)
        do {
            if trialProduct == nil {
                trialProduct = try await Product.products(for: [AIAccess.trialProductID]).first
            }
            guard let trialProduct else {
                message = .unavailable
                return
            }
            switch try await trialProduct.purchase() {
            case .success(.verified(let transaction)):
                await transaction.finish()
                await refresh()
            case .success(.unverified(_, let error)):
                showError(.failed(Self.unverifiedText(error)), product: AIAccess.trialProductID)
            case .pending:
                message = .pending
            case .userCancelled:
                break
            @unknown default:
                break
            }
        } catch {
            // 试用是 0 元，怎么都没扣款；但试用可能已经开始了，先看记录（bug #55）。
            await reply(to: error, product: AIAccess.trialProductID, mayHaveCharged: false)
        }
    }

    func buy() async {
        guard !purchasing else { return }
        purchasing = true
        defer { purchasing = false }
        arrived.remove(AIAccess.productID)
        let product: Product
        do {
            if self.product == nil { self.product = try await Product.products(for: [AIAccess.productID]).first }
            // 没抛错但列表是空的：网是通的，App Store 没给这个商品，不能说成连不上。
            guard let loaded = self.product else {
                message = .unavailable
                return
            }
            product = loaded
        } catch {
            // 读商品就失败了，还没弹购买确认：确实没扣款。
            showError(Self.isOffline(error) ? .offline : .failed(Self.purchaseFailedText(error)), product: AIAccess.productID)
            return
        }
        do {
            switch try await product.purchase() {
            case .success(.verified(let transaction)):
                await transaction.finish()
                await refresh()
            case .success(.unverified(_, let error)):
                showError(.failed(Self.unverifiedText(error)), product: AIAccess.productID)
            case .pending:
                message = .pending
            case .userCancelled:
                break
            @unknown default:
                break
            }
        } catch {
            // bug #55：在 Apple 的购买确认里付完款后网断了，purchase() 报连不上，钱其实已经付了。
            await reply(to: error, product: AIAccess.productID, mayHaveCharged: true)
        }
    }

    /// 买断、试用的 purchase() 报错后：App Store 里已经有记录就当成功（更新解锁页，不提示）；
    /// 没有时按能不能确定没扣款给提示（bug #55）。
    /// 等本机记录（owns）的时候交易到了：updates 那边已经更新了解锁页、收过提示，也当成已经有记录（0.99 审查清单 22）。
    private func reply(to error: Error, product id: String, mayHaveCharged: Bool) async {
        let owned = await Self.owns(id)
        if owned { await refresh() }
        switch AIAccess.purchaseErrorReply(offline: Self.isOffline(error), mayHaveCharged: mayHaveCharged,
                                           owned: owned || arrived.contains(id)) {
        case .owned: break
        case .offline: showError(.offline, product: id)
        case .unconfirmed: showError(.unconfirmed, product: id)
        case .failed: showError(.failed(Self.purchaseFailedText(error)), product: id)
        }
    }

    /// 购买、试用报错：记下是哪个商品的，后来到的交易只收同一个商品的。
    private func showError(_ error: Message, product id: String) {
        message = error
        messageProduct = id
    }

    /// 本机 StoreKit 已经有这个商品的有效记录（没退款）。只读本机记录，断网时也不会等。
    private static func owns(_ id: String) async -> Bool {
        guard case .verified(let transaction)? = await Transaction.currentEntitlement(for: id) else { return false }
        return transaction.revocationDate == nil
    }

    /// 交易后来才到时调用：购买、试用、恢复报的错已经过时了，收掉；其他提示（等家长批准等）不动。
    /// 别的商品的报错不收：试用开始了，买断「还没确认购买结果」照旧留着（0.99 审查清单 22）。
    private func dismissPurchaseError(product id: String) {
        guard messageProduct == nil || messageProduct == id else { return }
        switch message {
        case .offline, .unconfirmed, .failed: message = nil
        default: break
        }
    }

    func restore() async {
        guard !purchasing else { return }
        purchasing = true
        defer { purchasing = false }
        do {
            try await StoreKit.AppStore.sync()
            await refresh()
            if case .unlocked = access { message = .unlocked } else { message = .notFound }
        } catch StoreKitError.userCancelled {
            // 系统登录弹窗里取消：什么都不提示。
        } catch {
            message = Self.isOffline(error) ? .offline : .failed(L("没能恢复购买（错误 \(errorCode(error))）。稍后再试。",
                                                                 "Couldn't restore purchases (error \(errorCode(error))). Try again later.",
                                                                 "購入を復元できませんでした（エラー \(errorCode(error))）。後でもう一度お試しください。"))
        }
    }

    /// 失败说明按 App 语言写，带错误码；不用系统给的说明（跟系统语言，会和 App 语言混在一起）。
    private static func purchaseFailedText(_ error: Error) -> String {
        let code = errorCode(error)
        return L("稍后再试一次（错误 \(code)）。", "Try again later (error \(code)).",
                 "後でもう一度お試しください（エラー \(code)）。")
    }

    private static func unverifiedText(_ error: Error) -> String {
        let code = errorCode(error)
        return L("App Store 没能验证这次购买（错误 \(code)）。稍后点「恢复购买」再试。",
                 "The App Store couldn't verify this purchase (error \(code)). Tap Restore later.",
                 "App Store でこの購入を確認できませんでした（エラー \(code)）。後で「購入を復元」をお試しください。")
    }

    private static func isOffline(_ error: Error) -> Bool {
        if case StoreKitError.networkError = error { return true }
        return (error as NSError).domain == NSURLErrorDomain
    }
}
