package dev.branchreview.diff

import com.intellij.diff.actions.impl.OpenInEditorAction
import com.intellij.diff.tools.util.DiffDataKeys
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.MessageType
import com.intellij.openapi.ui.popup.Balloon
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.util.text.StringUtil
import dev.branchreview.core.isCurrentBranch
import dev.branchreview.ide.BranchReviewBundle
import dev.branchreview.ide.BranchReviewService
import git4idea.branch.GitBrancher
import javax.swing.event.HyperlinkEvent

/**
 * "Jump to Source" for diffs opened from a review.
 *
 * While the review's branch is checked out it opens the local file at the same line, like the
 * built-in action. Otherwise the local file is another branch's version, so the action explains
 * that and offers to check the branch out. The checkout runs only when the user clicks the link - this
 * is the only place where the plugin can switch branches.
 */
class SwitchBranchHintAction(private val info: ForeignBranchInfo) :
    DumbAwareAction(BranchReviewBundle.message("diff.action.jump")) {

    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabled = e.project != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val currentBranch = BranchReviewService.getInstance(project).currentBranch(info.root)
        if (isCurrentBranch(info.branch, currentBranch)) {
            val navigatables = e.getData(DiffDataKeys.NAVIGATABLE_ARRAY) ?: return
            OpenInEditorAction.openEditor(project, navigatables, null)
            return
        }
        showHint(project, e, currentBranch)
    }

    private fun showHint(project: Project, e: AnActionEvent, currentBranch: String?) {
        val branch = StringUtil.escapeXmlEntities(info.branch)
        val text = if (currentBranch != null) {
            BranchReviewBundle.message("diff.hint.other.branch", branch, StringUtil.escapeXmlEntities(currentBranch))
        } else {
            BranchReviewBundle.message("diff.hint.detached", branch)
        }
        val link = BranchReviewBundle.message("diff.hint.checkout", branch)
        val html = "$text<br><a href=\"checkout\">$link</a>"

        var balloon: Balloon? = null
        balloon = JBPopupFactory.getInstance()
            .createHtmlTextBalloonBuilder(html, MessageType.WARNING) { event ->
                if (event.eventType == HyperlinkEvent.EventType.ACTIVATED) {
                    balloon?.hide()
                    checkout(project)
                }
            }
            .setHideOnClickOutside(true)
            .setHideOnKeyOutside(true)
            .setFadeoutTime(15_000)
            .createBalloon()
        balloon.show(JBPopupFactory.getInstance().guessBestPopupLocation(e.dataContext), Balloon.Position.above)
    }

    private fun checkout(project: Project) {
        val repository = BranchReviewService.getInstance(project).repository(info.root) ?: return
        GitBrancher.getInstance(project).checkout(info.branch, false, listOf(repository), null)
    }
}
