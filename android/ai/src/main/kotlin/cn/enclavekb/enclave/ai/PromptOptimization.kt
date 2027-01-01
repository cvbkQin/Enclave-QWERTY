package cn.enclavekb.enclave.ai

/** 与 99207 App/StylesView.swift 的两份指令一致。只发当前名称、编辑框正文，不拼接键盘上下文。 */
object PromptOptimization {
    data class Draft(val prompt: String, val suggestions: List<String>)

    private val polishInstruction = """
        你是提示词编辑助手。用户在输入法里给「AI 润色」功能写了一条提示词，每次润色时它会和要改的那段文字一起发给模型。
        帮用户把这条提示词改得更清楚、具体、能照着做：
        - 保持用户原来的意图、语气和语言（用户写中文就用中文，写英文就用英文），不要加用户没提过的新要求；
        - 写成给模型的指令，一两句话到一小段，不超过 150 字，不用 markdown、不用标题；
        - 不要写「请润色下面的文字」这类开头，原文会另外附上。
        另外给 2 到 4 条用户还可以补充的要求，每条 12 个字以内，能直接接在提示词后面。
        严格按这个格式输出，不要别的内容：
        【优化后】
        （优化后的提示词）
        【建议】
        - （一条要求）
        - （一条要求）
    """.trimIndent()

    private val answerInstruction = """
        你是提示词编辑助手。用户在输入法里给「AI 问答」功能写了一段问答风格要求，每次提问时它会和问题一起发给模型，规定模型怎么回答。
        帮用户把这段问答风格要求改得更清楚、具体、能照着做：
        - 保持用户原来的意图和语言（用户写中文就用中文，写英文就用英文），不要加用户没提过的新要求；
        - 写成给模型的指令，一两句话到一小段，不超过 150 字，不用 markdown、不用标题；
        - 只说怎么回答（长短、结构、语气、要不要举例或给出处），不要写「请回答下面的问题」这类开头，问题会另外附上。
        另外给 2 到 4 条用户还可以补充的回答要求，比如「附上出处」「不超过三句」「举个例子」「用中文回答」，每条 12 个字以内，能直接接在后面。
        严格按这个格式输出，不要别的内容：
        【优化后】
        （优化后的问答风格要求）
        【建议】
        - （一条要求）
        - （一条要求）
    """.trimIndent()

    fun messages(name: String, prompt: String, answer: Boolean): List<ChatMessage> {
        val label = if (answer) "问答风格要求" else "提示词"
        return listOf(
            ChatMessage.system(if (answer) answerInstruction else polishInstruction),
            ChatMessage.user("名称：$name\n$label：$prompt"),
        )
    }

    fun parse(raw: String): Draft? {
        val rest = ModelOutput.clean(raw).substringAfter("【优化后】", "")
        val prompt = rest.substringBefore("【建议】").trim()
        if (prompt.isEmpty()) return null
        val tags = rest.substringAfter("【建议】", "").lineSequence()
            .map { line -> line.trim().trimStart { it in "-•*·0123456789.、 " }.trim { it in "。；; " } }
            .filter { it.isNotEmpty() }
            .distinct().take(4).toList()
        return Draft(prompt, tags)
    }
}
