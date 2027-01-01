package cn.enclavekb.enclave.backup

import java.io.File
import java.nio.file.Files
import cn.enclavekb.enclave.rime.RimePaths
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LearnedWordsTest {
    /** 副本目录里链到正式目录的 build：删副本时只删链接，正式的编译好的词库留着。 */
    @Test fun deletingWorkKeepsLinkedTargets() {
        val base = Files.createTempDirectory("learned").toFile()
        try {
            val real = File(base, "user/build").apply { mkdirs() }
            File(real, "enclave.table.bin").writeText("x")
            val work = File(base, "learned-work/user").apply { mkdirs() }
            Files.createSymbolicLink(File(work, "build").toPath(), real.toPath())
            File(work, "enclave.userdb").apply { mkdirs() }.resolve("CURRENT").writeText("y")

            LearnedWords.deleteNoFollow(File(base, "learned-work"))

            assertFalse(File(base, "learned-work").exists())
            assertTrue(File(real, "enclave.table.bin").isFile)
        } finally {
            base.deleteRecursively()
        }
    }

    /** 清除学习记录（iOS bug #30）：正式词库、换词库留下的旧库、恢复中途留下的副本都删掉；编译好的词库（副本里链过去的）留着。 */
    @Test fun clearingRemovesUserdbAndLeftoverWork() {
        val base = Files.createTempDirectory("learned").toFile()
        try {
            val user = File(base, "user")
            val build = File(user, "build").apply { mkdirs() }
            File(build, "enclave.table.bin").writeText("x")
            File(user, "enclave.userdb").apply { mkdirs() }.resolve("CURRENT").writeText("y")
            File(user, ".enclave.userdb.old").apply { mkdirs() }.resolve("CURRENT").writeText("y")
            File(user, "installation.yaml").writeText("installation_id: a")
            val work = File(base, "learned-work/user").apply { mkdirs() }
            Files.createSymbolicLink(File(work, "build").toPath(), build.toPath())
            File(work, "enclave.userdb").apply { mkdirs() }.resolve("CURRENT").writeText("z")

            LearnedWords.clearIn(RimePaths(File(base, "shared"), user))

            assertFalse(File(user, "enclave.userdb").exists())
            assertFalse(File(user, ".enclave.userdb.old").exists())
            assertFalse(File(base, "learned-work").exists())
            assertTrue(File(build, "enclave.table.bin").isFile)
            assertTrue(File(user, "installation.yaml").isFile)
        } finally {
            base.deleteRecursively()
        }
    }
}
