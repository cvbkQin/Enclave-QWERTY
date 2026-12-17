package cn.enclavekb.enclave.rime

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** 重新部署时换词库（07-6）：编好的一下子换上，学到的词不动；换到一半被杀，下次退回旧版。 */
class DeployDirsTest {
    private lateinit var root: File
    private lateinit var dirs: DeployDirs

    @Before
    fun setUp() {
        root = Files.createTempDirectory("rime").toFile()
        dirs = DeployDirs(root)
        // 正在用的旧版本：方案、编译结果、学到的词、常用词短语表、安装信息。
        write(dirs.shared, "enclave.schema.yaml", "old schema")
        write(File(dirs.user, "build"), "enclave.schema.yaml", "old build")
        write(File(dirs.user, "enclave.userdb"), "CURRENT", "learned")
        write(dirs.user, "enclave_phrase.txt", "phrases")
        write(dirs.user, "installation.yaml", "installation_id: abc")
        dirs.stamp.writeText("v1")
    }

    private fun write(dir: File, name: String, text: String) {
        dir.mkdirs()
        File(dir, name).writeText(text)
    }

    private fun read(dir: File, name: String) = File(dir, name).readText()

    /** 拷贝、编译都在 next-<id>/ 里，假装编好了。 */
    private fun builtRun(id: String): DeployDirs.Run {
        val run = dirs.newRun(id)
        write(run.shared, "enclave.schema.yaml", "new schema")
        write(run.build, "enclave.schema.yaml", "new build")
        return run
    }

    @Test fun newRunLeavesLiveDirsAloneAndKeepsInstallationId() {
        val run = dirs.newRun("1")
        assertTrue(run.shared.isDirectory)
        assertEquals("installation_id: abc", read(run.user, "installation.yaml"))
        assertFalse(run.built)
        assertEquals("old schema", read(dirs.shared, "enclave.schema.yaml"))
        assertEquals("v1", dirs.stamp.readText())
    }

    @Test fun swapInReplacesSharedAndBuildOnly() {
        val run = builtRun("2")
        assertTrue(run.built)
        dirs.swapIn(run, "v2")
        assertEquals("new schema", read(dirs.shared, "enclave.schema.yaml"))
        assertEquals("new build", read(File(dirs.user, "build"), "enclave.schema.yaml"))
        assertEquals("v2", dirs.stamp.readText())
        // 学到的词、短语表、安装信息不动。
        assertEquals("learned", read(File(dirs.user, "enclave.userdb"), "CURRENT"))
        assertEquals("phrases", read(dirs.user, "enclave_phrase.txt"))
        assertEquals("installation_id: abc", read(dirs.user, "installation.yaml"))
        assertFalse(File(root, "swapping").exists())
        dirs.cleanUp(run)
        assertEquals(listOf("deployed_version.txt", "shared", "user"), root.list()!!.sorted())
    }

    @Test fun firstDeployTakesGeneratedInstallation() {
        File(dirs.user, "installation.yaml").delete()
        val run = builtRun("3")
        write(run.user, "installation.yaml", "installation_id: new")
        dirs.swapIn(run, "v2")
        assertEquals("installation_id: new", read(dirs.user, "installation.yaml"))
    }

    @Test fun rollBackRestoresOldVersionAfterInterruptedSwap() {
        // 换到一半被杀：build 已经换成新的，shared 还没换，版本文件还是 v1。
        val old = File(root, "old-4")
        Files.move(File(dirs.user, "build").toPath(), File(old.apply { mkdirs() }, "build").toPath())
        write(File(dirs.user, "build"), "enclave.schema.yaml", "new build")
        File(root, "swapping").writeText("4\nv2")
        dirs.rollBack()
        assertEquals("old build", read(File(dirs.user, "build"), "enclave.schema.yaml"))
        assertEquals("old schema", read(dirs.shared, "enclave.schema.yaml"))
        assertEquals("v1", dirs.stamp.readText())
        assertFalse(File(root, "swapping").exists())
    }

    @Test fun rollBackKeepsFinishedSwap() {
        // 版本文件已经写好，只差删 swapping：算换完了。
        val run = builtRun("5")
        dirs.swapIn(run, "v2")
        File(root, "swapping").writeText("5\nv2")
        dirs.rollBack()
        assertEquals("new build", read(File(dirs.user, "build"), "enclave.schema.yaml"))
        assertEquals("v2", dirs.stamp.readText())
    }

    @Test fun recoverDeletesLeftoversOnly() {
        dirs.newRun("6")
        File(root, "old-6").mkdirs()
        dirs.recover()
        assertEquals(listOf("deployed_version.txt", "shared", "user"), root.list()!!.sorted())
        assertEquals("learned", read(File(dirs.user, "enclave.userdb"), "CURRENT"))
    }
}
