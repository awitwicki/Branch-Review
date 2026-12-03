package dev.branchreview.core.storage

import dev.branchreview.testutil.TempGitRepo
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class GitDirLocatorTest {
    @TempDir
    lateinit var dir: Path

    @Test
    fun `plain repository`() {
        val repo = TempGitRepo(dir.resolve("repo"))
        assertEquals(repo.root.resolve(".git").toRealPath(), GitDirLocator.commonDir(repo.root)!!.toRealPath())
    }

    @Test
    fun `linked worktree resolves to the main git dir`() {
        val repo = TempGitRepo(dir.resolve("repo"))
        repo.write("a.txt", "a\n")
        repo.commitAll("init")
        val worktree = dir.resolve("wt")
        repo.git("worktree", "add", "-q", worktree.toString(), "-b", "wt-branch")

        assertTrue(Files.isRegularFile(worktree.resolve(".git")))
        assertEquals(
            GitDirLocator.commonDir(repo.root)!!.toRealPath(),
            GitDirLocator.commonDir(worktree)!!.toRealPath(),
        )
    }

    @Test
    fun `gitdir file with a relative path`() {
        val real = Files.createDirectories(dir.resolve("real.git"))
        Files.writeString(real.resolve("HEAD"), "ref: refs/heads/main\n")
        val work = Files.createDirectories(dir.resolve("work"))
        Files.writeString(work.resolve(".git"), "gitdir: ../real.git\n")
        assertEquals(real.toRealPath(), GitDirLocator.commonDir(work)!!.toRealPath())
    }

    @Test
    fun `gitdir file pointing at a directory that is not a git dir`() {
        Files.createDirectories(dir.resolve("documents"))
        val work = Files.createDirectories(dir.resolve("work"))
        Files.writeString(work.resolve(".git"), "gitdir: ../documents\n")
        assertNull(GitDirLocator.commonDir(work))
    }

    @Test
    fun `no git entry`() {
        assertNull(GitDirLocator.commonDir(Files.createDirectories(dir.resolve("plain"))))
    }

    @Test
    fun `unreadable gitdir file`() {
        val work = Files.createDirectories(dir.resolve("work"))
        Files.writeString(work.resolve(".git"), "something else\n")
        assertNull(GitDirLocator.commonDir(work))
    }
}
