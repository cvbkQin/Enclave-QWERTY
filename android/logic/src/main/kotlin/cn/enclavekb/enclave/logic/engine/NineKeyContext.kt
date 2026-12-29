package cn.enclavekb.enclave.logic.engine

import cn.enclavekb.enclave.logic.pinyin.PinyinTable

/** 对齐 993 Shared/NineKeyContext。只使用本轮按键和本地副会话，不保留句子。 */
internal object NineKeyContext {
    data class Menu(val spelling: String, val words: List<String>)
    data class Suggestion(val text: String, val spelling: String, val index: Int)

    private val syllables = PinyinTable.syllables.toHashSet()
    private fun String.parts() = split(' ', '\'').filter { it.isNotEmpty() }
    private fun String.characters() = codePointCount(0, length)

    fun digits(reading: String): String = buildString {
        for (c in reading) {
            if (c == ' ' || c == '\'') continue
            append(PinyinTable.digitOfLetter[c] ?: return "")
        }
    }

    fun complete(menu: Menu, raw: String): Boolean {
        val parts = menu.spelling.parts()
        return raw.isNotEmpty() && parts.size == menu.words.firstOrNull()?.characters() &&
            parts.all { it in syllables } && digits(menu.spelling) == raw
    }

    private data class Part(val word: String, val reading: String) {
        val input get() = reading.replace(' ', '\'')
    }

    private enum class Usage {
        OPINION, POSSESSION, ORGANIZATION, DESCRIPTION, ACTION, TRANSACTION, ADJUST, REQUEST,
        REPLY, HEAT, SLEEP, RESET, RESTART, NUTRITION, CHAT, POLITE, SEND,
    }

    private class Span(val usage: Usage, val head: Part, val tail: Part) {
        val keys = digits(head.reading + tail.reading)
    }

    // 片段只定位可能的分界，组句时再确认本机当前词库中确实有这两个词。
    private val spans by lazy {
        val forms = mutableListOf<Span>()
        fun add(usage: Usage, head: Part, vararg tails: Part) {
            for (tail in tails) forms.add(Span(usage, head, tail))
        }
        add(Usage.OPINION, Part("同意", "tong yi"),
            Part("前文", "qian wen"), Part("意见", "yi jian"), Part("建议", "jian yi"),
            Part("申请", "shen qing"), Part("方案", "fang an")
        )
        add(Usage.POSSESSION, Part("我家", "wo jia"),
            Part("云盘", "yun pan"), Part("电脑", "dian nao"), Part("电视", "dian shi"),
            Part("网络", "wang luo")
        )
        for (owner in listOf(Part("自己", "zi ji"), Part("家里", "jia li"))) {
            add(Usage.ORGANIZATION, owner, Part("公司", "gong si"), Part("工厂", "gong chang"))
        }
        add(Usage.DESCRIPTION, Part("好的", "hao de"),
            Part("软件", "ruan jian"), Part("产品", "chan pin"), Part("工具", "gong ju"),
            Part("办法", "ban fa")
        )
        add(Usage.ACTION, Part("开个", "kai ge"), Part("香槟", "xiang bin"), Part("会议", "hui yi"))
        add(Usage.ACTION, Part("打包", "da bao"), Part("化妆品", "hua zhuang pin"), Part("文件", "wen jian"), Part("行李", "xing li"))
        add(Usage.ACTION, Part("请到", "qing dao"), Part("银行", "yin hang"), Part("医院", "yi yuan"), Part("前台", "qian tai"))
        add(Usage.ACTION, Part("买", "mai"), Part("螺丝", "luo si"), Part("配件", "pei jian"))
        add(Usage.TRANSACTION, Part("拆", "chai"), Part("卡", "ka"), Part("包裹", "bao guo"))
        add(Usage.POLITE, Part("请", "qing"), Part("等", "deng"), Part("帮", "bang"), Part("看", "kan"))
        for (action in listOf(Part("发个", "fa ge"), Part("发了", "fa le"), Part("分享", "fen xiang"))) {
            add(Usage.SEND, action, Part("定位", "ding wei"), Part("位置", "wei zhi"), Part("地址", "di zhi"), Part("链接", "lian jie"))
        }
        add(Usage.ADJUST, Part("先", "xian"), Part("调整", "tiao zheng"))
        add(Usage.REQUEST, Part("麻烦", "ma fan"), Part("确认", "que ren"), Part("核对", "he dui"), Part("检查", "jian cha"))
        add(Usage.REPLY, Part("稍后", "shao hou"), Part("回复", "hui fu"), Part("联系", "lian xi"), Part("处理", "chu li"))
        add(Usage.HEAT, Part("打", "da"), Part("空调", "kong tiao"))
        add(Usage.SLEEP, Part("不敢", "bu gan"), Part("睡觉", "shui jiao"), Part("出门", "chu men"), Part("说话", "shuo hua"))
        add(Usage.RESET, Part("重置", "chong zhi"),
            Part("密码", "mi ma"), Part("设置", "she zhi"), Part("系统", "xi tong"),
            Part("网络", "wang luo"), Part("路由器", "lu you qi"), Part("设备", "she bei"),
            Part("手机", "shou ji"), Part("账号", "zhang hao")
        )
        add(Usage.RESTART, Part("重新", "chong xin"),
            Part("提交", "ti jiao"), Part("发送", "fa song"), Part("安装", "an zhuang"),
            Part("登录", "deng lu"), Part("启动", "qi dong"), Part("计算", "ji suan"),
            Part("设置", "she zhi"), Part("连接", "lian jie"), Part("输入", "shu ru")
        )
        add(Usage.NUTRITION, Part("补充", "bu chong"), Part("锌", "xin"), Part("钙", "gai"), Part("铁", "tie"))
        add(Usage.CHAT, Part("再", "zai"), Part("聊", "liao"))
        forms.sortedByDescending { it.keys.length }.groupBy { it.keys.first() }
    }

