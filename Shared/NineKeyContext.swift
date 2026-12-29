import Foundation

/// 九键局部消歧。只分析当前数字串。片段需在本机引擎中独立成立，拼音和输入边界必须相符。
enum NineKeyContext {
    struct Menu {
        let spelling: String
        let words: [String]
    }

    struct Suggestion {
        let text: String
        let spelling: String
        let index: Int
    }

    private static let letters = Array("22233344455566677778889999".utf8)
    static func digits(_ pinyin: String) -> String {
        var result = [UInt8]()
        for c in pinyin.utf8 {
            if c == 32 || c == 39 { continue }
            guard (97...122).contains(c) else { return "" }
            result.append(letters[Int(c - 97)])
        }
        return String(decoding: result, as: UTF8.self)
    }

    private static let syllables = Set(PinyinTable.syllables)
    static func complete(_ menu: Menu, raw: String) -> Bool {
        let parts = menu.spelling.split { $0 == " " || $0 == "'" }
        return !raw.isEmpty && parts.count == menu.words.first?.count &&
            parts.allSatisfy { syllables.contains(String($0)) } && digits(menu.spelling) == raw
    }

    private struct Part {
        let word: String
        let reading: String
        var input: String { reading.replacingOccurrences(of: " ", with: "'") }

        init(_ word: String, _ reading: String) {
            self.word = word
            self.reading = reading
        }
    }

    // 词类搭配。读音只定位可能的分界，实际输出还要查当前词库。
    private enum Usage {
        case opinion, possession, organization, description, action, transaction
        case adjust, request, reply, heat, sleep, reset, restart, nutrition, chat, polite, send
    }

    private struct Span {
        let usage: Usage
        let head: Part
        let tail: Part
        let keys: String
        init(_ usage: Usage, _ head: Part, _ tail: Part) {
            self.usage = usage
            self.head = head
            self.tail = tail
            self.keys = digits(head.reading + tail.reading)
        }
    }

