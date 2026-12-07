package cn.enclavekb.enclave.engine

import android.content.res.AssetManager
import java.io.File

/**
 * APK 里的拼音数据（assets/rime/，由 scripts/fetch-rime-android.sh 生成）和私有目录里的部署位置。
 *
 * - shared：从 assets 拷出来的方案和词典源文件，部署结果放在 user/build 里（librime 的 staging_dir 默认值）。
 * - user：用户词库、installation.yaml 和部署结果。
 *
 * assets 里的 data_version.txt 变了（换了词库或方案）就整个重新拷一遍，拷完要重新部署。
 */
class RimeData(root: File) {
    val sharedDir = File(root, "shared")
    val userDir = File(root, "user")

    /** 私有目录里那份数据的版本，没拷过时为 null。 */
    val installedVersion: String?
        get() = File(sharedDir, VERSION_FILE).takeIf { it.isFile }?.readText()?.trim()

    /** 部署成功后记下的数据版本；和 installedVersion 一样才算部署好了。 */
    val deployedVersion: String?
        get() = File(userDir, DEPLOYED_FILE).takeIf { it.isFile }?.readText()?.trim()

    val isDeployed: Boolean
        get() = installedVersion != null && installedVersion == deployedVersion

    /** assets 里的版本和已拷出的不一样（或者没拷过）时拷一遍，返回是否拷了。 */
    fun installIfNeeded(assets: AssetManager, assetDir: String = ASSET_DIR): Boolean {
        val bundled = assets.open("$assetDir/$VERSION_FILE").use { it.reader().readText().trim() }
        if (bundled == installedVersion) return false
        sharedDir.deleteRecursively()
        sharedDir.mkdirs()
        val files = assets.open("$assetDir/$FILE_LIST").use { stream ->
            stream.reader().readLines().map { it.trim() }.filter { it.isNotEmpty() }
        }
        for (path in files) {
            require(!path.startsWith("/") && ".." !in path.split('/')) { "不合法的路径：$path" }
            val target = File(sharedDir, path)
            target.parentFile?.mkdirs()
            assets.open("$assetDir/$path").use { input -> target.outputStream().use { input.copyTo(it) } }
        }
        // 版本文件最后写：中途被杀掉的话下次还会重拷。
        File(sharedDir, VERSION_FILE).writeText(bundled)
        return true
    }

    /** 部署（编译词库），阻塞到完成；成功后记下数据版本。只在主 App 里调用。 */
    fun deploy(engine: RimeEngine, logDir: String? = null): Boolean {
        userDir.mkdirs()
        val ok = engine.deploy(sharedDir.path, userDir.path, logDir)
        if (ok) {
            installedVersion?.let { File(userDir, DEPLOYED_FILE).writeText(it) }
        }
        return ok
    }

    companion object {
        const val ASSET_DIR = "rime"
        const val VERSION_FILE = "data_version.txt"
        const val FILE_LIST = "files.txt"
        private const val DEPLOYED_FILE = "deployed_version.txt"
    }
}
