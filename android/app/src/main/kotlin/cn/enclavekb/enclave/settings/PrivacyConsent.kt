package cn.enclavekb.enclave.settings

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey

/**
 * 隐私政策同意情况（iOS Shared/PrivacyConsent.swift，07-10）：第一次打开 App 先看隐私说明页（CP1），
 * 同意了才能用 AI；选「仅使用基础功能」也记下看过，不再每次弹。
 *
 * 版本号和 iOS 分开数（安卓的隐私政策是另一份，05 出文字，从「安卓第 1 版」开始）：政策有实质更新时加 1，所有人重新看一次说明页。
 * 存在 [Prefs]（DataStore）里，键盘和 App 在同一个进程，键盘读 [isAgreed] 就行。
 *
 * 没同意前 App 不能主动联网（05 审核意见第九节）：词库自动更新等联网的事先看 [isAgreed]，同意后由 [afterAgree] 补上一次。
 */
object PrivacyConsent {
    const val CURRENT_VERSION = 1

    private val agreedVersionKey = intPreferencesKey("privacy.agreedVersion")
    private val agreedAtKey = longPreferencesKey("privacy.agreedAt")
    private val seenVersionKey = intPreferencesKey("privacy.seenVersion")
    /** 这次同意是看过旧版说明以后、因为政策更新重新同意的（首次安装后同意为 false）。 */
    private val reagreedKey = booleanPreferencesKey("privacy.agreedAfterUpdate")

    /** 点了「同意」、写完以后调一次（MainActivity 设成「马上查一次词库更新」）。 */
    @Volatile var afterAgree: (() -> Unit)? = null

    /** 没同意时点了下载、更新、检查、重试在线词库：App 弹「下载在线词库之前，先同意隐私政策」（02，照 iOS）。 */
    val dictPrompt = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** 在线词库能不能联网下载；不能时让 App 弹提示框。 */
    fun allowsDictDownload(): Boolean = isAgreed().also { if (!it) dictPrompt.value = true }

    fun agreedVersion(prefs: Preferences = Prefs.snapshot): Int = prefs[agreedVersionKey] ?: 0

    /** 同意的时间（毫秒）；没同意过为 null。 */
    fun agreedAt(prefs: Preferences = Prefs.snapshot): Long? = prefs[agreedAtKey]

    /** 同意了当前这一版。 */
    fun isAgreed(prefs: Preferences = Prefs.snapshot): Boolean =
        agreedVersion(prefs) >= CURRENT_VERSION

    internal fun removed(prefs: Preferences) =
        prefs[agreedVersionKey] == null && prefs[agreedAtKey] == null && prefs[reagreedKey] == null

    internal fun clear(prefs: androidx.datastore.preferences.core.MutablePreferences) {
        prefs.remove(agreedVersionKey)
        prefs.remove(agreedAtKey)
        prefs.remove(reagreedKey)
    }

    /** 打开 App 时要不要整页显示隐私说明。 */
    fun needsPrompt(prefs: Preferences = Prefs.snapshot): Boolean = (prefs[seenVersionKey] ?: 0) < CURRENT_VERSION

    /** 看过旧版说明，这次是因为政策更新才再弹；首次安装为 false。 */
    fun isUpdate(prefs: Preferences = Prefs.snapshot): Boolean = (prefs[seenVersionKey] ?: 0).let { it in 1 until CURRENT_VERSION }

    fun agreedAfterUpdate(prefs: Preferences = Prefs.snapshot): Boolean = prefs[reagreedKey] ?: false

    fun agree(stamp: Long = SendAccess.policy.stamp()): kotlinx.coroutines.Job {
        var changed = false
        return Prefs.launchEdit {
            if (!SendAccess.policy.valid(stamp) || !SendAccess.policyOpen(it)) return@launchEdit
            SendAccess.renewPolicy(it)
            it[reagreedKey] = (it[seenVersionKey] ?: 0) in 1 until CURRENT_VERSION
            it[agreedVersionKey] = CURRENT_VERSION
            it[agreedAtKey] = System.currentTimeMillis()
            it[seenVersionKey] = CURRENT_VERSION
            changed = true
        }.apply {
            invokeOnCompletion { error ->
                if (error == null && changed && SendAccess.policy.valid(stamp)) afterAgree?.invoke()
            }
        }
    }

    /** 没同意了（撤回、仅使用基础功能）：整句模型正在下的暂停，留着已下的部分（iOS stopDownloadsWithoutConsent，bug #56）；在线词库的下载在读数据时自己停。 */
    internal fun stopDownloads() = cn.enclavekb.enclave.dicts.GrammarDownloader.pause()

    /** 「仅使用基础功能」：记下看过，AI 关着。 */
    fun useBasicOnly(): kotlinx.coroutines.Job {
        stopDownloads()
        return Prefs.launchEdit {
            clear(it)
            it[seenVersionKey] = CURRENT_VERSION
        }
    }

    /** 撤回同意：只能用基础拼音，设置、常用词和接口都留着。 */
    fun revoke(): kotlinx.coroutines.Job {
        stopDownloads()
        return Prefs.launchEdit {
            clear(it)
        }
    }
}