    // 只按局部搭配查找，不缓存用户句子。一个词可以与多个同类宾语组合。
    private static let spans: [UInt8: [Span]] = {
        var forms = [Span]()
        func add(_ usage: Usage, _ head: Part, _ tails: [Part]) {
            forms += tails.map { Span(usage, head, $0) }
        }
        add(.opinion, Part("同意", "tong yi"), [
            Part("前文", "qian wen"), Part("意见", "yi jian"), Part("建议", "jian yi"),
            Part("申请", "shen qing"), Part("方案", "fang an")
        ])
        add(.possession, Part("我家", "wo jia"), [
            Part("云盘", "yun pan"), Part("电脑", "dian nao"), Part("电视", "dian shi"),
            Part("网络", "wang luo")
        ])
        for owner in [Part("自己", "zi ji"), Part("家里", "jia li")] {
            add(.organization, owner, [Part("公司", "gong si"), Part("工厂", "gong chang")])
        }
        add(.description, Part("好的", "hao de"), [
            Part("软件", "ruan jian"), Part("产品", "chan pin"), Part("工具", "gong ju"),
            Part("办法", "ban fa")
        ])
        add(.action, Part("开个", "kai ge"), [Part("香槟", "xiang bin"), Part("会议", "hui yi")])
        add(.action, Part("打包", "da bao"), [Part("化妆品", "hua zhuang pin"), Part("文件", "wen jian"), Part("行李", "xing li")])
        add(.action, Part("请到", "qing dao"), [Part("银行", "yin hang"), Part("医院", "yi yuan"), Part("前台", "qian tai")])
        add(.action, Part("买", "mai"), [Part("螺丝", "luo si"), Part("配件", "pei jian")])
        add(.transaction, Part("拆", "chai"), [Part("卡", "ka"), Part("包裹", "bao guo")])
        add(.polite, Part("请", "qing"), [Part("等", "deng"), Part("帮", "bang"), Part("看", "kan")])
        for action in [Part("发个", "fa ge"), Part("发了", "fa le"), Part("分享", "fen xiang")] {
            add(.send, action, [Part("定位", "ding wei"), Part("位置", "wei zhi"), Part("地址", "di zhi"), Part("链接", "lian jie")])
        }
        add(.adjust, Part("先", "xian"), [Part("调整", "tiao zheng")])
        add(.request, Part("麻烦", "ma fan"), [Part("确认", "que ren"), Part("核对", "he dui"), Part("检查", "jian cha")])
        add(.reply, Part("稍后", "shao hou"), [Part("回复", "hui fu"), Part("联系", "lian xi"), Part("处理", "chu li")])
        add(.heat, Part("打", "da"), [Part("空调", "kong tiao")])
        add(.sleep, Part("不敢", "bu gan"), [Part("睡觉", "shui jiao"), Part("出门", "chu men"), Part("说话", "shuo hua")])
        add(.reset, Part("重置", "chong zhi"), [
            Part("密码", "mi ma"), Part("设置", "she zhi"), Part("系统", "xi tong"),
            Part("网络", "wang luo"), Part("路由器", "lu you qi"), Part("设备", "she bei"),
            Part("手机", "shou ji"), Part("账号", "zhang hao")
        ])
        add(.restart, Part("重新", "chong xin"), [
            Part("提交", "ti jiao"), Part("发送", "fa song"), Part("安装", "an zhuang"),
            Part("登录", "deng lu"), Part("启动", "qi dong"), Part("计算", "ji suan"),
            Part("设置", "she zhi"), Part("连接", "lian jie"), Part("输入", "shu ru")
        ])
        add(.nutrition, Part("补充", "bu chong"), [Part("锌", "xin"), Part("钙", "gai"), Part("铁", "tie")])
        add(.chat, Part("再", "zai"), [Part("聊", "liao")])
        return Dictionary(grouping: forms.sorted { $0.keys.count > $1.keys.count }) { $0.keys.utf8.first! }
    }()

    private enum Preference {
        case ordinary, named, alternative, modifier(Part), none

        var decisive: Bool {
            switch self {
            case .ordinary, .named, .modifier: return true
            case .alternative, .none: return false
            }
        }
    }

