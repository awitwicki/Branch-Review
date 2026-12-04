package dev.branchreview.diff

import com.intellij.diff.chains.DiffRequestProducer
import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.changes.Change
import com.intellij.openapi.vcs.changes.ChangeViewDiffRequestProcessor
import com.intellij.openapi.vcs.changes.ui.ChangesBrowserNode
import com.intellij.openapi.vcs.changes.ui.ChangesTree
import com.intellij.openapi.vcs.changes.ui.ChangesTreeDiffPreviewHandler
import com.intellij.openapi.vcs.changes.ui.TreeHandlerEditorDiffPreview
import com.intellij.openapi.vcs.changes.ui.VcsTreeModelData
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.util.containers.JBIterable
import com.intellij.util.ui.tree.TreeUtil
import dev.branchreview.ide.BranchReviewBundle

/**
 * The diff tab of an opened review. It is the platform's own preview, the one behind the Commit
 * window: a double click or Enter in the tree opens it, and while it stays open it follows the
 * selection in the tree.
 *
 * @param groupOf the group of an uncommitted change, `null` for a file of the review.
 * @param reviewBranch the branch of the review that is shown in the tree right now.
 */
class ReviewDiffPreview(
    tree: ChangesTree,
    groupOf: (Change) -> ChangesBrowserNode.Tag?,
    reviewBranch: () -> ReviewBranch?,
) : TreeHandlerEditorDiffPreview(tree, Handler(groupOf, reviewBranch)) {

    override fun getEditorTabName(wrapper: ChangeViewDiffRequestProcessor.Wrapper?): String {
        val file = wrapper?.presentableName ?: return BranchReviewBundle.message("diff.tab")
        return BranchReviewBundle.message("diff.tab.file", file)
    }

    override fun returnFocusToTree() {
        ToolWindowManager.getInstance(project).getToolWindow(TOOL_WINDOW_ID)?.activate(null)
    }

    private class Handler(
        private val groupOf: (Change) -> ChangesBrowserNode.Tag?,
        private val reviewBranch: () -> ReviewBranch?,
    ) : ChangesTreeDiffPreviewHandler() {

        override fun iterateSelectedChanges(tree: ChangesTree): JBIterable<ChangeViewDiffRequestProcessor.Wrapper> =
            collectWrappers(VcsTreeModelData.selected(tree))

        override fun iterateAllChanges(tree: ChangesTree): JBIterable<ChangeViewDiffRequestProcessor.Wrapper> =
            collectWrappers(VcsTreeModelData.all(tree))

        private fun collectWrappers(treeModelData: VcsTreeModelData): JBIterable<ChangeViewDiffRequestProcessor.Wrapper> {
            val branch = reviewBranch()
            return treeModelData.iterateUserObjects(Change::class.java).map { change ->
                val group = groupOf(change)
                // Uncommitted changes are the local files themselves; only files of the review need the guard.
                ReviewChangeWrapper(change, group, branch.takeIf { group == null })
            }
        }

        /** "Next file" in the diff stays inside the group it started in. */
        override fun iterateChangesFromSameGroup(
            tree: ChangesTree,
            change: ChangeViewDiffRequestProcessor.Wrapper,
        ): Iterable<ChangeViewDiffRequestProcessor.Wrapper> =
            iterateAllChanges(tree).filter { it.tag == change.tag }

        /** The same file can be in both groups, so the node is looked up within the right one. */
        override fun selectChange(tree: ChangesTree, change: ChangeViewDiffRequestProcessor.Wrapper) {
            val node = TreeUtil.treeNodeTraverser(tree.root).traverse()
                .filter(ChangesBrowserNode::class.java)
                .find { node ->
                    val candidate = node.userObject as? Change
                    candidate != null && candidate == change.userObject && groupOf(candidate) == change.tag
                } ?: return
            TreeUtil.selectPath(tree, TreeUtil.getPathFromRoot(node), false)
        }
    }

    private class ReviewChangeWrapper(
        change: Change,
        group: ChangesBrowserNode.Tag?,
        private val guardedBranch: ReviewBranch?,
    ) : ChangeViewDiffRequestProcessor.ChangeWrapper(change, group) {

        override fun createProducer(project: Project?): DiffRequestProducer? {
            val producer = super.createProducer(project) ?: return null
            return if (project != null && guardedBranch != null) {
                BranchGuardedProducer(project, producer, guardedBranch)
            } else {
                producer
            }
        }
    }

    private companion object {
        const val TOOL_WINDOW_ID = "Branch Review"
    }
}
