package cn.enclavekb.enclave

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.enclavekb.enclave.logic.engine.CharacterPartsTable
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CharacterPartsAssetTest {
    @Test fun bundledTableAndAttributionUseTheSameRevision() {
        val assets = InstrumentationRegistry.getInstrumentation().targetContext.assets
        val data = assets.open("keyboard/character_parts.tsv").use { it.readBytes() }
        assertEquals("fbf4c8c33a48e7bd727632a973855fa80a246eef21331ea218b29a7a5dffa650",
            MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) })
        assertEquals("鑫", CharacterPartsTable(data).lookup("546546546", true).first().word)
        val license = assets.open("licenses/LICENSE-chaizi").bufferedReader().use { it.readText() }
        assertTrue("CC BY 3.0" in license && "CC BY 4.0" in license && "e177ab54" in license)
    }
}
