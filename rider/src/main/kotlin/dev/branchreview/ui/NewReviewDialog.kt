package dev.branchreview.ui

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.CollectionComboBoxModel
import com.intellij.util.ui.FormBuilder
import dev.branchreview.ide.BranchReviewBundle
import javax.swing.JComponent

/** What the dialog needs to know about one repository. */
data class RepositoryOption(
    val root: VirtualFile,
    val name: String,
    val branches: List<String>,
    val currentBranch: String?,
    val lastTarget: String?,
) {
    /** Shown in the repository combo box. */
    override fun toString(): String = name
}

/** Asks for the two local branches of a new review. */
class NewReviewDialog(project: Project, private val repositories: List<RepositoryOption>) : DialogWrapper(project) {
    private val repositoryBox = ComboBox(CollectionComboBoxModel(repositories))
    private val sourceBox = ComboBox<String>()
    private val targetBox = ComboBox<String>()

    /** Root, my branch, target branch - set when the dialog is confirmed. */
    var result: Triple<VirtualFile, String, String>? = null
        private set

    init {
        title = BranchReviewBundle.message("dialog.new.title")
        setOKButtonText(BranchReviewBundle.message("dialog.new.ok"))
        repositoryBox.addActionListener { fillBranches() }
        sourceBox.isSwingPopup = false
        targetBox.isSwingPopup = false
        fillBranches()
        init()
    }

    private val selectedRepository: RepositoryOption?
        get() = repositoryBox.selectedItem as? RepositoryOption

    private fun fillBranches() {
        val repository = selectedRepository ?: return
        sourceBox.model = CollectionComboBoxModel(repository.branches)
        targetBox.model = CollectionComboBoxModel(repository.branches)
        sourceBox.selectedItem = repository.currentBranch?.takeIf { it in repository.branches }
            ?: repository.branches.firstOrNull()
        // No guess for the target: either the one chosen last time, or the user picks it.
        targetBox.selectedItem = repository.lastTarget?.takeIf { it in repository.branches }
    }

    override fun createCenterPanel(): JComponent {
        val form = FormBuilder.createFormBuilder()
        if (repositories.size > 1) {
            form.addLabeledComponent(BranchReviewBundle.message("dialog.new.repository"), repositoryBox)
        }
        return form
            .addLabeledComponent(BranchReviewBundle.message("dialog.new.source"), sourceBox)
            .addLabeledComponent(BranchReviewBundle.message("dialog.new.target"), targetBox)
            .panel
    }

    override fun getPreferredFocusedComponent(): JComponent = targetBox

    override fun doValidate(): ValidationInfo? {
        val source = sourceBox.selectedItem as? String
        val target = targetBox.selectedItem as? String
        return when {
            source == null -> ValidationInfo(BranchReviewBundle.message("dialog.new.error.choose"), sourceBox)
            target == null -> ValidationInfo(BranchReviewBundle.message("dialog.new.error.choose"), targetBox)
            source == target -> ValidationInfo(BranchReviewBundle.message("dialog.new.error.same"), targetBox)
            else -> null
        }
    }

    override fun doOKAction() {
        val repository = selectedRepository
        val source = sourceBox.selectedItem as? String
        val target = targetBox.selectedItem as? String
        if (repository != null && source != null && target != null) {
            result = Triple(repository.root, source, target)
        }
        super.doOKAction()
    }
}
