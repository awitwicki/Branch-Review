package dev.branchreview.diff

import com.intellij.diff.util.DiffUserDataKeys
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.vcs.changes.Change
import com.intellij.openapi.vcs.changes.actions.diff.ShowDiffAction
import com.intellij.openapi.vcs.changes.actions.diff.ShowDiffContext
import com.intellij.openapi.vfs.VirtualFile
import dev.branchreview.ide.LoadedReview

/** Attached to every diff of committed review changes: which branch the shown content belongs to. */
data class ForeignBranchInfo(val root: VirtualFile, val branch: String)

object ReviewDiff {
    val FOREIGN_BRANCH: Key<ForeignBranchInfo> = Key.create("dev.branchreview.foreignBranch")

    /** Opens the standard diff for [changes], starting at [index]; the other changes are reachable with next/previous. */
    fun show(project: Project, review: LoadedReview, changes: List<Change>, index: Int, uncommitted: Boolean) {
        val context = ShowDiffContext()
        if (!uncommitted) {
            // "Jump to Source" opens the local file, which is the right one only while the review's
            // branch is checked out - and that can change while the diff stays open. So the built-in
            // action is always disabled here and ForeignBranchDiffExtension puts our own on the same
            // shortcut: it checks the branch at the moment of the key press.
            val info = ForeignBranchInfo(review.id.root, review.id.source)
            for (change in changes) {
                context.putChangeContext(change, DiffUserDataKeys.GO_TO_SOURCE_DISABLE, true)
                context.putChangeContext(change, FOREIGN_BRANCH, info)
            }
        }
        ShowDiffAction.showDiffForChange(project, changes, index, context)
    }
}
