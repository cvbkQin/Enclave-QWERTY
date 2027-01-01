package cn.enclavekb.enclave.dicts

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 游戏词库页搜索的「只收了游戏名」组：数据读 server/dicts/catalog.json 的 gameTitles（和 iOS 同一份）。 */
class GameTitlesTest {
    private fun repoFile(path: String): File {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "Tests/Fixtures").isDirectory) dir = dir.parentFile
        return File(dir ?: error("找不到仓库根目录"), path)
    }

    @Test fun catalogHasGameTitles() {
        val catalog = ExtDictCatalog.parse(repoFile("server/dicts/catalog.json").readText())
        assertNotNull(catalog)
        val titles = catalog!!.gameTitles
        assertTrue(titles.size >= 50)
        assertTrue(titles.all { it.name.isNotBlank() && GamePlatform.entries.any { p -> p.raw == it.platform } })
        assertTrue(catalog.dicts.any { it.id == "gamenames" })
        // 和「有词库」一样的匹配规则。
        assertEquals(listOf("三国志·战略版", "三国群英传"), titles.filter { GameDictLayout.matches("三国", it.name) }.map { it.name })
    }

    @Test fun oldCatalogWithoutGameTitles() {
        val catalog = ExtDictCatalog.parse("""{"dicts":[]}""")
        assertEquals(emptyList<ExtDictCatalog.GameTitle>(), catalog!!.gameTitles)
    }
}
