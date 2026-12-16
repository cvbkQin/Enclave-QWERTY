package cn.enclavekb.enclave

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.enclavekb.enclave.engine.LibrimeEngine
import cn.enclavekb.enclave.rime.RimeDeployer
import cn.enclavekb.enclave.rime.RimeRuntime
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 真引擎（librime）在设备上的端到端测试（07-1 的完成标准）：主 App 的部署流程把 APK 里的词库拷到私有目录、部署，
 * 打 nihao，第一个候选是「你好」，选中后上屏「你好」。用时写进 logcat（标签 EnclaveRimeTest），CI 收进运行摘要。
 */
@RunWith(AndroidJUnit4::class)
class RimeEngineTest {
    @Test
    fun deployAndTypeNihao(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val deployer = RimeDeployer(context)
        assertTrue("APK 里应带词库", deployer.bundledVersion != "none")
        assertTrue("部署", deployer.deploy())
        val deployMs = deployer.lastDeployMillis

        withContext(RimeRuntime.dispatcher) {
            val engine = RimeRuntime.engine
            assertTrue("应是真引擎", engine is LibrimeEngine)
            var start = SystemClock.elapsedRealtime()
            assertTrue(RimeRuntime.ensureStarted(deployer.paths, deployer.bundledVersion))
            val session = engine.createSession(RimeRuntime.SCHEMA_ID) ?: error("建会话失败")
            val startMs = SystemClock.elapsedRealtime() - start
            try {
                start = SystemClock.elapsedRealtime()
                for (key in "nihao") {
                    assertTrue("按键 $key", session.processKey(key.code))
                }
                val candidates = session.candidates(limit = 5)
                val keysMs = SystemClock.elapsedRealtime() - start
                Log.i(TAG, "candidates=$candidates preedit=${session.preedit()}")
                assertEquals("你好", candidates.firstOrNull())
                assertEquals("nihao", session.input())

                assertTrue(session.selectCandidate(0))
                assertEquals("你好", session.commit())
                assertNull(session.input())
                Log.i(TAG, "RESULT deploy_ms=$deployMs start_ms=$startMs nihao_5keys_ms=$keysMs")
            } finally {
                session.destroy()
            }
        }
    }

    companion object {
        private const val TAG = "EnclaveRimeTest"
    }
}
