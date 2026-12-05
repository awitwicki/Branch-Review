package dev.branchreview.ui

import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.changes.Change
import com.intellij.openapi.vcs.changes.ui.AsyncChangesTree
import com.intellij.openapi.vcs.changes.ui.AsyncChangesTreeModel
import com.intellij.openapi.vcs.changes.ui.ChangesBrowserNode
import com.intellij.openapi.vcs.changes.ui.ChangesGroupingPolicyFactory
import com.intellij.openapi.vcs.changes.ui.SimpleAsyncChangesTreeModel
import com.intellij.openapi.vcs.changes.ui.TagChangesBrowserNode
import com.intellij.openapi.vcs.changes.ui.TreeModelBuilder
import com.intellij.ui.SimpleTextAttributes
import dev.branchreview.ide.BranchReviewBundle
import javax.swing.tree.DefaultTreeModel

/**
 * The platform's changes tree (the one used by the Commit window) showing the files of a review.
 *
 * Committed files have checkboxes. Uncommitted files, when shown, live in their own group on top
 * and have none.
 */
class ReviewChangesTree(project: Project) : AsyncChangesTree(project, true, false) {
    @Volatile private var committed: List<Change> = emptyList()
    @Volatile private var uncommitted: List<Change> = emptyList()
    private var treeModelSource: AsyncChangesTreeModel? = null

    override val changesTreeModel: AsyncChangesTreeModel
        get() = treeModelSource
            ?: SimpleAsyncChangesTreeModel.create { grouping -> buildModel(grouping) }.also { treeModelSource = it }

    fun setData(committed: List<Change>, uncommitted: List<Change>) {
        this.committed = committed
        this.uncommitted = uncommitted
        rebuildTree()
    }

    fun isUncommitted(change: Change): Boolean = uncommitted.any { it === change }

    /** The group header of an uncommitted change; `null` for a file of the review. */
    fun groupTag(change: Change): ChangesBrowserNode.Tag? = if (isUncommitted(change)) UncommittedTag else null

    private fun buildModel(grouping: ChangesGroupingPolicyFactory): DefaultTreeModel {
        val committed = committed
        val uncommitted = uncommitted
        val builder = TreeModelBuilder(project, grouping)
        if (uncommitted.isEmpty()) {
            builder.setChanges(committed, null)
        } else {
            val uncommittedNode = GroupNode(UncommittedTag, 0)
            builder.insertSubtreeRoot(uncommittedNode)
            builder.insertChanges(uncommitted, uncommittedNode)
            val branchNode = GroupNode(BranchTag, 1)
            builder.insertSubtreeRoot(branchNode)
            builder.insertChanges(committed, branchNode)
        }
        return builder.build()
    }

    override fun isInclusionVisible(node: ChangesBrowserNode<*>): Boolean {
        var current: ChangesBrowserNode<*>? = node
        while (current != null) {
            if (current.userObject === UncommittedTag) return false
            current = current.parent
        }
        return super.isInclusionVisible(node)
    }

    private object UncommittedTag : ChangesBrowserNode.Tag {
        override fun toString(): String = BranchReviewBundle.message("review.group.uncommitted")
    }

    private object BranchTag : ChangesBrowserNode.Tag {
        override fun toString(): String = BranchReviewBundle.message("review.group.branch")
    }

    /** A group header with a fixed position, so "Uncommitted changes" always comes first. */
    private class GroupNode(tag: ChangesBrowserNode.Tag, private val order: Int) :
        TagChangesBrowserNode(tag, SimpleTextAttributes.REGULAR_ATTRIBUTES, true) {
        override fun getSortWeight(): Int = order
    }
}
