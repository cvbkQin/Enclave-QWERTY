package cn.enclavekb.enclave.ui

import cn.enclavekb.enclave.settings.DoublePinyin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import cn.enclavekb.enclave.logic.pinyin.DoublePinyin as SchemeRules

/** 「双拼方案」页和「打法」脚注用的数据（07-6）。 */
class DoublePinyinSettingsTest {
    /** 设置里的每个方案都要在 :logic 里找得到，不然「双拼方案」页什么都不画。 */
    @Test fun everySchemeHasRules() {
        for (scheme in DoublePinyin.entries) assertNotNull(scheme.raw, SchemeRules.fromId(scheme.raw))
    }

    /** 「打法」脚注：「你好」小鹤打 nihc，自然码打 nihk（和 iOS 一样从键位表算）。 */
    @Test fun niHaoExample() {
        assertEquals("nihc", niHaoCode(DoublePinyin.FLYPY))
        assertEquals("nihk", niHaoCode(DoublePinyin.ZIRANMA))
    }

    /** 零声母卡排 4 列 3 行：两个方案都是 12 个字，每个都是两键。 */
    @Test fun zeroInitialCardFillsGrid() {
        for (scheme in SchemeRules.entries) {
            val examples = scheme.zeroInitialExamples
            assertEquals(scheme.id, 12, examples.size)
            for (e in examples) assertEquals(e.syllable, 2, e.code.length)
        }
    }
}
