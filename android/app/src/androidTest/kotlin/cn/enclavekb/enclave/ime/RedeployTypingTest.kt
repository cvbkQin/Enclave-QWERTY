package cn.enclavekb.enclave.ime

import android.content.ComponentName
import android.os.SystemClock
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.enclavekb.enclave.logic.pinyin.DoublePinyin
import cn.enclavekb.enclave.rime.RimeDeployer
import cn.enclavekb.enclave.settings.Prefs
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 重新部署期间键盘照常打字（07-6，审计第四条）：App 里改成小鹤双拼，App 自己在后台重新部署（编译在 :deploy 进程）；
 * 部署进行中一直打 nihao，每个键都有候选（旧的全拼词库），不掉成字母、不提示「拼音未就绪」；
 * 部署完新方案生效：nihc 出「你好」。
 */
@RunWith(AndroidJUnit4::class)
class RedeployTypingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val imeId = ComponentName(context, EnclaveImeService::class.java).flattenToShortString()
    private val deployer = RimeDeployer(context)

    private fun shell(command: String): String {
        val pfd = instrumentation.uiAutomation.executeShellCommand(command)
        return java.io.FileInputStream(pfd.fileDescriptor).bufferedReader().use { it.readText() }.also { pfd.close() }
    }

    private fun <T : Any> waitFor(what: String, timeoutMs: Long = 20_000, check: () -> T?): T {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            check()?.let { return it }
            SystemClock.sleep(10)
        }
        throw AssertionError("等不到：$what")
    }

    /** 改双拼设置；App 自己会在 0.8 秒后重新部署（EnclaveApplication 盯着双拼），不另外部署。 */
    private fun setDoublePinyin(id: String?) {
        runBlocking { Prefs.updateSettings { it.with("doublePinyin", id).with("doublePinyinMixFull", null) } }
    }

    private fun deployedFor(id: String?): Boolean = deployer.deployedVersion?.let { version ->
        DoublePinyin.fromVersion(version)?.id == id && version == deployer.targetVersion
    } == true

    @Before
    fun setUp() {
        setDoublePinyin(null)
        // 从全拼开始：等 App 自己部署好（设置本来就是全拼时直接部署一次）。
        assertTrue("部署失败", runBlocking { deployer.deployIfNeeded() })
        waitFor("全拼部署好", 120_000) { deployedFor(null).takeIf { it } }
        shell("settings put secure show_ime_with_hard_keyboard 1")
        shell("ime enable $imeId")
        shell("ime set $imeId")
    }

    @After
    fun tearDown() {
        // 换回全拼，别影响后面的测试。
        setDoublePinyin(null)
        runCatching { waitFor("换回全拼", 120_000) { deployedFor(null).takeIf { it } } }
        shell("ime reset")
    }

    /** 按一个键，等它处理完（耗时记了一笔）再返回。 */
    private fun press(service: EnclaveImeService, action: KeyAction) {
        val before = service.metrics.count
        instrumentation.runOnMainSync { service.onAction(UiAction.Key(action)) }
        waitFor("按键 $action 处理完", 5_000) { (service.metrics.count > before).takeIf { it } }
    }

    private fun candidates(service: EnclaveImeService): List<String> {
        var list = emptyList<String>()
        instrumentation.runOnMainSync { list = service.uiState.candidates }
        return list
    }

    @Test
    fun typingKeepsWorkingWhileRedeploying() {
        ActivityScenario.launch(ImeTestActivity::class.java).use { scenario ->
            val service = waitFor("飞地输入法弹出") { EnclaveImeService.active?.takeIf { it.isInputViewActive } }
            assertFalse("词库应已部署", service.uiState.needsDeploy)
            val before = deployer.deployedVersion

            setDoublePinyin(DoublePinyin.FLYPY.id)
            waitFor("开始重新部署", 10_000) { RimeDeployer.isRunning.takeIf { it } }

            // 部署进行中一直打 nihao + 空格。只算整轮都在换词库之前打完的（版本文件没变）：换上新词库那一刻正在打的那轮不算。
            var rounds = 0
            var keys = 0
            while (RimeDeployer.isRunning) {
                val seen = ArrayList<List<String>>()
                var needsDeploy = false
                for (letter in "nihao") {
                    press(service, KeyAction.Letter(letter))
                    seen += candidates(service)
                    needsDeploy = needsDeploy || service.uiState.needsDeploy
                }
                press(service, KeyAction.Space)
                if (deployer.deployedVersion != before) break
                rounds++
                keys += 6
                assertFalse("部署中提示了「拼音未就绪」", needsDeploy)
                seen.forEachIndexed { i, list -> assertTrue("部署中第 $rounds 轮第 ${i + 1} 个键没有候选", list.isNotEmpty()) }
                assertEquals("部署中 nihao 的第一个候选", "你好", seen.last().firstOrNull())
            }
            Log.i("EnclaveRedeployTest", "typed $rounds rounds ($keys keys) while redeploying")
            assertTrue("部署进行中应该打完至少一轮（部署太快？）", rounds >= 1)

            // 部署完：换上小鹤双拼，nihc 出「你好」。
            waitFor("小鹤双拼部署好", 120_000) { deployedFor(DoublePinyin.FLYPY.id).takeIf { it } }
            waitFor("键盘换成小鹤") { service.model.doublePinyin?.takeIf { it == DoublePinyin.FLYPY } }
            assertFalse(service.uiState.needsDeploy)
            "nihc".forEach { press(service, KeyAction.Letter(it)) }
            assertEquals("小鹤双拼 nihc 的第一个候选", "你好", candidates(service).firstOrNull())
            press(service, KeyAction.Space)

            fun text(): String {
                var t = ""
                scenario.onActivity { t = it.editText.text.toString() }
                return t
            }
            waitFor("上屏「你好」，现在是「${text()}」", 5_000) { text().takeIf { it == "你好".repeat(rounds + 1) || it.endsWith("你好") } }
        }
    }
}
