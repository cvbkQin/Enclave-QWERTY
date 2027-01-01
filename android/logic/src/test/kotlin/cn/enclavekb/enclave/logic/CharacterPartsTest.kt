package cn.enclavekb.enclave.logic

import cn.enclavekb.enclave.logic.engine.CharacterParts
import cn.enclavekb.enclave.logic.engine.CharacterPartsTable
import cn.enclavekb.enclave.logic.pinyin.DoublePinyin
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class CharacterPartsTest {
    private val table = CharacterPartsTable(File(System.getProperty("enclave.repoRoot"), "Keyboard/character_parts.tsv").readBytes())

    @Test fun digitsFullDoubleAndTraditional() {
        for ((digits, word) in mapOf("546546546" to "鑫", "648648648" to "犇", "748474847484" to "淼",
            "686868" to "森", "744744744" to "磊", "73668" to "休", "568568" to "吕", "74983" to "明")) {
            val hit = table.lookup(digits, true).first { it.word == word }
            assertEquals(digits, hit.keys.joinToString(""))
        }
        assertTrue(table.lookup("54654654", true).none { it.word == "鑫" })
        assertTrue(table.lookup("546546555", true).isEmpty())
        for ((scheme, keys) in mapOf(DoublePinyin.FLYPY to "jbjbjb", DoublePinyin.ZIRANMA to "jnjnjn")) {
            assertEquals("鑫", table.lookup(keys, false, scheme).first().word)
            assertEquals("鑫", table.lookup("jinjinjin", false, scheme).first().word)
        }
        assertEquals("桦", table.lookup("muhua", false).first().word)
        assertEquals("樺", table.lookup("muhua", false, traditional = true).first().word)
        assertEquals(listOf("糜", "縻"), table.lookup("mami", false).map { it.word }.distinct())
        for (raw in listOf("ujinjinjin", "JINJINJIN", "u", "a".repeat(65))) assertTrue(table.lookup(raw, false).isEmpty())
        assertTrue(CharacterPartsTable(byteArrayOf()).lookup("6868", true).isEmpty())
    }

    @Test fun filterShapesAndUndoWithoutCommittingAdjacentWords() {
        val value = CharacterParts(table, true)
        value.type("6868")
        val token = value.revision
        val first = value.visible.first()
        assertEquals(5, value.visible.size)
        assertEquals(setOf("mu", "nv"), value.options(0).toSet())
        value.edit(0)
        value.choose("mu", "木")
        assertNull(value.selected(first, token))
        assertEquals(1, value.editing)
        assertEquals(setOf("目", "木", "母"), value.options(1, "mu").toSet())
        value.choose("mu", "木")
        assertEquals("林", value.visible.single().word)
        value.edit(1)
        value.choose("mu", "目")
        assertEquals("相", value.selected(value.visible.single(), value.revision))
        assertEquals("目", value.undoChoice)
        value.delete()
        assertEquals("林", value.visible.single().word)
        value.clearChoices()
        assertEquals(5, value.visible.size)
        val water = CharacterParts(table, true)
        water.type("74847464")
        assertEquals(1, water.visible.count { it.word == "清" })
        water.edit(0)
        water.choose("shui", "氵")
        assertTrue(water.visible.any { it.word == "清" && it.forms == listOf("氵", "青") })
    }

    @Test fun splitDoesNotDeleteHostText() {
        val value = CharacterParts(table, true)
        assertFalse(value.delete())
        value.type("6")
        value.split()
        value.type("868")
        assertTrue(value.visible.isEmpty())
        assertTrue(value.delete())
        assertEquals(5, value.visible.size)
        assertEquals("6868", value.raw)
        repeat(4) { assertTrue(value.delete()) }
        assertFalse(value.delete())
    }
}
