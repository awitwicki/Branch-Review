package dev.branchreview.core.git

import dev.branchreview.core.BranchDiff
import dev.branchreview.core.ChangedFile

/** Computes what a branch changed since it forked from its target. Never touches the working tree. */
object BranchDiffLoader {
    fun load(git: GitRunner, source: String, target: String): BranchDiff {
        val head = resolveBranch(git, source)
        val targetHead = resolveBranch(git, target)
        val mergeBase = try {
            git.run(listOf("merge-base", targetHead, head)).trim()
        } catch (e: GitException) {
            ""
        }
        if (mergeBase.isEmpty()) throw NoMergeBaseException(source, target)

        val raw = RawDiffParser.parse(
            git.run(listOf("diff", "--raw", "-z", "--no-abbrev", "-M", mergeBase, head, "--")),
        )
        val stats = NumstatParser.parse(
            git.run(listOf("diff", "--numstat", "-z", "-M", mergeBase, head, "--")),
        ).associateBy { it.path }

        val files = raw.map { entry ->
            val stat = stats[entry.path]
            ChangedFile(
                path = entry.path,
                oldPath = entry.oldPath,
                kind = entry.kind,
                oldBlob = entry.oldBlob,
                newBlob = entry.newBlob,
                added = stat?.added ?: 0,
                deleted = stat?.deleted ?: 0,
                binary = stat?.binary ?: false,
            )
        }.sortedBy { it.path }
        return BranchDiff(mergeBase, head, files)
    }

    fun localBranches(git: GitRunner): Set<String> =
        // Not %(refname:short): that prints "heads/x" when a tag or remote ref is also called "x".
        git.run(listOf("for-each-ref", "--format=%(refname:lstrip=2)", "refs/heads"))
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()

    private fun resolveBranch(git: GitRunner, branch: String): String {
        val sha = try {
            git.run(listOf("rev-parse", "--verify", "--quiet", "refs/heads/$branch^{commit}")).trim()
        } catch (e: GitException) {
            ""
        }
        if (sha.isEmpty()) throw BranchNotFoundException(branch)
        return sha
    }
}
