package cn.enclavekb.enclave.ai

import cn.enclavekb.enclave.ai.AIHistoryEntry.Kind
import cn.enclavekb.enclave.ai.AIHistoryEntry.Use
import cn.enclavekb.enclave.ai.AIHistoryEntry.Version
import cn.enclavekb.enclave.ai.HistoryBrowser.Filter
import org.junit.Assert.*
import org.junit.Test

class HistoryBrowserTest {
    private fun row(i: Int, kind: Kind = Kind.POLISH, versions: List<Version> = listOf(Version("text"))) =
        AIHistoryEntry("row$i", kind, (2000 - i).toDouble(), "source", "ctx", versions)

    @Test fun intersectionBeforePagingAndLiveRemoval() {
        val records = (1..1000).map { row(it) }.reversed()
        val first = HistoryBrowser.page(records, Filter())
        assertTrue(first.hasMore)
        assertEquals("row200", first.rows.last().id)
        val next = HistoryBrowser.page(records, Filter(), 400)
        assertEquals("row201", next.rows[200].id)
        val last = HistoryBrowser.page(records, Filter(), 1000)
        assertEquals("row1000", last.rows.last().id)
        assertFalse(last.hasMore)
        val sparse = records.drop(1) + row(1000, Kind.ANSWER, listOf(Version("Match", use = Use.INSERTED)))
        val selected = Filter(" match ", Kind.ANSWER, true)
        assertEquals("row1000", HistoryBrowser.page(sparse, selected).rows.single().id)
        assertTrue(HistoryBrowser.page(sparse.dropLast(1), selected).rows.isEmpty())
    }

    @Test fun pageBoundaryDoesNotMergeDatesInDifferentYears() {
        val days = listOf("2026-06-10") + List(199) { "2025-12-20" } + "2025-06-10"
        val entries = days.mapIndexed { i, day -> row(i + 1).copy(
            date = java.time.Instant.parse(day + "T14:30:00Z").epochSecond.toDouble()) }
        val groups = HistoryBrowser.page(entries, Filter(), 400).days(java.time.ZoneOffset.UTC)
        assertEquals(3, groups.size)
        assertEquals(entries, groups.values.flatten())
    }

    @Test fun anyReplyVersionCountsEvenInAnOlderPolishEntry() {
        val mixed = row(1, versions = listOf(Version("Old", message = "sample"), Version("new", use = Use.REPLACED)))
        assertFalse(Filter(kind = Kind.POLISH).accepts(mixed))
        assertTrue(Filter("OLD", Kind.REPLY, true).accepts(mixed))
        val answer = mixed.copy(kind = Kind.ANSWER)
        assertTrue(Filter(kind = Kind.ANSWER).accepts(answer))
        assertTrue(Filter(kind = Kind.REPLY).accepts(answer))
        assertTrue(Filter(kind = Kind.REPLY).accepts(row(2, Kind.REPLY)))
        assertFalse(Filter(used = true).accepts(row(2, Kind.REPLY)))
        val timeline = HistoryBrowser.timeline(mixed)
        assertEquals(Kind.REPLY, timeline.first().kind)
        assertNull(timeline.first().at)
        assertNull(timeline.last().usedAt)
        assertNull(timeline.last().elapsedMs)
        val searched = Version("demo", ms = 420, at = 5.0, searchAt = 4.0, searchedBy = "mock", searchAuto = false,
            use = Use.INSERTED, usedAt = 8.0)
        val event = HistoryBrowser.timeline(row(3, Kind.ANSWER, listOf(searched))).single()
        assertEquals(420, event.elapsedMs)
        assertEquals(4.0, event.searchAt)
        assertEquals(8.0, event.usedAt)
        assertEquals(false, event.automatic)
    }
}
