package cn.enclavekb.enclave.voice

import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class VoiceLexiconTest {
    @Test
    fun absentOrIncompleteIndexCannotChangeSpeech() {
        assertNull(VoiceLexicon.load { throw FileNotFoundException() })
        assertNull(VoiceLexicon.load { "bad".byteInputStream() })
        assertNull(VoiceLexicon.load { ByteArrayInputStream(tinyIndex().dropLast(1).toByteArray()) })
    }

    @Test
    fun finalTextOnlyChangesOneHomophoneInsideEachFullMatch() {
        val lexicon = checkNotNull(VoiceLexicon.load { tinyIndex().inputStream() })
        assertEquals("新机械键盘，机械键盘 3.50% Test", lexicon.correct("新机卸键盘，机卸键盘 3.50% Test"))
        for (original in listOf("机卸", "机卸，键盘", "机卸 键盘", "机械键盘", "机卸键", "机卸键盘".repeat(300))) {
            assertSame(original, lexicon.correct(original))
        }
    }

    @Test
    fun bundledDictionaryProtectsExistingWordsAndBoundaries() {
        // 完整 Android 构建检查与 APK 相同的索引，单独运行 :voice 时使用缺资源路径。
        val dictionaries = System.getProperty("voice.dictionaries")
        if (dictionaries == null) {
            assertNull(System.getProperty("voice.lexicon"))
            return
        }
        val path = requireNotNull(System.getProperty("voice.lexicon"))
        val lexicon = checkNotNull(VoiceLexicon.load { File(path).inputStream() })
        assertEquals("机械键盘", lexicon.correct("机卸键盘"))
        assertEquals("铁皮石斛", lexicon.correct("铁皮石壶"))
        assertEquals("智能手机", lexicon.correct("智能手鸡"))
        assertEquals("自动驾驶", lexicon.correct("自动驾史"))
        for (s in listOf(
            "哪个方向", "集团对项目", "防爆装备", "安装黄色灯泡", "铁岭市银州区",
            "一万二元", "百度地图", "石壶", "石湖", "半斤", "了解了解", "公司 CEO 12.5%",
            "自怜自艾", "格尔登寺", "富兰克林", "双峰山旅游渡假区", "无意间中得到",
            "生态区为不同的植物提供了栖息地", "尚有三十馀人", "神鵰侠侣", "帐户馀额",
            "机卸，键盘", "机卸X键盘", "三点五米", "宁波市鄞州区", "她的那个",
        )) {
            assertSame(s, s, lexicon.correct(s))
        }
        // 每次基础词表更新都要检查完整词面，包含多音词、姓名和长地名。
        for (table in listOf("zi", "jichu", "duoyin", "diming", "mingren", "yiren")) {
            var count = 0
            File(dictionaries, "$table.dict.yaml").forEachLine { line ->
                val end = line.indexOf('\t')
                if (end > 0) {
                    val word = line.substring(0, end)
                    assertEquals(word, lexicon.correct(word))
                    count++
                }
            }
            check(count > 0) { "Empty table: $table" }
        }
    }

    /** 仅含机械键盘的内存样本，覆盖不依赖 :app 资产的纯 JVM 调用。 */
    private fun tinyIndex(): ByteArray {
        val codes = 0x5200 * 2
        val size = codes + (1 shl 21) + 16 + 16
        val bytes = ByteBuffer.allocate(8 + size)
        bytes.putInt(0x46564c31).putInt(size)
        "机械键盘".forEachIndexed { i, c -> bytes.putShort(8 + (c.code - 0x4e00) * 2, (i + 1).toShort()) }
        bytes.putShort(8 + ('卸'.code - 0x4e00) * 2, 2)
        bytes.position(8 + codes + (1 shl 21))
        val key = (1L shl 27) or (2L shl 18) or (3L shl 9) or 4L
        bytes.putInt(0).putInt(1).putLong((key shl 6) or 15L)
        "机械键盘".forEach { bytes.putChar(it) }
        bytes.putInt(0).putInt(0)
        return bytes.array()
    }
}
