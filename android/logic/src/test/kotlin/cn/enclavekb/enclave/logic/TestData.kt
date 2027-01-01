package cn.enclavekb.enclave.logic

import java.io.File
import org.junit.Assume

/** 测试读仓库里和 iOS 共用的数据。KeyLM 表没生成时跳过；CI 设了 ENCLAVE_REQUIRE_KEYLM=1 时算失败。 */
object TestData {
    val root: File = File(System.getProperty("enclave.repoRoot") ?: "../..").absoluteFile

    fun file(path: String) = File(root, path)

    val keylmDir: File = File(System.getProperty("enclave.keylmDir") ?: File(root, "Vendor/KeyLM").path)

    fun requireKeyLM(name: String): File {
        val file = File(keylmDir, name)
        if (!file.isFile) {
            if (System.getenv("ENCLAVE_REQUIRE_KEYLM") == "1") throw AssertionError("没有 ${file.path}：先运行 scripts/fetch-logic-android.sh")
            Assume.assumeTrue("没有 ${file.path}，跳过（先运行 scripts/fetch-logic-android.sh）", false)
        }
        return file
    }
}
