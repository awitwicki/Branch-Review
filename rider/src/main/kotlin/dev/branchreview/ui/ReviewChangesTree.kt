package dev.branchreview.ui

import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.changes.Change
import com.intellij.openapi.vcs.changes.ui.AsyncChangesTree
import com.intellij.openapi.vcs.changes.ui.AsyncChangesTreeModel
import com.intellij.openapi.vcs.changes.ui.ChangesBrowserNode
import com.intellij.openapi.vcs.changes.ui.ChangesGroupingPolicyFactory
import com.intellij.openapi.vcs.changes.ui.ChangesTree
import com.intellij.openapi.vcs.changes.ui.SimpleAsyncChangesTreeModel
import com.intellij.openapi.vcs.changes.ui.TagChangesBrowserNode
import com.intellij.openapi.vcs.changes.ui.TreeModelBuilder
import com.intellij.openapi.vcs.changes.ui.VcsTreeModelData
import com.intellij.ui.SimpleTextAttributes
import com.intellij.util.ui.tree.TreeUtil
import dev.branchreview.core.rememberCollapsed
import dev.branchreview.ide.BranchReviewBundle
import javax.swing.tree.DefaultTreeModel
import javax.swing.tree.TreePath

/** What the tree of one review remembers between its rebuilds: the folders and groups the user collapsed. */
class TreeMemory {
    internal var collapsed: Set<Any> = emptySet()
}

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

    /** The review whose files the tree shows right now; `null` while it shows none. */
    private var shownMemory: TreeMemory? = null

    /**
     * Shows these files. With a [memory] the folders the user collapsed stay collapsed: the
     * platform's default is to expand everything on every rebuild.
     */
    fun setData(committed: List<Change>, uncommitted: List<Change>, memory: TreeMemory? = null) {
        this.committed = committed
        this.uncommitted = uncommitted
        val strategy = KeepCollapsed(memory)
        // Also for the rebuilds the platform starts itself, such as a change of grouping.
        treeStateStrategy = strategy
        rebuildTree(strategy)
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

    /**
     * Keeps the collapsed nodes and the selection over a rebuild, so the diff tab stays on the
     * file it shows. The state is the selection; the
     * collapsed nodes live in [memory], so that a folder that disappears for a while - all its
     * files hidden - is still collapsed when it comes back.
     */
    private inner class KeepCollapsed(private val memory: TreeMemory?) : ChangesTree.TreeStateStrategy<List<Any>> {
        override fun saveState(tree: ChangesTree): List<Any> {
            // The tree may still show another review; its folders say nothing about this one.
            if (memory == null || shownMemory !== memory) return emptyList()
            val expanded = ArrayList<Any>()
            val collapsed = ArrayList<Any>()
            collectState(tree.root, false, expanded, collapsed)
            memory.collapsed = rememberCollapsed(memory.collapsed, expanded, collapsed)
            return VcsTreeModelData.selected(tree).userObjects()
        }

        override fun restoreState(tree: ChangesTree, state: List<Any>, scrollToSelection: Boolean) {
            shownMemory = memory
            // Not resetTreeState(): made for the Commit window, it also collapses the folders
            // without a ticked file and moves the selection - and the diff tab that follows it -
            // to the first ticked file.
            TreeUtil.expandAll(tree)
            if (memory != null) collapseRemembered(tree.root, false, memory.collapsed)
            if (state.isNotEmpty()) tree.setSelectedChanges(state)
        }
    }

    /** Sorts the nodes with children the user can see into [expanded] and [collapsed]. */
    private fun collectState(
        node: ChangesBrowserNode<*>,
        inUncommitted: Boolean,
        expanded: MutableList<Any>,
        collapsed: MutableList<Any>,
    ) {
        for (child in node.children()) {
            if (child !is ChangesBrowserNode<*> || child.isLeaf) continue
            val uncommitted = inUncommitted || child.userObject === UncommittedTag
            val key = nodeKey(child, uncommitted) ?: continue
            if (isExpanded(TreePath(child.path))) {
                expanded += key
                collectState(child, uncommitted, expanded, collapsed)
            } else {
                // What is inside cannot be seen, so it cannot have been changed either.
                collapsed += key
            }
        }
    }

    /** Children first: collapsing a node inside a collapsed one would expand its parents again. */
    private fun collapseRemembered(node: ChangesBrowserNode<*>, inUncommitted: Boolean, remembered: Set<Any>) {
        for (child in node.children()) {
            if (child !is ChangesBrowserNode<*> || child.isLeaf) continue
            val uncommitted = inUncommitted || child.userObject === UncommittedTag
            collapseRemembered(child, uncommitted, remembered)
            if (nodeKey(child, uncommitted) in remembered) collapsePath(TreePath(child.path))
        }
    }

    /**
     * A node is known by what it stands for - a folder, a module, a group - and not by its place
     * in the tree: the files of the review move under a group header when the first uncommitted
     * change appears.
     */
    private fun nodeKey(node: ChangesBrowserNode<*>, uncommitted: Boolean): Any? =
        node.userObject?.let { uncommitted to it }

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