    private enum class Choice(val modifier: Part? = null) {
        ORDINARY, NAMED, ALTERNATIVE, NONE,
        SMALL(Part("小", "xiao")), PREVIOUS(Part("前后", "qian hou")), LARGE(Part("大", "da"));

        val decisive get() = this != ALTERNATIVE && this != NONE
    }

    private fun preference(usage: Usage, left: String, right: String): Choice {
        fun before(vararg cues: String) = cues.any { left.endsWith(it) }
        fun after(vararg cues: String) = cues.any { right.startsWith(it) }
        val ordinary = when (usage) {
            Usage.OPINION, Usage.POSSESSION, Usage.ORGANIZATION, Usage.DESCRIPTION, Usage.ACTION, Usage.TRANSACTION -> {
                val property = right.removePrefix("的")
                if (before("安装", "使用", "启动", "打开", "体验", "更新", "下载", "登录", "开通", "运行", "试试", "访问", "购买", "一瓶", "法国", "买", "用") ||
                    listOf("官网", "品牌", "有限公司", "集团", "地址", "会员", "价格", "礼盒", "多少钱", "网点", "车型", "轿车", "汽车",
                        "手表", "招聘", "导航", "模型", "功能", "插件", "版本", "账号").any { property.startsWith(it) }
                ) return Choice.NAMED
                if (left.isEmpty() && right.isEmpty()) return Choice.ALTERNATIVE
                when (usage) {
                    Usage.OPINION -> before("我", "他", "她", "你", "们", "都", "也", "不", "很", "完全", "基本", "同样", "是否", "表示", "非常", "可以", "并", "大家", "赞成", "认同") ||
                        after("的", "里", "中", "所")
                    Usage.POSSESSION -> before("到", "是", "看", "在", "把", "存入", "看看", "用的", "帮", "给") ||
                        after("快", "满", "坏", "没", "有", "的", "空间", "不够")
                    Usage.ORGANIZATION -> before("在", "到", "去", "回", "是", "我", "把", "给", "介绍") || after("的", "里", "有", "上班", "工作")
                    Usage.DESCRIPTION -> before("个", "款", "些", "有", "推荐", "更", "最", "很", "比较", "非常") || after("推荐", "吗", "呢")
                    Usage.ACTION -> before("帮我", "要", "想", "准备", "来", "去", "我们", "今天", "明天", "今晚", "正在", "一起", "可以", "记得", "先", "请", "需要") ||
                        after("庆祝", "吧", "吗", "办理", "取钱", "存钱", "一下")
                    Usage.TRANSACTION -> before("想", "要", "帮忙", "帮我", "怎么", "可以", "不要", "能", "需要", "请", "先", "自己") || after("视频", "教程", "吗", "方法")
                    else -> false
                }
            }
            Usage.POLITE -> after("我", "他", "她", "您", "一下", "一会", "几分钟", "片刻")
            Usage.SEND -> {
                if (before("帮我")) return Choice.ALTERNATIVE
                before("给我", "给你", "请", "麻烦", "记得", "方便", "他", "我", "她", "哥", "姐", "已", "先", "再") || after("给", "吧", "吗", "过来")
            }
            Usage.ADJUST -> {
                if (before("做", "做个", "做了", "一点", "个", "进行", "点", "作了")) return Choice.SMALL
                after("一下", "时间", "位置", "好", "再", "参数", "大小") || before("请", "要", "需要", "可以", "你")
            }
            Usage.REQUEST -> {
                if (after("邮件", "函", "书", "单", "码", "了吗") || before("能", "已经", "还没", "收到")) return Choice.NONE
                after("时间", "订单", "地址", "日期", "行程", "金额", "数量", "信息") || before("请", "再", "还得")
            }
            Usage.REPLY -> {
                if (after("不同", "不", "一样", "一致") || before("比较", "对比", "核对", "检查")) return Choice.PREVIOUS
                before("会", "请", "我", "再", "麻烦", "可以", "时", "点", "等")
            }
            Usage.HEAT -> {
                if (before("台", "买", "买了", "买的", "装", "装了", "装的", "换", "个", "用的", "里的") ||
                    (before("需要") && "厅室房间".any { it in left })) return Choice.LARGE
                before("热", "热了", "热得", "想", "记得", "帮我", "要", "准备")
            }
            Usage.SLEEP -> {
                if (before("热", "吵", "困", "疼", "疼得", "太冷")) return Choice.NONE
                before("害怕", "吓得", "怕", "担心")
            }
            Usage.CHAT -> return if (before("回头", "有空", "一会", "以后", "改天")) Choice.ALTERNATIVE else Choice.NONE
            Usage.RESET, Usage.RESTART -> before("不", "要", "先", "请", "再", "需要", "可以", "别", "想", "试试", "记得")
            Usage.NUTRITION -> before("需要", "如何", "要", "怎么", "每天", "孩子", "建议", "可以", "应该", "记得") || after("和", "吗", "元素")
        }
        if (ordinary) return Choice.ORDINARY
        return when (usage) {
            Usage.REQUEST, Usage.REPLY, Usage.HEAT, Usage.SLEEP -> Choice.ALTERNATIVE
            else -> Choice.NONE
        }
    }

