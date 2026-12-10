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
import dev.branchreview.core.rememberCollapsed
import dev.branchreview.core.selectionAfterHiding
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

    /** What [KeepCollapsed] carries over a rebuild: the selection, and the rows there were from top to bottom. */
    private class Selection(val selected: List<Any>, val rows: List<Any>)

    /**
     * Keeps the collapsed nodes and the selection over a rebuild, so the diff tab stays on the
     * file it shows. When the selected rows are gone - ticked with "Hide Reviewed" on - the
     * selection moves to the next row instead, and the diff tab follows it.
     *
     * The collapsed nodes live in [memory] and not in the state, so that a folder that disappears
     * for a while - all its files hidden - is still collapsed when it comes back.
     */
    private inner class KeepCollapsed(private val memory: TreeMemory?) : ChangesTree.TreeStateStrategy<Selection> {
        override fun saveState(tree: ChangesTree): Selection {
            // The tree may still show another review; its folders say nothing about this one.
            if (memory == null || shownMemory !== memory) return Selection(emptyList(), emptyList())
            val expanded = ArrayList<Any>()
            val collapsed = ArrayList<Any>()
            val rows = ArrayList<Any>()
            collectState(tree.root, false, expanded, collapsed, rows)
            memory.collapsed = rememberCollapsed(memory.collapsed, expanded, collapsed)
            return Selection(VcsTreeModelData.selected(tree).userObjects(), rows)
        }

        override fun restoreState(tree: ChangesTree, state: Selection, scrollToSelection: Boolean) {
            shownMemory = memory
            // Not resetTreeState(): made for the Commit window, it also collapses the folders
            // without a ticked file and moves the selection - and the diff tab that follows it -
            // to the first ticked file. And not TreeUtil.expandAll(): it may finish later, after
            // the folders were collapsed here.
            applyState(tree.root, false, memory?.collapsed.orEmpty())
            if (state.selected.isEmpty()) return

            val present = HashSet(VcsTreeModelData.all(tree).userObjects())
            val kept = state.selected.filter { it in present }
            // The rows were collected from expanded folders only, so the next one is never inside
            // a collapsed folder and selecting it expands nothing.
            val select = kept.ifEmpty {
                listOfNotNull(selectionAfterHiding(state.rows, state.selected) { it in present })
            }
            if (select.isNotEmpty()) tree.setSelectedChanges(select)
        }
    }

    /**
     * Sorts the nodes with children the user can see into [expanded] and [collapsed], and lists
     * the files that can be seen, from top to bottom, in [rows].
     */
    private fun collectState(
        node: ChangesBrowserNode<*>,
        inUncommitted: Boolean,
        expanded: MutableList<Any>,
        collapsed: MutableList<Any>,
        rows: MutableList<Any>,
    ) {
        for (child in node.children()) {
            if (child !is ChangesBrowserNode<*>) continue
            if (child.isLeaf) {
                child.userObject?.let { rows += it }
                continue
            }
            val uncommitted = inUncommitted || child.userObject === UncommittedTag
            val key = nodeKey(child, uncommitted) ?: continue
            if (isExpanded(TreePath(child.path))) {
                expanded += key
                collectState(child, uncommitted, expanded, collapsed, rows)
            } else {
                // What is inside cannot be seen, so it cannot have been changed either.
                collapsed += key
            }
        }
    }

    /**
     * Expands every node of a new model except the [remembered] ones. Children first: changing a
     * node inside a collapsed one expands its parents again.
     */
    private fun applyState(node: ChangesBrowserNode<*>, inUncommitted: Boolean, remembered: Set<Any>) {
        for (child in node.children()) {
            if (child !is ChangesBrowserNode<*> || child.isLeaf) continue
            val uncommitted = inUncommitted || child.userObject === UncommittedTag
            applyState(child, uncommitted, remembered)
            val path = TreePath(child.path)
            if (nodeKey(child, uncommitted) in remembered) collapsePath(path) else expandPath(path)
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
