package cn.enclavekb.enclave.dicts

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 热门词库页顶上「自动更新了…」提示的记录（iOS DictAutoUpdate.Recent，02 词库更新标签 HD1–HD2）：
 * 同一天又更新了几个并进同一条，不是同一天的换掉；存进设置再读回来不丢。
 */
class RecentUpdateTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private fun at(day: Int, hour: Int) = ZonedDateTime.of(2026, 12, day, hour, 0, 0, 0, zone).toInstant().toEpochMilli()
    private fun item(id: String, version: String, added: Int, builtin: Boolean = false) = RecentUpdate.Item(id, id, version, added, builtin)

    @Test fun sameDayMergesIntoOneBanner() {
        val morning = RecentUpdate.merge(null, listOf(item("chengyu", "2026-12-09", 120, builtin = true), item("medical", "2026-12-08", 1000)), at(9, 9), zone)!!
        val evening = RecentUpdate.merge(morning, listOf(item("medical", "2026-12-09", 203), item("law", "2026-12-09", -5)), at(9, 21), zone)!!
        assertEquals(listOf("chengyu", "medical", "law"), evening.items.map { it.id })
        // 同一个词库：换成新版本，词数加起来。
        assertEquals(item("medical", "2026-12-09", 1203), evening.items[1])
        assertEquals(at(9, 21), evening.date)
        assertEquals(setOf("chengyu", "medical", "law"), evening.ids)
    }

    @Test fun anotherDayReplacesTheBanner() {
        val yesterday = RecentUpdate.merge(null, listOf(item("chengyu", "2026-12-08", 120)), at(8, 23), zone)
        val today = RecentUpdate.merge(yesterday, listOf(item("medical", "2026-12-09", 80)), at(9, 1), zone)!!
        assertEquals(listOf("medical"), today.items.map { it.id })
    }

    @Test fun nothingDownloadedKeepsWhatWasThere() {
        val before = RecentUpdate.merge(null, listOf(item("chengyu", "2026-12-09", 120)), at(9, 9), zone)
        assertSame(before, RecentUpdate.merge(before, emptyList(), at(9, 10), zone))
        assertNull(RecentUpdate.merge(null, emptyList(), at(9, 10), zone))
    }

    @Test fun savedAndReadBack() {
        val recent = RecentUpdate(at(9, 9), listOf(item("chengyu", "2026-12-09", 120, builtin = true), RecentUpdate.Item("medical", "医学", "2026-12-09", -3, false)))
        assertEquals(recent, RecentUpdate.decode(recent.encode()))
        assertNull(RecentUpdate.decode(null))
        assertNull(RecentUpdate.decode(""))
        assertNull(RecentUpdate.decode("not json"))
        // 没有一项的不显示。
        assertNull(RecentUpdate.decode("""{"date":1,"items":[]}"""))
        // 缺 id 的那项跳过，其他照读。
        val partial = RecentUpdate.decode("""{"date":1,"items":[{"name":"x"},{"id":"law","name":"法律","version":"v","added":2,"builtin":false}]}""")
        assertEquals(listOf("law"), partial?.items?.map { it.id })
        assertTrue(partial!!.items.single().added == 2)
    }
}