    // 用原句边界保留前后文（特别是末尾语气词）。不能对齐时才单查两侧。
    private fun aligned(menu: Menu, raw: String, start: Int, end: Int): Pair<Part, Part>? {
        if (!complete(menu, raw)) return null
        val text = menu.words.first()
        val parts = menu.spelling.parts()
        val boundaries = parts.runningFold(0) { n, s -> n + s.length }
        val i = boundaries.indexOf(start)
        val j = boundaries.indexOf(end)
        if (i < 0 || j < 0) return null
        return Part(text.take(text.offsetByCodePoints(0, i)), parts.take(i).joinToString(" ")) to
            Part(text.substring(text.offsetByCodePoints(0, j)), parts.drop(j).joinToString(" "))
    }

    fun suggest(raw: String, current: Menu, lookup: (String, Int) -> Menu?): Suggestion? {
        if (raw.length !in 6..64 || raw.any { it !in '2'..'9' } || current.words.isEmpty()) return null
        fun fragment(code: String): Part? {
            if (code.isEmpty()) return Part("", "")
            if (code.length !in 2..24) return null
            val menu = lookup(code, 1) ?: return null
            return if (complete(menu, code)) Part(menu.words.first(), menu.spelling) else null
        }

        // 允许一个重叠片段（如“不重新”和“补充锌”），限制逐键试查开销。
        var remaining = 2
        for (start in raw.indices) {
            for (span in spans[raw[start]].orEmpty()) {
                if (!raw.startsWith(span.keys, start)) continue
                if (remaining-- == 0) return null
                val end = start + span.keys.length
                val original = aligned(current, raw, start, end)
                var left = original?.first ?: fragment(raw.take(start)) ?: continue
                var right = original?.second ?: fragment(raw.drop(end)) ?: continue
                val usage = span.usage
                if (original != null && left.word.isNotEmpty() && !preference(usage, left.word, "").decisive) {
                    val other = fragment(raw.take(start))
                    if (other != null && preference(usage, other.word, "").decisive) left = other
                }
                var choice = preference(usage, left.word, right.word)
                if (original != null && !choice.decisive && right.word.isNotEmpty()) {
                    val other = fragment(raw.drop(end))
                    if (other != null) {
                        val retry = preference(usage, left.word, other.word)
                        if (retry.decisive) {
                            right = other
                            choice = retry
                        }
                    }
                }
                if (choice == Choice.NONE) continue
                val head = choice.modifier ?: span.head
                val tail = span.tail
                var index = if (choice == Choice.ALTERNATIVE) 1 else 0
                var middle = Part(head.word + tail.word, head.reading + " " + tail.reading)
                if (choice == Choice.NAMED) {
                    val name = lookup(span.keys, 1) ?: return null
                    if (!complete(name, span.keys)) return null
                    val word = name.words.first()
                    if (word.characters() != middle.word.characters() || word == middle.word ||
                        (name.spelling != middle.reading && !word.endsWith(tail.word))) return null
                    middle = Part(word, name.spelling)
                } else {
                    val proposed = left.word + middle.word + right.word
                    if (current.words.first() == proposed || (index > 0 && proposed in current.words.take(3))) return null
                    if (digits(middle.reading) != span.keys || lookup(head.input, 24)?.words?.contains(head.word) != true ||
                        lookup(tail.input, 24)?.words?.contains(tail.word) != true) return null
                }
                val text = left.word + middle.word + right.word
                if (current.words.first() == text) return null
                if (index > 0 && current.words.getOrNull(1)?.characters() == text.characters()) index = 2
                val reading = listOf(left, middle, right).map { it.reading }.filter { it.isNotEmpty() }.joinToString(" ")
                if (!complete(Menu(reading, listOf(text)), raw)) return null
                return Suggestion(text, reading, index)
            }
        }
        return null
    }
}