    private static func preference(_ usage: Usage, left: String, right: String) -> Preference {
        func before(_ cues: String...) -> Bool { cues.contains(where: left.hasSuffix) }
        func after(_ cues: String...) -> Bool { cues.contains(where: right.hasPrefix) }
        let bare = left.isEmpty && right.isEmpty
        switch usage {
        case .opinion, .possession, .organization, .description, .action, .transaction:
            let property = right.hasPrefix("的") ? String(right.dropFirst()) : right
            if before("安装", "使用", "启动", "打开", "体验", "更新", "下载", "登录", "开通", "运行", "试试", "访问", "购买", "一瓶", "法国", "买", "用")
                || ["官网", "品牌", "有限公司", "集团", "地址", "会员", "价格", "礼盒", "多少钱", "网点", "车型", "轿车", "汽车", "手表", "招聘", "导航", "模型", "功能", "插件", "版本", "账号"].contains(where: property.hasPrefix) {
                return .named
            }
            if bare { return .alternative }
            switch usage {
            case .opinion:
                if before("我", "他", "她", "你", "们", "都", "也", "不", "很", "完全", "基本", "同样", "是否", "表示", "非常", "可以", "并", "大家", "赞成", "认同")
                    || after("的", "里", "中", "所") { return .ordinary }
            case .possession:
                if before("到", "是", "看", "在", "把", "存入", "看看", "用的", "帮", "给") || after("快", "满", "坏", "没", "有", "的", "空间", "不够") { return .ordinary }
            case .organization:
                if before("在", "到", "去", "回", "是", "我", "把", "给", "介绍") || after("的", "里", "有", "上班", "工作") { return .ordinary }
            case .description:
                if before("个", "款", "些", "有", "推荐", "更", "最", "很", "比较", "非常") || after("推荐", "吗", "呢") { return .ordinary }
            case .action:
                if before("帮我", "要", "想", "准备", "来", "去", "我们", "今天", "明天", "今晚", "正在", "一起", "可以", "记得", "先", "请", "需要")
                    || after("庆祝", "吧", "吗", "办理", "取钱", "存钱", "一下") { return .ordinary }
            case .transaction:
                if before("想", "要", "帮忙", "帮我", "怎么", "可以", "不要", "能", "需要", "请", "先", "自己") || after("视频", "教程", "吗", "方法") { return .ordinary }
            default: break
            }
            return .none
        case .polite:
            return after("我", "他", "她", "您", "一下", "一会", "几分钟", "片刻") ? .ordinary : .none
        case .send:
            if before("帮我") { return .alternative }
            return before("给我", "给你", "请", "麻烦", "记得", "方便", "他", "我", "她", "哥", "姐", "已", "先", "再") ||
                after("给", "吧", "吗", "过来") ? .ordinary : .none
        case .adjust:
            if before("做", "做个", "做了", "一点", "个", "进行", "点", "作了") { return .modifier(Part("小", "xiao")) }
            return after("一下", "时间", "位置", "好", "再", "参数", "大小") || before("请", "要", "需要", "可以", "你") ? .ordinary : .none
        case .request:
            if after("邮件", "函", "书", "单", "码", "了吗") || before("能", "已经", "还没", "收到") { return .none }
            return after("时间", "订单", "地址", "日期", "行程", "金额", "数量", "信息") || before("请", "再", "还得") ? .ordinary : .alternative
        case .reply:
            if after("不同", "不", "一样", "一致") || before("比较", "对比", "核对", "检查") {
                return .modifier(Part("前后", "qian hou"))
            }
            return before("会", "请", "我", "再", "麻烦", "可以", "时", "点", "等") ? .ordinary : .alternative
        case .heat:
            if before("台", "买", "买了", "买的", "装", "装了", "装的", "换", "个", "用的", "里的") ||
                (before("需要") && ["厅", "室", "房", "间"].contains(where: left.contains)) {
                return .modifier(Part("大", "da"))
            }
            return before("热", "热了", "热得", "想", "记得", "帮我", "要", "准备") ? .ordinary : .alternative
        case .sleep:
            if before("热", "吵", "困", "疼", "疼得", "太冷") { return .none }
            return before("害怕", "吓得", "怕", "担心") ? .ordinary : .alternative
        case .chat:
            return before("回头", "有空", "一会", "以后", "改天") ? .alternative : .none
        case .reset, .restart:
            return before("不", "要", "先", "请", "再", "需要", "可以", "别", "想", "试试", "记得") ? .ordinary : .none
        case .nutrition:
            if before("需要", "如何", "要", "怎么", "每天", "孩子", "建议", "可以", "应该", "记得") || after("和", "吗", "元素") { return .ordinary }
            return .none
        }
    }

    /// 原句已经有对齐的前后文时沿用它，避免把句末语气词换成孤立单字的首选。
    private static func aligned(_ menu: Menu, raw: String, start: Int, end: Int) -> (Part, Part)? {
        guard complete(menu, raw: raw), let text = menu.words.first else { return nil }
        let syllables = menu.spelling.split { $0 == " " || $0 == "'" }
        var boundaries = [0]
        for syllable in syllables { boundaries.append(boundaries.last! + syllable.utf8.count) }
        guard let i = boundaries.firstIndex(of: start), let j = boundaries.firstIndex(of: end) else { return nil }
        return (Part(String(text.prefix(i)), syllables[..<i].joined(separator: " ")),
                Part(String(text.dropFirst(j)), syllables[j...].joined(separator: " ")))
    }

