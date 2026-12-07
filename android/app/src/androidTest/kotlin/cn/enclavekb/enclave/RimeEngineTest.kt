package cn.enclavekb.enclave

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.enclavekb.enclave.engine.LibrimeEngine
import cn.enclavekb.enclave.engine.RimeData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * 拼音引擎在设备上的端到端测试（07-1 的完成标准）：把 APK 里的词库拷到私有目录、部署，
 * 打 nihao，第一个候选是「你好」，选中后上屏「你好」。用时写进 logcat（标签 EnclaveRimeTest），CI 里摘出来。
 */
@RunWith(AndroidJUnit4::class)
class RimeEngineTest {
    @Test
    fun deployAndTypeNihao() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.noBackupFilesDir, "rime-test")
        root.deleteRecursively()
        val data = RimeData(root)
        val engine = LibrimeEngine(appVersion = "test")

        var start = SystemClock.elapsedRealtime()
        assertTrue("拷贝词库", data.installIfNeeded(context.assets))
        val copyMs = SystemClock.elapsedRealtime() - start

        start = SystemClock.elapsedRealtime()
        assertTrue("部署", data.deploy(engine))
        val deployMs = SystemClock.elapsedRealtime() - start
        assertTrue(data.isDeployed)

        start = SystemClock.elapsedRealtime()
        assertTrue(engine.start(data.sharedDir.path, data.userDir.path, null))
        val session = engine.createSession("enclave") ?: error("建会话失败")
        val startMs = SystemClock.elapsedRealtime() - start
        try {
            start = SystemClock.elapsedRealtime()
            for (key in "nihao") {
                assertTrue("按键 $key", session.processKey(key.code))
            }
            val candidates = session.candidates(limit = 5)
            val keysMs = SystemClock.elapsedRealtime() - start
            Log.i(TAG, "candidates=$candidates preedit=${session.preedit()} input=${session.input()}")
            assertEquals("你好", candidates.firstOrNull())
            assertEquals("nihao", session.input())

            assertTrue(session.selectCandidate(0))
            assertEquals("你好", session.commit())
            assertEquals(null, session.input())

            Log.i(TAG, "RESULT copy_ms=$copyMs deploy_ms=$deployMs start_ms=$startMs nihao_ms=$keysMs")
        } finally {
            session.destroy()
            engine.shutdown()
        }
    }

    companion object {
        private const val TAG = "EnclaveRimeTest"
    }
}
