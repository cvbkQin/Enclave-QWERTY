package cn.enclavekb.enclave.dicts

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 自动更新要下哪些（iOS ExtDictStore.pendingUpdates / builtinUpdate）：下载过的有新版就下（关着的也下）；
 * 内置的只有服务器那份比 App 自带的新、又和现在用的那份不同才下，删掉的内置不下。
 * 原来安卓删掉的内置也下，App 升级后自带的更新了还会白下旧的服务器副本。
 */
class PendingUpdatesTest {
    private fun item(id: String, version: String, sha: String?) = ExtDictCatalog.Item(
        id = id, name = ExtDictCatalog.Text(id), summary = null, license = License.OWN, entries = 1, size = 1,
        version = version, sha256 = sha, url = "ext_$id.dict.yaml", group = "common",
    )

    private fun update(id: String, version: String, sha: String?) =
        ExtDictCatalog.BuiltinUpdate(id, entries = 1, size = 1, version = version, sha256 = sha, url = "builtin/ext_$id.dict.yaml")

    private fun installed(id: String, kind: ExtDictStore.Kind, version: String, sha: String?) =
        ExtDictStore.Installed(id, kind, id, 1, 1, version, null, null, 0, sha)

    private fun state(
        dicts: List<ExtDictCatalog.Item> = emptyList(),
        updates: List<ExtDictCatalog.BuiltinUpdate> = emptyList(),
        installed: List<ExtDictStore.Installed> = emptyList(),
        server: List<ExtDictStore.Installed> = emptyList(),
        removed: Set<String> = emptySet(),
        off: Set<String> = emptySet(),
    ) = ExtDictStore.State(
        installed = installed,
        builtins = listOf(ExtDictStore.Builtin("baike", 1, "2026-11-01", 1, "aaa")),
        off = off,
        removedBuiltins = removed,
        builtinServer = server.associateBy { it.id },
        catalog = ExtDictCatalog(dicts = dicts, builtinUpdates = updates),
    )

    private fun ids(pending: ExtDictStore.Pending) = pending.dicts.map { it.id } to pending.builtins.map { it.id }

    @Test fun downloadedDictWithNewShaIsPendingEvenWhenOff() {
        val s = state(
            dicts = listOf(item("medical", "2026-12-01", "new"), item("law", "2026-12-01", "same")),
            installed = listOf(
                installed("medical", ExtDictStore.Kind.DOWNLOADED, "2026-11-01", "old"),
                installed("law", ExtDictStore.Kind.DOWNLOADED, "2026-11-01", "same"),
            ),
            off = setOf("medical"),
        )
        assertEquals(listOf("medical") to emptyList<String>(), ids(s.pendingUpdates()))
    }

    @Test fun notDownloadedOrImportedIsNotPending() {
        val s = state(
            dicts = listOf(item("medical", "2026-12-01", "new")),
            installed = listOf(installed("medical", ExtDictStore.Kind.IMPORTED, "2026-11-01", null)),
        )
        assertEquals(emptyList<String>() to emptyList<String>(), ids(s.pendingUpdates()))
    }

    @Test fun builtinNewerThanBundledIsPending() {
        val s = state(updates = listOf(update("baike", "2026-12-01", "bbb")))
        assertEquals(emptyList<String>() to listOf("baike"), ids(s.pendingUpdates()))
    }

    @Test fun removedBuiltinIsNotPending() {
        val s = state(updates = listOf(update("baike", "2026-12-01", "bbb")), removed = setOf("baike"))
        assertEquals(emptyList<String>() to emptyList<String>(), ids(s.pendingUpdates()))
    }

    @Test fun serverCopyOlderThanBundledIsNotDownloadedAgain() {
        // App 升级后自带的是 12-05：服务器上 12-01 那份比自带的旧，就算和手上那份旧副本不同也不下。
        val s = state(
            updates = listOf(update("baike", "2026-12-01", "bbb")),
            server = listOf(installed("baike", ExtDictStore.Kind.BUILTIN, "2026-10-01", "zzz")),
        ).let { it.copy(builtins = listOf(ExtDictStore.Builtin("baike", 1, "2026-12-05", 1, "ccc"))) }
        assertEquals(emptyList<String>() to emptyList<String>(), ids(s.pendingUpdates()))
    }

    @Test fun sameAsCurrentServerCopyIsNotPending() {
        val s = state(
            updates = listOf(update("baike", "2026-12-01", "bbb")),
            server = listOf(installed("baike", ExtDictStore.Kind.BUILTIN, "2026-12-01", "bbb")),
        )
        assertEquals(emptyList<String>() to emptyList<String>(), ids(s.pendingUpdates()))
    }

    @Test fun newerThanCurrentServerCopyIsPending() {
        val s = state(
            updates = listOf(update("baike", "2026-12-08", "ddd")),
            server = listOf(installed("baike", ExtDictStore.Kind.BUILTIN, "2026-12-01", "bbb")),
        )
        assertEquals(emptyList<String>() to listOf("baike"), ids(s.pendingUpdates()))
    }

    /** 内置词库的「有更新」（iOS builtinUpdate）和自动更新挑的是同一个条件。 */
    @Test fun builtinHasUpdateMatchesPending() {
        assertEquals("baike", state(updates = listOf(update("baike", "2026-12-01", "bbb"))).builtinUpdate("baike")?.id)
        assertEquals(null, state(updates = listOf(update("baike", "2026-12-01", "bbb")), removed = setOf("baike")).builtinUpdate("baike"))
        assertEquals(null, state().builtinUpdate("baike"))
    }

    /**
     * 「新」（02 HD3 ⑤，iOS HotDictsView.fresh）：清单里有、热门词库页还没看过、也没下过的。还没看过这页（seen 是 null）时一个都不标；
     * 「刚更新」：这次自动更新换过的。
     */
    @Test fun freshAndJustUpdated() {
        val catalog = listOf(item("food", "2026-12-01", "a"), item("medical", "2026-12-01", "b"), item("law", "2026-12-01", "c"))
        val first = state(dicts = catalog)
        assertEquals(false, first.isFresh("food"))
        val s = first.copy(seen = setOf("law"), installed = listOf(installed("medical", ExtDictStore.Kind.DOWNLOADED, "2026-11-01", "old")))
        assertEquals(true, s.isFresh("food"))
        assertEquals(false, s.isFresh("medical")) // 下过了
        assertEquals(false, s.isFresh("law")) // 看过了
        assertEquals(false, s.isFresh("gone")) // 清单里没有
        assertEquals(setOf("food", "medical"), DictUpdatePolicy.newIds(catalog.map { it.id }, setOf("law")))
        assertEquals(emptySet<String>(), DictUpdatePolicy.newIds(catalog.map { it.id }, null))

        val recent = RecentUpdate(0, listOf(RecentUpdate.Item("medical", "医学", "2026-12-01", 3, false)))
        assertEquals(true, s.copy(recent = recent).justUpdated("medical"))
        assertEquals(false, s.copy(recent = recent).justUpdated("law"))
        assertEquals(false, s.justUpdated("medical"))
    }
}
