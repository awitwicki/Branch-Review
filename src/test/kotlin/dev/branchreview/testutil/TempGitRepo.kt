package dev.branchreview.testutil

import dev.branchreview.core.git.GitException
import dev.branchreview.core.git.GitRunner
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** A real git repository in a temporary directory, driven through the `git` executable. */
class TempGitRepo(val root: Path) {
    val runner: GitRunner = GitRunner { args -> exec(root, args) }

    init {
        Files.createDirectories(root)
        git("init", "-q", "-b", "main")
        git("config", "user.name", "Test")
        git("config", "user.email", "test@example.com")
        git("config", "commit.gpgsign", "false")
        git("config", "core.autocrlf", "false")
    }

    fun git(vararg args: String): String = exec(root, args.toList()).trim()

    fun write(path: String, text: String) = writeBytes(path, text.toByteArray())

    fun writeBytes(path: String, bytes: ByteArray) {
        val file = root.resolve(path)
        Files.createDirectories(file.parent)
        Files.write(file, bytes)
    }

    fun commitAll(message: String): String {
        git("add", "-A")
        git("commit", "-q", "--allow-empty", "-m", message)
        return git("rev-parse", "HEAD")
    }

    companion object {
        fun exec(dir: Path, args: List<String>): String {
            val process = ProcessBuilder(listOf("git", "-c", "core.quotepath=false") + args)
                .directory(dir.toFile())
                .redirectErrorStream(false)
                .start()
            val out = process.inputStream.readBytes().toString(Charsets.UTF_8)
            val err = process.errorStream.readBytes().toString(Charsets.UTF_8)
            if (!process.waitFor(30, TimeUnit.SECONDS)) throw GitException("git ${args.joinToString(" ")} timed out")
            if (process.exitValue() != 0) throw GitException(err.ifBlank { "git ${args.joinToString(" ")} failed" })
            return out
        }
    }
}
