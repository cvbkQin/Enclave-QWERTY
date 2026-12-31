package cn.enclavekb.enclave.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 仅在内存中核对同一主配置、授权和风格。凭据不进 UI 状态、日志或持久化草稿。 */
class PromptAccess private constructor(
    val config: AiConfig,
    val endpoint: String,
    val approved: Boolean,
    private val key: String?,
    private val agreedAt: Long,
    private val grantedAt: Double?,
    private val valid: () -> Boolean,
) {
    fun sameTarget(other: PromptAccess?) = other != null && valid() && other.valid() && config == other.config &&
        agreedAt == other.agreedAt && key == other.key

    fun stillApproved(other: PromptAccess?) = approved && sameTarget(other) &&
        other?.approved == true && grantedAt == other.grantedAt

    fun client() = LLMClient(config, key, webSearch = false)

    companion object {
        fun read(
            settings: AiSettings, store: AiStore, agreedAt: Long?, key: String?, keyRequired: Boolean,
            valid: () -> Boolean = { true },
        ): PromptAccess? {
            if (agreedAt == null || keyRequired && key.isNullOrBlank()) return null
            // 问答风格只换指令，路由始终与主接口一致，不读取独立问答的 Key。
            val route = RequestRoute.of(settings, null)
            val main = route.polish?.takeIf { it.isConfigured } ?: return null
            val address = main.baseURL.trim().toHttpUrlOrNull() ?: return null
            if (address.username.isNotEmpty() || address.password.isNotEmpty()) return null
            val endpoint = ConsentStore.endpoint(main.baseURL) ?: return null
            val approval = ConsentStore.rows(store, settings).find { it.endpoint == endpoint }
            return PromptAccess(main, endpoint, route.authorized(settings, null, store) && approval != null,
                key, agreedAt, approval?.date, valid)
        }
    }
}

