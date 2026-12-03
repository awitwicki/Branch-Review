package dev.branchreview.ui

import com.intellij.icons.AllIcons
import com.intellij.ide.CommonActionsManager
import com.intellij.ide.DefaultTreeExpander
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.Separator
import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.SimpleToolWindowPanel
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vcs.changes.Change
import com.intellij.openapi.vcs.changes.ChangeListListener
import com.intellij.openapi.vcs.changes.ChangeListManager
import com.intellij.openapi.vcs.changes.ChangesUtil
import com.intellij.openapi.vcs.changes.ui.ChangesTree
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.ScrollPaneFactory
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import com.intellij.vcsUtil.VcsUtil
import dev.branchreview.core.ChangedFile
import dev.branchreview.core.ProgressCalculator
import dev.branchreview.core.isReviewed
import dev.branchreview.core.visibleFiles
import dev.branchreview.ide.BranchReviewBundle
import dev.branchreview.ide.BranchReviewService
import dev.branchreview.ide.LoadedReview
import dev.branchreview.ide.ReviewException
import dev.branchreview.ide.ReviewId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import java.awt.BorderLayout
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.JPanel
import javax.swing.JProgressBar

/** One opened review: progress bar on top, the tree of changed files below. */
class ReviewPanel(
    private val project: Project,
    parent: Disposable,
    private val onBack: () -> Unit,
    private val onShowDiff: (review: LoadedReview, changes: List<Change>, index: Int, uncommitted: Boolean) -> Unit,
) : SimpleToolWindowPanel(true, true) {
    private val service = BranchReviewService.getInstance(project)
    private val tree = ReviewChangesTree(project)
    private val inclusionModel = ReviewInclusionModel(::toggle)
    private val titleLabel = JBLabel()
    private val progressLabel = JBLabel()
    private val progressBar = JProgressBar(0, 100)
    private val header = JPanel(BorderLayout(JBUI.scale(8), JBUI.scale(4)))
    private val requests = AtomicInteger()

    /** Writes of marks happen one at a time, in click order. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val writes = Dispatchers.IO.limitedParallelism(1)

    private var disposed = false
    private var currentId: ReviewId? = null
    private var review: LoadedReview? = null
    private var fileByChange: Map<Change, ChangedFile> = emptyMap()
    private var shownCommitted: List<ChangedFile> = emptyList()
    private var uncommitted: List<Change> = emptyList()

    private var hideReviewed: Boolean
        get() = PropertiesComponent.getInstance(project).getBoolean(HIDE_REVIEWED_KEY, false)
        set(value) = PropertiesComponent.getInstance(project).setValue(HIDE_REVIEWED_KEY, value, false)

    init {
        Disposer.register(parent) {
            disposed = true
            tree.shutdown()
        }

        tree.setInclusionModel(inclusionModel)
        tree.setDoubleClickAndEnterKeyHandler { showDiffForSelection() }

        header.border = JBUI.Borders.empty(6, 10)
        header.add(titleLabel, BorderLayout.NORTH)
        header.add(progressBar, BorderLayout.CENTER)
        header.add(progressLabel, BorderLayout.EAST)

        val content = JPanel(BorderLayout())
        content.add(header, BorderLayout.NORTH)
        content.add(ScrollPaneFactory.createScrollPane(tree, true), BorderLayout.CENTER)
        setContent(content)
        setToolbar(createToolbar().component)

        service.addChangeListener(parent) { refresh() }
        project.messageBus.connect(parent).subscribe(ChangeListListener.TOPIC, object : ChangeListListener {
            override fun changeListUpdateDone() {
                launchUi(project) { onEdt { refreshUncommitted() } }
            }
        })
    }

    private fun createToolbar() = ActionManager.getInstance().let { actionManager ->
        val expander = DefaultTreeExpander(tree)
        val group = DefaultActionGroup().apply {
            add(object : DumbAwareAction(BranchReviewBundle.message("action.back"), null, AllIcons.Actions.Back) {
                override fun actionPerformed(e: AnActionEvent) = onBack()
            })
            add(Separator.getInstance())
            add(object : DumbAwareAction(
                BranchReviewBundle.message("action.refresh"),
                BranchReviewBundle.message("action.refresh.description"),
                AllIcons.Actions.Refresh,
            ) {
                override fun actionPerformed(e: AnActionEvent) = refresh()
            })
            add(object : ToggleAction(
                BranchReviewBundle.message("action.hide.reviewed"),
                BranchReviewBundle.message("action.hide.reviewed.description"),
                AllIcons.General.Filter,
            ), DumbAware {
                override fun getActionUpdateThread() = ActionUpdateThread.EDT
                override fun isSelected(e: AnActionEvent): Boolean = hideReviewed
                override fun setSelected(e: AnActionEvent, state: Boolean) {
                    hideReviewed = state
                    showTree()
                }
            })
            actionManager.getAction(ChangesTree.GROUP_BY_ACTION_GROUP)?.let { add(it) }
            add(CommonActionsManager.getInstance().createExpandAllHeaderAction(expander, tree))
            add(CommonActionsManager.getInstance().createCollapseAllHeaderAction(expander, tree))
            add(Separator.getInstance())
            add(object : DumbAwareAction(
                BranchReviewBundle.message("action.delete.review"),
                BranchReviewBundle.message("action.delete.review.description"),
                AllIcons.General.Remove,
            ) {
                override fun actionPerformed(e: AnActionEvent) {
                    currentId?.let { confirmAndDelete(project, it) { onBack() } }
                }
            })
        }
        actionManager.createActionToolbar("BranchReviewPanel", group, true).also { it.targetComponent = tree }
    }

    fun open(id: ReviewId) {
        currentId = id
        review = null
        fileByChange = emptyMap()
        shownCommitted = emptyList()
        uncommitted = emptyList()
        titleLabel.text = BranchReviewBundle.message("list.row", id.source, id.target)
        progressBar.isVisible = false
        progressLabel.text = ""
        inclusionModel.reset(emptyList(), emptyList())
        tree.emptyText.text = BranchReviewBundle.message("toolwindow.loading")
        tree.setData(emptyList(), emptyList())
        refresh()
    }

    fun refresh() {
        val id = currentId ?: return
        val request = requests.incrementAndGet()
        launchUi(project) {
            val result = try {
                Result.success(service.load(id))
            } catch (e: ReviewException) {
                Result.failure(e)
            }
            onEdt {
                if (disposed || request != requests.get() || id != currentId) return@onEdt
                result.fold(::showLoaded, ::showError)
            }
        }
    }

    private fun showError(error: Throwable) {
        review = null
        fileByChange = emptyMap()
        shownCommitted = emptyList()
        uncommitted = emptyList()
        progressBar.isVisible = false
        progressLabel.text = ""
        inclusionModel.reset(emptyList(), emptyList())
        tree.emptyText.text = error.message.orEmpty()
        tree.setData(emptyList(), emptyList())
    }

    private fun showLoaded(loaded: LoadedReview) {
        val previous = review
        // The same commits produce the same files: keep the Change objects the tree already shows,
        // so a reload after ticking a checkbox does not rebuild the tree.
        val sameDiff = previous != null && previous.diff == loaded.diff
        review = if (sameDiff) loaded.copy(changes = previous.changes) else loaded
        if (!sameDiff) {
            fileByChange = IdentityHashMap<Change, ChangedFile>().apply {
                loaded.changes.forEach { (file, change) -> put(change, file) }
            }
        }
        showTree(forceRebuild = !sameDiff)
    }

    /** Pushes the current review into the tree, the checkboxes and the progress bar. */
    private fun showTree(forceRebuild: Boolean = false) {
        val review = review ?: return
        val visible = visibleFiles(review.diff.files, review.marks, hideReviewed)
        val newUncommitted = if (review.isCurrentBranch) localChanges(review.id.root) else emptyList()

        val committedChanges = review.changes
        inclusionModel.reset(
            committedChanges.map { it.second },
            committedChanges.filter { it.first.isReviewed(review.marks) }.map { it.second },
        )
        if (forceRebuild || visible != shownCommitted || !sameChanges(newUncommitted, uncommitted)) {
            shownCommitted = visible
            uncommitted = newUncommitted
            val visibleSet = visible.toSet()
            tree.emptyText.text = if (review.diff.files.isEmpty()) {
                BranchReviewBundle.message("review.empty", review.id.target, review.id.source)
            } else {
                BranchReviewBundle.message("review.all.hidden")
            }
            tree.setData(committedChanges.filter { it.first in visibleSet }.map { it.second }, newUncommitted)
        } else {
            tree.repaint()
        }

        val progress = review.progress
        progressBar.isVisible = true
        progressBar.value = progress.percent
        progressLabel.text = BranchReviewBundle.message(
            "review.progress", progress.percent, progress.reviewedFiles, progress.totalFiles,
        )
    }

    private fun refreshUncommitted() {
        if (disposed) return
        val review = review ?: return
        // Also covers a checkout made outside of the tool window: the group follows the current branch.
        if (review.isCurrentBranch != (service.currentBranch(review.id.root) == review.id.source)) {
            refresh()
        } else if (review.isCurrentBranch) {
            showTree()
        }
    }

    private fun localChanges(root: VirtualFile): List<Change> =
        ChangeListManager.getInstance(project).allChanges
            .filter { VcsUtil.getVcsRootFor(project, ChangesUtil.getFilePath(it)) == root }
            .sortedBy { ChangesUtil.getFilePath(it).path }

    private fun sameChanges(first: List<Change>, second: List<Change>): Boolean =
        first.size == second.size && first.indices.all { first[it] === second[it] || first[it] == second[it] && first[it].fileStatus == second[it].fileStatus }

    /** The user ticked or unticked checkboxes: update the screen at once, then persist. */
    private fun toggle(changes: Collection<Change>, marked: Boolean) {
        val current = review ?: return
        val files = changes.mapNotNull { fileByChange[it] }
        if (files.isEmpty()) return
        val toggled = files.map { it.mark }.toSet()
        val marks = if (marked) current.marks + toggled else current.marks - toggled
        review = current.copy(marks = marks, progress = ProgressCalculator.calculate(current.diff.files, marks))
        // A reload that is already running read the marks before this click; drop its result.
        // The write below triggers a fresh one.
        requests.incrementAndGet()
        showTree()

        val id = current.id
        service.coroutineScope.launch(writes) {
            try {
                service.setMarked(id, files, marked)
            } catch (e: ReviewException) {
                onEdt { refresh() }
            }
        }
    }

    private fun showDiffForSelection() {
        val review = review ?: return
        // Only a file opens a diff; double-clicking a folder or a group just expands it.
        val selected = tree.selectedFileChange() ?: return
        val uncommittedGroup = tree.isUncommitted(selected)
        val changes = tree.displayedChanges(uncommittedGroup)
        val index = changes.indexOfFirst { it === selected }
        if (index >= 0) onShowDiff(review, changes, index, uncommittedGroup)
    }

    private companion object {
        const val HIDE_REVIEWED_KEY = "dev.branchreview.hideReviewed"
    }
}
