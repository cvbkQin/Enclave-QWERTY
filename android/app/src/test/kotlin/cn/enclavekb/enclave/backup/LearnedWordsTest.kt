package cn.enclavekb.enclave.backup

import java.io.File
import java.nio.file.Files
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
}