/** 一个编辑页持有一个会话。主线程处理所有事件，网络工作交给 LLMClient。 */
class PromptEditor(
    val original: StylePreset,
    val answer: Boolean,
    private val scope: CoroutineScope,
    private val access: () -> PromptAccess?,
    private val grant: suspend (String, () -> Boolean) -> Unit,
    private val record: (UsageStats.Request) -> Unit,
    private val client: (PromptAccess) -> LLMClient = { it.client() },
) {
    /** 按实例比对确认框。上一轮确认不能放行同一地址的新一轮。 */
    class Confirmation internal constructor(val endpoint: String)

    data class State(
        val edited: StylePreset,
        val running: Boolean = false,
        val saving: Boolean = false,
        val confirmation: Confirmation? = null,
        val draft: PromptOptimization.Draft? = null,
        val error: Error? = null,
    ) {
        val showEmptyHint: Boolean get() = !running && edited.prompt.isBlank()
        val canOptimize: Boolean get() = !saving && (running || edited.prompt.isNotBlank())
    }

    sealed interface Error {
        data object NoConfiguration : Error
        data object Format : Error
        data object Storage : Error
        data class Request(val failure: LLMFailure) : Error
    }

    private val mutable = MutableStateFlow(State(original))
    val state = mutable.asStateFlow()
    private var current: State
        get() = mutable.value
        set(value) { mutable.value = value }
    private var active: Job? = null
    @Volatile private var generation = 0L
    private var granting = false
    private var target: PromptAccess? = null
    private var closed = false

    fun rename(name: String) {
        if (current.confirmation != null || granting) cancel()
        if (!closed && !current.saving) current = current.copy(edited = current.edited.copy(name = name))
    }

    fun edit(prompt: String) {
        if (current.confirmation != null || granting) cancel()
        if (!closed && !current.saving) current = current.copy(edited = current.edited.copy(prompt = prompt))
    }

    fun toggleSuggestion(tag: String) {
        if (!answer && tag in StyleSuggestions.tags(current.edited.name)) edit(StyleSuggestions.toggle(current.edited.prompt, tag))
    }

    fun toggleDraft(draft: PromptOptimization.Draft, tag: String) {
        if (closed || current.draft !== draft || tag !in draft.suggestions) return
        val text = StyleSuggestions.toggle(draft.prompt, tag)
        current = current.copy(draft = draft.copy(prompt = text))
    }

    fun adopt(draft: PromptOptimization.Draft) {
        if (closed || current.draft !== draft || draft.prompt.isBlank()) return
        recheck()
        if (current.draft !== draft) return
        current = State(current.edited.copy(prompt = draft.prompt))
        target = null
    }

    fun dismiss(draft: PromptOptimization.Draft) {
        if (current.draft === draft) cancel()
    }

    /** 原稿可继续编辑。请求只取点击当时的一份，回包不回填原稿。 */
    fun optimize() {
        if (closed || current.saving || current.running || current.confirmation != null || current.edited.prompt.isBlank()) return
        cancel()
        val authority = access()
        if (authority == null) {
            current = current.copy(error = Error.NoConfiguration)
            return
        }
        if (authority.approved) {
            start(authority)
        } else {
            target = authority
            current = current.copy(confirmation = Confirmation(authority.endpoint))
        }
    }

    fun resolve(confirmation: Confirmation, allow: Boolean) {
        if (closed || current.confirmation !== confirmation) return
        val previous = target
        cancel()
        if (!allow || previous == null || !previous.sameTarget(access())) return
        val ticket = generation
        val confirmed = current.edited
        granting = true
        current = State(confirmed, running = true)
        fun valid() = !closed && ticket == generation && current.edited == confirmed && previous.sameTarget(access())
        // 明确点击时绑定原稿。许可落盘前编辑、退出或另存使本次操作失效。
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                if (!valid()) return@launch
                grant(confirmation.endpoint, ::valid)
                val checked = access()
                if (checked?.approved == true && valid()) {
                    granting = false
                    start(checked)
                }
            } finally {
                if (generation == ticket) cancel()
            }
        }
        active = job
        job.start()
    }

    private fun start(authority: PromptAccess) {
        val ticket = ++generation
        val input = current.edited
        val messages = PromptOptimization.messages(input.displayName, input.prompt, answer)
        target = authority
        current = State(input, running = true)
        fun valid() = !closed && ticket == generation && authority.stillApproved(access())

        val job = scope.launch(start = CoroutineStart.LAZY) {
            val started = System.nanoTime()
            val raw = StringBuilder()
            var failure: Exception? = null
            try {
                if (!valid()) return@launch
                try {
                    client(authority).stream(messages, canSend = ::valid).collect { raw.append(it) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    failure = e
                }
                if (!valid()) return@launch
                val draft = if (failure == null) PromptOptimization.parse(raw.toString()) else null
                val error = when {
                    failure != null -> Error.Request(LLMFailure.of(failure))
                    draft == null -> Error.Format
                    else -> null
                }
                // 同 99207：统计接口调用的耗时和成败，格式不符单独提示，不生成普通 AI 历史。
                val request = UsageStats.Request(
                    ms = ((System.nanoTime() - started) / 1_000_000L).toInt(),
                    ok = failure == null, error = failure?.let { UsageStats.Failure.of(it) }, model = authority.config.model,
                )
                if (!valid()) return@launch
                current = State(current.edited, draft = draft, error = error)
                record(request)
            } finally {
                if (generation == ticket) {
                    active = null
                    if (current.running) current = State(current.edited)
                    if (current.draft == null) target = null
                }
            }
        }
        active = job
        job.start()
    }

    /** 配置、同意或风格变化后不允许旧结果复活，包括自动重试和待采用的候选。 */
    fun recheck() {
        val started = target ?: return
        val latest = access()
        if (current.confirmation != null) {
            if (!started.sameTarget(latest)) cancel()
        } else if (!started.stillApproved(latest)) cancel()
    }

    fun cancel() {
        granting = false
        generation++
        target = null
        active?.cancel()
        active = null
        current = State(current.edited)
    }

    /** 点击保存后先冻结原稿。仅本地设置事务不随 Activity 销毁取消；请求、候选和回调不享有这个例外。 */
    fun finish(delete: Boolean, persist: suspend (StylePreset) -> Boolean, done: (Boolean) -> Unit) {
        if (closed || current.saving) return
        val edited = current.edited
        cancel()
        if (!delete && edited == original) {
            close()
            done(true)
            return
        }
        current = State(edited, saving = true)
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val saved = try {
                withContext(NonCancellable) { persist(edited) }
            } catch (_: Exception) {
                false
            }
            if (closed) return@launch
            if (saved) close() else current = State(edited, error = Error.Storage)
            done(saved)
        }
    }

    fun close() {
        closed = true
        cancel()
    }
}
