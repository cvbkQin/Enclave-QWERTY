package cn.enclavekb.enclave.backup

import cn.enclavekb.enclave.engine.LibrimeEngine
import cn.enclavekb.enclave.rime.RimeDeployer
import cn.enclavekb.enclave.rime.RimePaths
import cn.enclavekb.enclave.rime.RimeRuntime
import java.io.File
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import kotlinx.coroutines.withContext

/**
 * 学到的词（拼音学习记录，librime 的用户词库 enclave.userdb）：借 librime 的同步功能导出、导入，
 * 和 iOS `App/Backup/Backup.swift` 的 LearnedWords 同一个做法，快照（*.userdb.txt 的文本）两边通用。
 *
 * 和 iOS 不同的地方：安卓上主 App 和键盘在同一个进程、共用一个引擎线程（[RimeRuntime]），不用 iOS 那套查锁、原子交换。
 * 做法是在引擎线程上先停掉引擎（键盘的会话下次按键时重建，和重新部署一样），在副本目录里同步，
 * 导入时确认合并好了再把副本换上；没成功时正式词库一点没动。整个过程和部署互斥（[RimeDeployer.exclusive]），
 * 免得部署正在重写共享目录时同步。
 *
 * 同步目录（副本里的 sync/）每次都是新的，只放这一次要合并的快照：留着旧快照的话，下次同步会把删掉的词又合并回来。
 */
object LearnedWords {
    const val DICT_NAME = "enclave"
    private const val SNAPSHOT = "$DICT_NAME.userdb.txt"
    private const val USERDB = "$DICT_NAME.userdb"
    private const val IMPORT_FOLDER = "backup"

    /** librime 的同步（sync_user_data）：共享目录、用户目录、要先建好用户词库的方案（null 不建）。测试可以换掉。 */
    var sync: (shared: String, user: String, ensureSchema: String?) -> Boolean = { shared, user, schema ->
        (RimeRuntime.engine as? LibrimeEngine)?.syncUserData(shared, user, null, schema) ?: false
    }

    /** 导出现在学到的词；没打过字是空字符串，词库还没部署好、或引擎没导出来时为 null。 */
    suspend fun snapshot(deployer: RimeDeployer): String? = deployer.exclusive {
        if (!deployer.isUsable) return@exclusive null
        withContext(RimeRuntime.dispatcher) {
            RimeRuntime.stop()
            exportIn(deployer.paths)
        }
    }

    /**
     * 把备份里的快照合并进来（两边都有的词取权重大的）；replace 时从空库开始，合并完整个换掉现有的。
     * 返回换上的词库导出的快照（用来数词）。任何一步不成（没部署、同步失败、合并完一个词都没有），正式词库都不动，返回 null。
     * existingCount：合并时原来有几个词（替换时传 0）。
     */
    suspend fun import(deployer: RimeDeployer, text: String, replace: Boolean, existingCount: Int = 0): String? = deployer.exclusive {
        if (!deployer.isUsable) return@exclusive null
        withContext(RimeRuntime.dispatcher) {
            RimeRuntime.stop()
            importIn(deployer.paths, text, replace, existingCount)
        }
    }

    /**
     * 清除学习记录（隐私页，iOS bug #30）：和导出、恢复一样先拿部署锁、在引擎线程上停掉引擎（键盘这时开着的词库随之关上，
     * 下一个键重建会话、建空库），再删。恢复中途被杀留下的副本目录（里面是一整份学到的词）一起删，清完不留旧词。
     */
    suspend fun clear(deployer: RimeDeployer) = deployer.exclusive {
        withContext(RimeRuntime.dispatcher) {
            RimeRuntime.stop()
            clearIn(deployer.paths)
        }
    }

    /** 删用户目录里的 *.userdb（含换词库时留下的 .enclave.userdb.old）和副本目录（不碰引擎线程和部署锁，测试直接调）。 */
    internal fun clearIn(paths: RimePaths) {
        deleteNoFollow(File(paths.user.parentFile, "learned-work"))
        paths.user.listFiles()?.filter { ".userdb" in it.name }?.forEach { deleteNoFollow(it) }
    }

    /** 导出（不碰引擎线程和部署锁，测试直接调）。 */
    internal fun exportIn(paths: RimePaths): String? {
        val hadUserdb = File(paths.user, USERDB).exists()
        return withWork(paths, includeExisting = true) { user ->
            if (!sync(paths.shared.path, user.path, null)) return@withWork null
            // 没打过字（没有用户词库）是空的；有词库却没导出来，说明没打开。
            ownSnapshot(user) ?: if (hadUserdb) null else ""
        }
    }

