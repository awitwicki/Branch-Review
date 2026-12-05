package dev.branchreview.ide

import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.FileStatus
import com.intellij.openapi.vcs.changes.Change
import com.intellij.openapi.vfs.VirtualFile
import dev.branchreview.core.BranchDiff
import dev.branchreview.core.ChangeKind
import dev.branchreview.core.ChangedFile
import git4idea.GitContentRevision
import git4idea.GitRevisionNumber

/** Turns a [ChangedFile] into the platform's [Change], so the standard tree and diff viewer can show it. */
object ChangeFactory {
    fun create(project: Project, root: VirtualFile, diff: BranchDiff, file: ChangedFile): Change {
        val before = if (file.kind == ChangeKind.ADDED) null else GitContentRevision.createRevision(
            GitContentRevision.createPath(root, file.oldPath?.takeIf { file.kind == ChangeKind.RENAMED } ?: file.path),
            GitRevisionNumber(diff.mergeBase),
            project,
        )
        val after = if (file.kind == ChangeKind.DELETED) null else GitContentRevision.createRevision(
            GitContentRevision.createPath(root, file.path),
            GitRevisionNumber(diff.head),
            project,
        )
        val status = when (file.kind) {
            ChangeKind.ADDED, ChangeKind.COPIED -> FileStatus.ADDED
            ChangeKind.DELETED -> FileStatus.DELETED
            else -> FileStatus.MODIFIED
        }
        return Change(before, after, status)
    }
}
