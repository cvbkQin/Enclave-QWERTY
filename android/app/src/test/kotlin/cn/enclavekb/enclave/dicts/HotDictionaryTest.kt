package cn.enclavekb.enclave.dicts

import cn.enclavekb.enclave.dicts.HotDictionary.Category
import cn.enclavekb.enclave.dicts.HotDictionary.Status
import org.junit.Assert.*
import org.junit.Test

class HotDictionaryTest {
    private val game = HotDictionary("game", "原神", Category.GAME, Status.INSTALLED, 10, null, listOf("Genshin"), true)
    private val study = HotDictionary("m", "医学", Category.INDUSTRY, Status.AVAILABLE, 5, "医学术语", listOf("Medicine"), false)

    @Test fun crossCategoryAndOnlyVisibleNameHighlighted() {
        val rows = listOf(study, game)
        assertEquals(listOf(game), HotDictionary.results(rows, "gen-shin", null)[Category.GAME])
        assertEquals(listOf(study), HotDictionary.results(rows, "术语", Category.GAME)[Category.INDUSTRY])
        assertEquals(listOf(0), study.highlighted("医"))
        assertTrue(study.highlighted("术语").isEmpty())
        assertTrue(HotDictionary.results(rows, "missing", null).isEmpty())
        assertEquals(Category.BRAND, HotDictionary.category(DictSection.COMMON, "brand"))
        assertEquals(listOf(1, 2, 3, 1), listOf(280f to 1f, 360f to 1f, 720f to 1f, 720f to 1.6f)
            .map { HotDictionary.columns(it.first, it.second) })
    }

    @Test fun installedBeforeRemovedAndAvailable() {
        val added = study.copy(state = Status.INSTALLED)
        val removed = study.copy(state = Status.REMOVED)
        val rows = listOf(study, removed, added)
        assertEquals(listOf(added, removed, study), HotDictionary.results(rows, "医学", null)[Category.INDUSTRY])
        assertEquals(listOf(added), HotDictionary.results(rows, "", Category.INSTALLED)[Category.INDUSTRY])
    }

    @Test fun waitingForTheExactInstalledVersion() {
        val item = ExtDictStore.Installed("m", ExtDictStore.Kind.DOWNLOADED, "示例", 10, 50, "v1", null, null, 3000, null)
        val ext = ExtDictStore.State(installed = listOf(item))
        assertTrue(ext.waitingForDeployment(item, null))
        assertTrue(ext.waitingForDeployment(item, "base+ext:m@v1@2"))
        assertFalse(ext.waitingForDeployment(item, "base+ext:m@v1@3,other@v1"))
        assertFalse(ext.copy(off = setOf("m")).waitingForDeployment(item, null))
    }

    @Test fun detailKeepsAvailableRemovedAndInstalledOperationsSeparate() {
        fun action(builtin: Boolean = false, removed: Boolean = false, installed: Boolean = false,
                   downloading: Boolean = false, url: String? = "https://example.test") =
            HotDictionary.action(builtin, removed, installed, downloading, url)
        assertEquals(HotDictionary.DetailAction.VIEW, action(url = null))
        assertEquals(HotDictionary.DetailAction.DOWNLOAD, action())
        assertEquals(HotDictionary.DetailAction.CANCEL, action(downloading = true))
        assertEquals(HotDictionary.DetailAction.RESTORE, action(builtin = true, removed = true))
        assertEquals(HotDictionary.DetailAction.MANAGE, action(builtin = true))
        assertEquals(HotDictionary.DetailAction.MANAGE, action(installed = true))
        assertEquals(HotDictionary.DetailAction.CANCEL, action(installed = true, downloading = true))
    }

    @Test fun narrowScreensAndLocalisedSearchDoNotDependOnLanguageSelection() {
        for ((name, term) in listOf("医学" to "医", "Medical terms" to "MEDICAL", "医学用語" to "用語")) {
            val entry = study.copy(name = name)
            assertTrue(entry.matches(term))
            assertEquals(term.length, entry.highlighted(term).size)
            assertEquals(1, HotDictionary.columns(288f, 1.0f))
            assertEquals(1, HotDictionary.columns(384f, 1.5f))
        }
    }
}
