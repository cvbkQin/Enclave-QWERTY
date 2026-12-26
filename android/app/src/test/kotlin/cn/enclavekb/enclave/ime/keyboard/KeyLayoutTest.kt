package cn.enclavekb.enclave.ime.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyLayoutTest {
    private val width = 392f

    @Test
    fun lettersFillFourRows() {
        val layout = KeyLayout.build(KeyLayoutState(), width)
        val ids = layout.keys.map { it.id }
        assertEquals(26, layout.keys.count { it.kind is KeyKind.Letter })
        assertTrue(ids.containsAll(listOf("shift", "delete", "layer", "emoji", "chinese", "space", "quickPunct", "return")))
        // 第二行两端的键触摸范围比画出来的宽：a 从 0 起。
        val a = layout.keys.first { it.id == "a" }
        assertEquals(0f, a.frame.x, 0.01f)
        assertEquals(width / 10 / 2, a.visual.x, 0.01f)
        // 每一点都能点中某个键。
        assertEquals(4 * 54f, layout.keys.maxOf { it.frame.maxY }, 0.01f)
        // 空格右边是「，。」，再右边是回车。
        val space = layout.keys.first { it.id == "space" }
        val punct = layout.keys.first { it.id == "quickPunct" }
        assertEquals(space.frame.maxX, punct.frame.x, 0.01f)
        assertEquals(width, layout.keys.first { it.id == "return" }.frame.maxX, 0.01f)
    }

    @Test
    fun chineseNumbersHaveBackAndNoEmoji() {
        val layout = KeyLayout.build(KeyLayoutState(layer = KeyLayer.NUMBERS), width)
        assertNull(layout.keys.firstOrNull { it.kind == KeyKind.Emoji })
        assertEquals(KeyKind.Layer(KeyLayer.LETTERS), layout.keys.first { it.id == "layer" }.kind)
        assertTrue(layout.keys.any { it.kind == KeyKind.Symbol("（") })
        val english = KeyLayout.build(KeyLayoutState(layer = KeyLayer.NUMBERS, chineseMode = false), width)
        assertNotNull(english.keys.firstOrNull { it.kind == KeyKind.Emoji })
    }

    @Test
    fun nineKeyGrid() {
        val layout = KeyLayout.build(KeyLayoutState(nineKey = true), width)
        assertEquals(KeyKind.Nine("'"), layout.keys.first { it.id == "n1" }.kind)
        assertEquals(2 * layout.keys.first { it.id == "delete" }.frame.height, layout.keys.first { it.id == "return" }.frame.height, 0.01f)
        assertNull(layout.pinyinColumn)
        val side = KeyLayout.build(KeyLayoutState(nineKey = true, composing = true, pinyinSide = true), width)
        assertNotNull(side.pinyinColumn)
        assertNull(side.keys.firstOrNull { it.id == "quickWords" })
        val landscape = KeyLayout.build(KeyLayoutState(nineKey = true, landscape = true), 760f)
        assertNotNull(landscape.middle)
        val middle = landscape.middle!!
        assertTrue(landscape.keys.none { it.cap.x < middle.maxX && it.cap.maxX > middle.x })
    }

    @Test
    fun digitPadMore() {
        val layout = KeyLayout.build(KeyLayoutState(layer = KeyLayer.DIGITS, digitsMore = true), width)
        assertNotNull(layout.operatorColumn)
        assertEquals(10, layout.keys.count { (it.kind as? KeyKind.Symbol)?.symbol?.all(Char::isDigit) == true })
    }

    @Test
    fun alternatesStayOnScreen() {
        val layout = KeyLayout.build(KeyLayoutState(), width)
        val q = layout.keys.first { it.id == "q" }
        val row = KeyLayout.alternates(q, width)!!
        val popup = AlternatesPopup.make(q, row, width)
        assertEquals("q", popup.options[popup.selected])
        assertTrue(popup.frame.x >= 0f)
        val p = layout.keys.first { it.id == "p" }
        val pp = AlternatesPopup.make(p, KeyLayout.alternates(p, width)!!, width)
        assertTrue(pp.frame.maxX <= width + 0.01f)
        assertTrue(pp.options.contains("0"))
        val u = layout.keys.first { it.id == "u" }
        val up = AlternatesPopup.make(u, KeyLayout.alternates(u, width)!!, width)
        assertTrue(up.options.containsAll(listOf("7", "ū", "ü")))
    }

    @Test
    fun crossDirections() {
        val layout = KeyLayout.build(KeyLayoutState(nineKey = true), width)
        val abc = layout.keys.first { it.id == "n2" }
        val cross = CrossPopup(abc, KeyLayout.cross(abc.kind, true)!!, width, abc.cap.midX to abc.cap.midY)
        assertEquals("A", cross.options[CrossDirection.LEFT])
        assertNull(cross.direction(abc.cap.midX + 5, abc.cap.midY))
        assertEquals(CrossDirection.UP, cross.direction(abc.cap.midX + 3, abc.cap.midY - 30))
        assertNull(cross.direction(abc.cap.midX, abc.cap.midY + 30)) // ABC 没有下
    }

    @Test
    fun pinyinOptions() {
        assertEquals(listOf("ni", "mi", "m", "n", "o").toSet(), PinyinSyllables.options("64").toSet())
        val zhong = PinyinSyllables.options("94664")
        assertTrue(zhong.indexOf("zhong") < zhong.indexOf("w"))
        assertTrue(zhong.contains("xiong"))
        assertEquals(listOf("xian", "xi'an"), PinyinSyllables.segmentations("xian"))
    }
}