    /// 原句边界或语境不清时单独查左右两段。只接受能覆盖整段按键的完整首选。
    private static func fragment(_ code: ArraySlice<UInt8>, lookup: (String, Int) -> Menu?) -> Part? {
        if code.isEmpty { return Part("", "") }
        guard (2...24).contains(code.count) else { return nil }
        let input = String(decoding: code, as: UTF8.self)
        guard let menu = lookup(input, 1), complete(menu, raw: input),
              let top = menu.words.first else { return nil }
        return Part(top, menu.spelling)
    }

    static func suggest(raw: String, current: Menu, lookup: (String, Int) -> Menu?) -> Suggestion? {
        guard (6...64).contains(raw.utf8.count), raw.utf8.allSatisfy({ (50...57).contains($0) }),
              !current.words.isEmpty else { return nil }
        let bytes = Array(raw.utf8)
        var remaining = 2
        for start in bytes.indices {
            guard let choices = spans[bytes[start]] else { continue }
            for span in choices where bytes[start...].starts(with: span.keys.utf8) {
                // 同码区间可能相交（如否定词与「补充」）。首处无语境时再试一次，不递归。
                guard remaining > 0 else { return nil }
                remaining -= 1
                let end = start + span.keys.utf8.count
                let original = aligned(current, raw: raw, start: start, end: end)
                guard var left = original?.0 ?? fragment(bytes[..<start], lookup: lookup),
                      var right = original?.1 ?? fragment(bytes[end...], lookup: lookup) else { continue }
                let usage = span.usage
                if original != nil, !left.word.isEmpty,
                   !preference(usage, left: left.word, right: "").decisive,
                   let other = fragment(bytes[..<start], lookup: lookup),
                   preference(usage, left: other.word, right: "").decisive {
                    left = other
                }
                var choice = preference(usage, left: left.word, right: right.word)
                if original != nil, !choice.decisive, !right.word.isEmpty,
                   let other = fragment(bytes[end...], lookup: lookup) {
                    let retry = preference(usage, left: left.word, right: other.word)
                    if retry.decisive {
                        choice = retry
                        right = other
                    }
                }
                if case .none = choice { continue }
                return compose(span, left: left, right: right, choice: choice, current: current, raw: raw, lookup: lookup)
            }
        }
        return nil
    }

    private static func compose(_ span: Span, left: Part, right: Part, choice: Preference,
                                current: Menu, raw: String, lookup: (String, Int) -> Menu?) -> Suggestion? {
        let first = current.words.first
        var head = span.head
        let tail = span.tail
        var index = 0
        switch choice {
        case .none: return nil
        case .modifier(let part): head = part
        case .alternative: index = 1
        default: break
        }
        var middle = Part(head.word + tail.word, head.reading + " " + tail.reading)
        if case .named = choice {
            // 专名来自正在使用的词库。不能把任意一个同码首选当成专名。
            guard let name = lookup(span.keys, 1), complete(name, raw: span.keys),
                  let text = name.words.first, text.count == middle.word.count, text != middle.word,
                  name.spelling == middle.reading || text.hasSuffix(tail.word) else { return nil }
            middle = Part(text, name.spelling)
        } else {
            let proposed = left.word + middle.word + right.word
            if first == proposed || (index > 0 && current.words.prefix(3).contains(proposed)) { return nil }
            guard digits(middle.reading) == span.keys,
                  lookup(head.input, 24)?.words.contains(head.word) == true,
                  lookup(tail.input, 24)?.words.contains(tail.word) == true else { return nil }
        }
        let text = left.word + middle.word + right.word
        if first == text { return nil }
        // 无明显语境时也保留已有的等长次选。
        if index > 0, current.words.count > 1, current.words[1].count == text.count { index = 2 }
        let reading = [left, middle, right].map(\.reading).filter { !$0.isEmpty }.joined(separator: " ")
        guard complete(Menu(spelling: reading, words: [text]), raw: raw) else { return nil }
        return Suggestion(text: text, spelling: reading, index: index)
    }
}
