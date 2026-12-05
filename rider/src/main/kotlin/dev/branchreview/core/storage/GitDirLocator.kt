package dev.branchreview.core.storage

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/** Finds the git directory shared by all working trees of a repository. */
object GitDirLocator {
    private const val GITDIR_PREFIX = "gitdir:"

    /**
     * Common git directory for a working tree root, or `null` if there is none.
     *
     * - `.git` is a directory: that directory.
     * - `.git` is a file (linked worktree, submodule): follow its `gitdir:` line, then the
     *   `commondir` file inside it if present (linked worktrees have one, submodules do not).
     */
    fun commonDir(workTreeRoot: Path): Path? {
        val dotGit = workTreeRoot.resolve(".git")
        return try {
            when {
                Files.isDirectory(dotGit) -> dotGit.normalize()
                Files.isRegularFile(dotGit) -> fromGitFile(workTreeRoot, dotGit)
                else -> null
            }
        } catch (e: IOException) {
            null
        }
    }

    private fun fromGitFile(workTreeRoot: Path, dotGit: Path): Path? {
        val line = Files.readAllLines(dotGit).firstOrNull { it.startsWith(GITDIR_PREFIX) } ?: return null
        val gitDir = workTreeRoot.resolve(line.removePrefix(GITDIR_PREFIX).trim()).normalize()
        // The `.git` file is part of the project and may point anywhere; only accept a real git directory.
        if (!isGitDir(gitDir)) return null

        val commonDirFile = gitDir.resolve("commondir")
        if (!Files.isRegularFile(commonDirFile)) return gitDir
        val common = gitDir.resolve(Files.readString(commonDirFile).trim()).normalize()
        return if (isGitDir(common)) common else gitDir
    }

    private fun isGitDir(dir: Path): Boolean = Files.isDirectory(dir) && Files.isRegularFile(dir.resolve("HEAD"))
}
