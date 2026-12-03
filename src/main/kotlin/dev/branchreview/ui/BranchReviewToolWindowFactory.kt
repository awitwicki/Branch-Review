package dev.branchreview.ui

import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import dev.branchreview.diff.ReviewDiff
import java.awt.CardLayout
import javax.swing.JPanel

/** Builds the tool window: the review list, and the panel of one opened review behind it. */
class BranchReviewToolWindowFactory : ToolWindowFactory, DumbAware {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val disposable = toolWindow.disposable
        val cards = CardLayout()
        val host = JPanel(cards)

        lateinit var listPanel: ReviewListPanel
        val reviewPanel = ReviewPanel(
            project,
            disposable,
            onBack = {
                cards.show(host, LIST)
                listPanel.reload()
            },
            onShowDiff = { review, changes, index, uncommitted ->
                ReviewDiff.show(project, review, changes, index, uncommitted)
            },
        )
        listPanel = ReviewListPanel(project, disposable) { id ->
            reviewPanel.open(id)
            cards.show(host, REVIEW)
        }

        host.add(listPanel, LIST)
        host.add(reviewPanel, REVIEW)
        val content = toolWindow.contentManager.factory.createContent(host, null, false)
        toolWindow.contentManager.addContent(content)
    }

    private companion object {
        const val LIST = "list"
        const val REVIEW = "review"
    }
}
