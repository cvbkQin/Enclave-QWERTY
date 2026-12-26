package cn.enclavekb.enclave

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.enclavekb.enclave.backup.BackupFormat
import cn.enclavekb.enclave.backup.LearnedWords
import cn.enclavekb.enclave.rime.RimeDeployer
import cn.enclavekb.enclave.rime.RimeRuntime
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 学到的词的导出、恢复（07-6）用真引擎（librime 的 sync_user_data）走一遍：
 * 替换成 iOS 格式的快照、合并另一份、再导出，换上的词库键盘打字时用得上；最后换回空词库，不影响别的打字测试。
 */
@RunWith(AndroidJUnit4::class)
class LearnedWordsTest {
    private fun snapshot(vararg lines: String) =
        "# Rime user dictionary\n#@/db_name\tenclave.userdb\n" + lines.joinToString("") { "$it\n" }

    @Test
    fun incognitoCommitsWithoutLearning(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val deployer = RimeDeployer(context)
        assertTrue(deployer.deployIfNeeded())
        val seed = snapshot("fei di ce shi \t飞地测试\tc=8 d=1 t=1")
        suspend fun enter(privateInput: Boolean): String {
            withContext(RimeRuntime.dispatcher) {
                assertTrue(RimeRuntime.ensureStarted(deployer.paths, deployer.deployedVersion!!))
                val session = RimeRuntime.engine.createSession(RimeRuntime.SCHEMA_ID) ?: error("建会话失败")
                try {
                    session.setOption("incognito", privateInput)
                    for (key in "nihao") assertTrue(session.processKey(key.code))
                    assertEquals("你好", session.candidates(limit = 5).first())
                    assertTrue(session.selectCandidate(0))
                    assertEquals("你好", session.commit())
                } finally {
                    session.destroy()
                }
            }
            return checkNotNull(LearnedWords.snapshot(deployer))
        }
        try {
            assertNotNull(LearnedWords.import(deployer, seed, replace = true))
            val privateSnapshot = enter(true)
            assertTrue(privateSnapshot.contains("\t飞地测试\t"))
            assertFalse(privateSnapshot.contains("\t你好\t"))
            assertTrue(enter(false).contains("\t你好\t"))
        } finally {
            LearnedWords.import(deployer, "", replace = true)
        }
    }

    @Test
    fun importMergeReplaceExport(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val deployer = RimeDeployer(context)
        assertTrue("部署", deployer.deployIfNeeded())
        val a = snapshot("fei di shu ru fa \t飞地输入法\tc=5 d=1 t=1")
        val b = snapshot("fei di ce shi \t飞地测试\tc=8 d=1 t=1")
        try {
            // 替换：只剩备份里的。
            val replaced = LearnedWords.import(deployer, a, replace = true)
            assertNotNull("替换", replaced)
            assertTrue(replaced!!, replaced.contains("\t飞地输入法\t"))
            assertEquals(1, BackupFormat.learnedCount(replaced))

            // 合并：两边都在。
            val merged = LearnedWords.import(deployer, b, replace = false, existingCount = 1)
            assertNotNull("合并", merged)
            assertEquals(2, BackupFormat.learnedCount(merged!!))

            // 导出：和合并完的一样有两个词（iOS 读的就是这个文本）。
            val exported = LearnedWords.snapshot(deployer)
            assertNotNull("导出", exported)
            assertTrue(exported!!, exported.contains("\t飞地输入法\t") && exported.contains("\t飞地测试\t"))

            // 副本里链过去的编译好的词库没被删掉。
            assertTrue(java.io.File(deployer.paths.user, "build").list().orEmpty().isNotEmpty())

            // 键盘重新启动引擎以后，用的是换上的词库。
            val candidates = withContext(RimeRuntime.dispatcher) {
                assertTrue(RimeRuntime.ensureStarted(deployer.paths, deployer.deployedVersion!!))
                val session = RimeRuntime.engine.createSession(RimeRuntime.SCHEMA_ID) ?: error("建会话失败")
                try {
                    for (key in "feidiceshi") session.processKey(key.code)
                    session.candidates(limit = 10)
                } finally {
                    session.destroy()
                }
            }
            assertTrue("候选 $candidates", "飞地测试" in candidates)

            // 再替换一次：旧的词没了。
            val again = LearnedWords.import(deployer, b, replace = true)
            assertNotNull(again)
            assertFalse(again!!, again.contains("飞地输入法"))
        } finally {
            LearnedWords.import(deployer, "", replace = true)
        }
    }

    /**
     * iOS bug #29、#30：恢复学到的词、清除学习记录时键盘正开着词库。安卓键盘和 App 同进程、共用引擎线程：
     * 键盘打过字（会话开着用户词库）时导入，导入照样成功、键盘的旧会话失效，重建的会话用换上的词库；
     * 清除后再打字，引擎建个空库，导出是空的。
     */
    @Test
    fun importAndClearWhileKeyboardHasUserdbOpen(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val deployer = RimeDeployer(context)
        assertTrue("部署", deployer.deployIfNeeded())
        val b = snapshot("fei di ce shi \t飞地测试\tc=8 d=1 t=1")
        suspend fun type(text: String): List<String> = withContext(RimeRuntime.dispatcher) {
            assertTrue(RimeRuntime.ensureStarted(deployer.paths, deployer.deployedVersion!!))
            val session = RimeRuntime.engine.createSession(RimeRuntime.SCHEMA_ID) ?: error("建会话失败")
            try {
                for (key in text) session.processKey(key.code)
                session.candidates(limit = 10)
            } finally {
                session.destroy()
            }
        }
        try {
            // 键盘开着：引擎起着、会话打着拼音（用户词库这时是打开的）。
            val keyboard = withContext(RimeRuntime.dispatcher) {
                assertTrue(RimeRuntime.ensureStarted(deployer.paths, deployer.deployedVersion!!))
                RimeRuntime.engine.createSession(RimeRuntime.SCHEMA_ID)!!.also { s -> "nihao".forEach { s.processKey(it.code) } }
            }
            assertNotNull("键盘开着时导入", LearnedWords.import(deployer, b, replace = true))
            assertFalse("键盘的旧会话失效，下一个键重建", withContext(RimeRuntime.dispatcher) { keyboard.isAlive })
            assertTrue("重建的会话用换上的词库", "飞地测试" in type("feidiceshi"))

            // 键盘又开着词库时清除学习记录。
            withContext(RimeRuntime.dispatcher) { RimeRuntime.ensureStarted(deployer.paths, deployer.deployedVersion!!) }
            LearnedWords.clear(deployer)
            assertFalse(java.io.File(deployer.paths.user.parentFile, "learned-work").exists())
            type("nihao")
            val after = LearnedWords.snapshot(deployer)
            assertNotNull("清除后能导出（库没坏）", after)
            assertFalse(after!!, after.contains("飞地测试"))
        } finally {
            LearnedWords.import(deployer, "", replace = true)
        }
    }
}
