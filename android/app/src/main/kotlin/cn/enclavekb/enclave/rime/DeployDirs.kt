package cn.enclavekb.enclave.rime

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.FileVisitResult
import java.nio.file.attribute.BasicFileAttributes

/**
 * 词库部署用的目录（07-6）。正在用的是 shared/（方案和词库）、user/build/（编译结果）和 deployed_version.txt；
 * 重新部署时另开一个 next-<id>/，拷贝、打补丁、编译都在里面做，键盘照旧用正在用的那份。
 * 编好了在引擎线程上一下子换进来（[swapIn]），换下来的放进 old-<id>/ 再删。
 *
 * 换到一半进程被杀：swapping 文件记着这次的 id 和版本，下次 [recover] 按它把换下来的挪回去，旧版本照用；
 * 版本文件已经写成新的（只差删 swapping）就算换完了。用户目录里学到的词（userdb）、常用词短语表一直不动。
 */
class DeployDirs(val root: File) {
    val shared = File(root, "shared")
    val user = File(root, "user")
    val stamp = File(root, "deployed_version.txt")
    private val swapping = File(root, "swapping")

    /** 一次部署的临时目录：next-<id>/shared 是要换上的方案和词库，next-<id>/user 只给编译用（编译结果在它的 build/）。 */
    class Run(val id: String, val dir: File) {
        val shared = File(dir, "shared")
        val user = File(dir, "user")
        val build = File(user, "build")

        /** 编出了全键盘方案（iOS 也是看这个文件判断编译成没成）。 */
        val built: Boolean get() = File(build, "${RimeRuntime.SCHEMA_ID}.schema.yaml").isFile
    }

    /**
     * 开一次部署：建好空的 next-<id>/。正在用的 installation.yaml 拷一份过去，编译时 librime 不另生成一个新的安装 id
     * （同步学到的词按这个 id 分文件夹）。
     */
    fun newRun(id: String): Run {
        val run = Run(id, File(root, "next-$id"))
        deleteNoFollow(run.dir)
        run.shared.mkdirs()
        run.user.mkdirs()
        File(user, INSTALLATION).takeIf { it.isFile }?.copyTo(File(run.user, INSTALLATION), overwrite = true)
        return run
    }

    /**
     * 把编好的换上（引擎线程上、引擎停着时调用）：user/build 和 shared 各挪一次（同一个分区里改名，瞬间完成），
     * 最后写版本文件。换下来的放在 old-<id>/，[cleanUp] 再删。
     */
    fun swapIn(run: Run, version: String) {
        val old = File(root, "old-${run.id}")
        deleteNoFollow(old)
        old.mkdirs()
        user.mkdirs()
        writeAtomic(swapping, "${run.id}\n$version")
        val build = File(user, "build")
        if (build.exists()) move(build, File(old, "build"))
        move(run.build, build)
        if (shared.exists()) move(shared, File(old, "shared"))
        move(run.shared, shared)
        // 第一次部署时用户目录里还没有 installation.yaml：用编译时 librime 生成的那份。
        val installation = File(user, INSTALLATION)
        val generated = File(run.user, INSTALLATION)
        if (!installation.exists() && generated.isFile) move(generated, installation)
        writeAtomic(stamp, version)
        swapping.delete()
    }

    /**
     * 进程启动、每次部署前调用：上次换到一半被杀的退回去（或者认下已经换完的），再删掉没用完的临时目录。
     * 只能在没有部署进行时调用（部署的锁里，或进程刚启动时）。
     */
    fun recover() {
        rollBack()
        deleteLeftovers()
    }

    /** 上次换到一半被杀：换下来的挪回去，或者认下已经换完的。只有几次改名，进程启动时同步做（键盘读目录之前）。 */
    fun rollBack() {
        if (swapping.exists()) {
            val (id, version) = swapping.readText().lines().let { it.getOrElse(0) { "" } to it.getOrElse(1) { "" } }
            val old = File(root, "old-$id")
            val finished = runCatching { stamp.readText().trim() }.getOrNull() == version
            if (!finished && id.isNotEmpty() && old.isDirectory) {
                // 换下来的挪回去：新的那份（可能只换了一半）删掉。版本文件还是旧的，和挪回来的一致。
                for (name in listOf("build", "shared")) {
                    val saved = File(old, name)
                    if (!saved.exists()) continue
                    val live = if (name == "build") File(user, "build") else shared
                    deleteNoFollow(live)
                    move(saved, live)
                }
            }
            swapping.delete()
        }
    }

    /** 删掉没用完的临时目录（next-*、old-*），可能有几十 MB，放后台做。 */
    fun deleteLeftovers() {
        root.listFiles().orEmpty()
            .filter { it.name.startsWith("next-") || it.name.startsWith("old-") }
            .forEach(::deleteNoFollow)
    }

    /** 删掉这次部署的临时目录和换下来的旧版本。 */
    fun cleanUp(run: Run?) {
        run?.let { deleteNoFollow(it.dir) }
        run?.let { deleteNoFollow(File(root, "old-${it.id}")) }
    }

    private fun move(from: File, to: File) {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE)
    }

    private fun writeAtomic(file: File, text: String) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text)
        move(tmp, file)
    }

    companion object {
        private const val INSTALLATION = "installation.yaml"

        /**
         * 删目录但不跟进符号链接（学到的词的工作目录里有链到正式目录的链接，Kotlin 的 deleteRecursively 会跟进去删）。
         */
        fun deleteNoFollow(root: File) {
            val path = root.toPath()
            if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return
            try {
                Files.walkFileTree(
                    path,
                    object : SimpleFileVisitor<Path>() {
                        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                            Files.delete(file)
                            return FileVisitResult.CONTINUE
                        }

                        override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                            Files.delete(dir)
                            return FileVisitResult.CONTINUE
                        }
                    },
                )
            } catch (_: IOException) {
                // 删不干净的下次 recover 再删。
            }
        }
    }
}
