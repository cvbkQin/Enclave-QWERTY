package cn.enclavekb.enclave.ui

import org.junit.Assert.*
import org.junit.Test

class OfflineTourTest {
    @Test fun allFourteenLocalStepsInBothLayouts() {
        for (nine in listOf(true, false)) {
            val first = OfflineTour(nine = nine)
            var page = first
            val chapters = mutableSetOf<Int>()
            for (i in 1..14) {
                assertEquals(i, page.step)
                assertEquals(nine, page.nine)
                chapters += page.chapter
                assertEquals(page, page.perform().restart())
                assertEquals(page.perform(), page.perform().perform())
                assertEquals(maxOf(1, i - 1), page.previous().step)
                assertEquals(i == 14, page.perform().complete)
                page = page.perform().advance()
            }
            assertEquals(setOf(1,2,3,4,5), chapters)
            assertEquals(first, page.replay())
            assertEquals(!nine, page.copy(nine = !nine).replay().nine)
        }
    }
}
