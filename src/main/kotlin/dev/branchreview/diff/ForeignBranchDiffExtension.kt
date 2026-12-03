package dev.branchreview.diff

import com.intellij.diff.DiffContext
import com.intellij.diff.DiffExtension
import com.intellij.diff.FrameDiffTool
import com.intellij.diff.requests.DiffRequest
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.IdeActions

/** Puts [SwitchBranchHintAction] on the "Jump to Source" shortcut of diffs opened from a review. */
class ForeignBranchDiffExtension : DiffExtension() {
    override fun onViewerCreated(viewer: FrameDiffTool.DiffViewer, context: DiffContext, request: DiffRequest) {
        val info = request.getUserData(ReviewDiff.FOREIGN_BRANCH) ?: return
        val jumpToSource = ActionManager.getInstance().getAction(IdeActions.ACTION_EDIT_SOURCE) ?: return
        SwitchBranchHintAction(info).registerCustomShortcutSet(jumpToSource.shortcutSet, viewer.component, viewer)
    }
}
