package dev.branchreview.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonShortcuts
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.SimpleToolWindowPanel
import com.intellij.openapi.util.Disposer
import com.intellij.ui.CollectionListModel
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.PopupHandler
import com.intellij.ui.ScrollPaneFactory
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBList
import dev.branchreview.ide.BranchReviewBundle
import dev.branchreview.ide.BranchReviewService
import dev.branchreview.ide.ReviewId
import dev.branchreview.ide.ReviewSummary
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.JList
import javax.swing.ListSelectionModel
import javax.swing.SwingUtilities

/** Start screen of the tool window: the list of reviews with their progress. */
class ReviewListPanel(
    private val project: Project,
    parent: Disposable,
    private val onOpen: (ReviewId) -> Unit,
) : SimpleToolWindowPanel(true, true) {
    private val service = BranchReviewService.getInstance(project)
    private val model = CollectionListModel<ReviewSummary>()
    private val list = JBList(model)
    private val requests = AtomicInteger()
    @Volatile private var disposed = false
    @Volatile private var multipleRepositories = false

    private val newAction = object : DumbAwareAction(
        BranchReviewBundle.message("action.new.review"),
        BranchReviewBundle.message("action.new.review.description"),
        AllIcons.General.Add,
    ) {
        override fun actionPerformed(e: AnActionEvent) = newReview()
    }

    private val deleteAction = object : DumbAwareAction(
        BranchReviewBundle.message("action.delete.review"),
        BranchReviewBundle.message("action.delete.review.description"),
        AllIcons.General.Remove,
    ) {
        override fun getActionUpdateThread() = ActionUpdateThread.EDT
        override fun update(e: AnActionEvent) {
            e.presentation.isEnabled = list.selectedValue != null
        }
        override fun actionPerformed(e: AnActionEvent) {
            list.selectedValue?.let { confirmAndDelete(project, it.id) }
        }
    }

    private val refreshAction = object : DumbAwareAction(
        BranchReviewBundle.message("action.refresh"),
        BranchReviewBundle.message("action.refresh.description"),
        AllIcons.Actions.Refresh,
    ) {
        override fun actionPerformed(e: AnActionEvent) = reload()
    }

    init {
        Disposer.register(parent) { disposed = true }

        list.selectionMode = ListSelectionModel.SINGLE_SELECTION
        list.cellRenderer = Renderer()
        list.emptyText.text = BranchReviewBundle.message("toolwindow.loading")
        list.addMouseListener(object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) {
                // Right click selects the row so that the context menu acts on it.
                if (SwingUtilities.isRightMouseButton(e)) rowAt(e)?.let { list.selectedIndex = it }
            }

            override fun mouseClicked(e: MouseEvent) {
                if (SwingUtilities.isLeftMouseButton(e) && e.clickCount == 1) {
                    rowAt(e)?.let { onOpen(model.getElementAt(it).id) }
                }
            }
        })
        object : DumbAwareAction() {
            override fun actionPerformed(e: AnActionEvent) {
                list.selectedValue?.let { onOpen(it.id) }
            }
        }.registerCustomShortcutSet(CommonShortcuts.ENTER, list)
        deleteAction.registerCustomShortcutSet(CommonShortcuts.getDelete(), list)
        PopupHandler.installPopupMenu(list, DefaultActionGroup(deleteAction), "BranchReviewListPopup")

        val toolbar = ActionManager.getInstance().createActionToolbar(
            "BranchReviewList", DefaultActionGroup(newAction, deleteAction, refreshAction), true,
        )
        toolbar.targetComponent = list
        setToolbar(toolbar.component)
        setContent(ScrollPaneFactory.createScrollPane(list, true))

        service.addChangeListener(parent) { reload() }
        reload()
    }

    private fun rowAt(e: MouseEvent): Int? {
        val index = list.locationToIndex(e.point)
        return index.takeIf { it >= 0 && list.getCellBounds(it, it)?.contains(e.point) == true }
    }

    fun reload() {
        val request = requests.incrementAndGet()
        launchUi(project) {
            val hasRepositories = service.repositories().isNotEmpty()
            val summaries = service.summaries()
            onEdt {
                if (disposed || request != requests.get()) return@onEdt
                multipleRepositories = service.repositories().size > 1
                val selected = list.selectedValue?.id
                model.replaceAll(summaries)
                list.selectedIndex = summaries.indexOfFirst { it.id == selected }
                list.emptyText.clear()
                if (hasRepositories) {
                    list.emptyText.appendText(BranchReviewBundle.message("toolwindow.empty"))
                    list.emptyText.appendSecondaryText(
                        BranchReviewBundle.message("action.new.review"),
                        SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES,
                    ) { newReview() }
                } else {
                    list.emptyText.appendText(BranchReviewBundle.message("toolwindow.no.git"))
                }
            }
        }
    }

    private fun newReview() {
        launchUi(project) {
            val options = service.repositories().map { repository ->
                val root = repository.root
                RepositoryOption(
                    root = root,
                    name = root.name,
                    branches = service.localBranches(root),
                    currentBranch = service.currentBranch(root),
                    lastTarget = service.lastTarget(root),
                )
            }
            if (options.isEmpty()) return@launchUi
            val chosen = onEdt {
                val dialog = NewReviewDialog(project, options)
                if (dialog.showAndGet()) dialog.result else null
            } ?: return@launchUi
            val id = service.createReview(chosen.first, chosen.second, chosen.third)
            onEdt { if (!disposed) onOpen(id) }
        }
    }

    private inner class Renderer : ColoredListCellRenderer<ReviewSummary>() {
        override fun customizeCellRenderer(
            list: JList<out ReviewSummary>, value: ReviewSummary?, index: Int, selected: Boolean, hasFocus: Boolean,
        ) {
            value ?: return
            icon = AllIcons.Vcs.Branch
            if (multipleRepositories) append(value.id.root.name + "  ", SimpleTextAttributes.GRAYED_ATTRIBUTES)
            append(BranchReviewBundle.message("list.row", value.id.source, value.id.target))
            val progress = value.progress
            if (progress != null) {
                append("  " + BranchReviewBundle.message("list.percent", progress.percent), SimpleTextAttributes.GRAYED_ATTRIBUTES)
            } else if (value.problem != null) {
                append("  " + value.problem, SimpleTextAttributes.ERROR_ATTRIBUTES)
            }
        }
    }
}

/** Asks for confirmation and deletes the review. [onDeleted] runs on the EDT afterwards. */
internal fun confirmAndDelete(project: Project, id: ReviewId, onDeleted: () -> Unit = {}) {
    val answer = Messages.showYesNoDialog(
        project,
        BranchReviewBundle.message("delete.confirm.message", id.source, id.target),
        BranchReviewBundle.message("delete.confirm.title"),
        Messages.getQuestionIcon(),
    )
    if (answer != Messages.YES) return
    launchUi(project) {
        BranchReviewService.getInstance(project).deleteReview(id)
        onEdt { onDeleted() }
    }
}