    /** 导入（不碰引擎线程和部署锁，测试直接调）。 */
    internal fun importIn(paths: RimePaths, text: String, replace: Boolean, existingCount: Int): String? =
        withWork(paths, includeExisting = !replace) { user ->
            val folder = File(user, "sync/$IMPORT_FOLDER").apply { mkdirs() }
            File(folder, SNAPSHOT).writeText(text)
            // 带上方案：没有用户词库（替换、或没打过字）时 librime 先建一个空的，才合并得进去。
            if (!sync(paths.shared.path, user.path, RimeRuntime.SCHEMA_ID)) return@withWork null
            // 同步合并完会把副本导出到本机的文件夹，在换上之前先数：备份里有词、或原来有词，合并完却一个都没有，
            // 说明没合并进去（同步照样返回成功），不换上。
            val merged = ownSnapshot(user) ?: return@withWork null
            if (BackupFormat.learnedCount(merged) == 0 && (BackupFormat.learnedCount(text) > 0 || existingCount > 0)) return@withWork null
            if (install(File(user, USERDB), File(paths.user, USERDB))) merged else null
        }

    /**
     * 建副本的用户目录（rime/learned-work/user，和正式词库同一个分区，换上时能直接改名）：
     * 编译好的词库（build）和整句模型链接过去（只读），设备号复制一份，includeExisting 时把现在的词库复制进来。
     * 做完（不管成没成）整个删掉。
     */
    private fun <T> withWork(paths: RimePaths, includeExisting: Boolean, block: (File) -> T?): T? {
        val root = File(paths.user.parentFile, "learned-work")
        deleteNoFollow(root)
        val user = File(root, "user")
        return try {
            user.mkdirs()
            for (name in paths.user.list().orEmpty()) {
                if (name == "build" || name.endsWith(".gram")) {
                    Files.createSymbolicLink(File(user, name).toPath(), File(paths.user, name).canonicalFile.toPath())
                }
            }
            File(paths.user, "installation.yaml").takeIf { it.isFile }?.copyTo(File(user, "installation.yaml"))
            val source = File(paths.user, USERDB)
            if (includeExisting && source.isDirectory) {
                val copy = File(user, USERDB).apply { mkdirs() }
                // 不带 LOCK：librime 打开副本时会自己建。
                source.listFiles().orEmpty().filter { it.name != "LOCK" }.forEach { it.copyRecursively(File(copy, it.name)) }
            }
            block(user)
        } catch (_: Exception) {
            null
        } finally {
            deleteNoFollow(root)
        }
    }

    /**
     * 删掉副本目录，不跟着符号链接走：副本里的 build、*.gram 是链到正式目录的，
     * Kotlin 的 deleteRecursively 会跟进去把正式的编译好的词库删光（设备测试抓到过，打字没有候选）。
     */
    internal fun deleteNoFollow(root: File) {
        val path = root.toPath()
        if (!Files.exists(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return
        runCatching {
            Files.walkFileTree(
                path,
                object : SimpleFileVisitor<Path>() {
                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        Files.delete(file)
                        return FileVisitResult.CONTINUE
                    }

                    override fun postVisitDirectory(dir: Path, exc: java.io.IOException?): FileVisitResult {
                        Files.delete(dir)
                        return FileVisitResult.CONTINUE
                    }
                },
            )
        }
    }

    /** 同步完以后 librime 导出的本机快照（sync/<installation_id>/enclave.userdb.txt）；放进去合并的那个文件夹不算。 */
    private fun ownSnapshot(user: File): String? =
        File(user, "sync").listFiles().orEmpty()
            .filter { it.name != IMPORT_FOLDER }
            .map { File(it, SNAPSHOT) }
            .firstOrNull { it.isFile }
            ?.readText()

    /** 把副本里合并好的词库换成正式的：旧的先改名放一边，新的改过去，成了再删旧的；新的改不过去就把旧的改回来。 */
    private fun install(merged: File, target: File): Boolean {
        if (!merged.isDirectory) return false
        val old = File(target.parentFile, ".$USERDB.old")
        old.deleteRecursively()
        File(merged, "LOCK").delete()
        val hadTarget = target.exists()
        if (hadTarget && !target.renameTo(old)) return false
        if (!merged.renameTo(target)) {
            if (hadTarget) old.renameTo(target)
            return false
        }
        old.deleteRecursively()
        return true
    }
}
