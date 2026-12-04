package dev.branchreview.diff

import com.intellij.diff.chains.DiffRequestProducer
import com.intellij.diff.contents.DiffContent
import com.intellij.diff.contents.DocumentContent
import com.intellij.diff.requests.DiffRequest
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.diff.util.LineCol
import com.intellij.ide.DataManager
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.MessageType
import com.intellij.openapi.ui.popup.Balloon
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.UserDataHolder
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.IdeFocusManager
import com.intellij.openapi.wm.WindowManager
import com.intellij.pom.Navigatable
import com.intellij.ui.awt.RelativePoint
import com.intellij.util.LineSeparator
import dev.branchreview.core.isCurrentBranch
import dev.branchreview.ide.BranchReviewBundle
import dev.branchreview.ide.BranchReviewService
import git4idea.branch.GitBrancher
import java.nio.charset.Charset
import javax.swing.event.HyperlinkEvent

/** The branch a diff of review files belongs to. */
data class ReviewBranch(val root: VirtualFile, val name: String)

/*
 * "Jump to Source" (F4) in a diff of review files.
 *
 * The diff shows the file as it is on the review's branch, and the built-in action opens the local
 * file. That is the same file only while the review's branch is checked out - which can change
 * while the diff stays open. The built-in action cannot be replaced by another one on the same
 * shortcut: inside a diff it suppresses every competitor. So the action is left alone and the
 * place it jumps to is guarded instead: the diff contents hand out a navigation target that
 * checks the branch at the moment of the jump.
 */

/** Produces the same diff as [delegate], with guarded navigation targets. */
internal class BranchGuardedProducer(
    private val project: Project,
    private val delegate: DiffRequestProducer,
    private val branch: ReviewBranch,
) : DiffRequestProducer {
    override fun getName(): String = delegate.name

    override fun getContentType(): FileType? = delegate.contentType

    override fun process(context: UserDataHolder, indicator: ProgressIndicator): DiffRequest {
        val request = delegate.process(context, indicator)
        // Anything else (an error, a loading placeholder) has nothing to jump from.
        if (request.javaClass != SimpleDiffRequest::class.java) return request
        return GuardedRequest(request as SimpleDiffRequest) { content ->
            if (content is DocumentContent) GuardedDocumentContent(project, content, branch) else content
        }
    }

    override fun equals(other: Any?): Boolean =
        other is BranchGuardedProducer && delegate == other.delegate && branch == other.branch

    override fun hashCode(): Int = 31 * delegate.hashCode() + branch.hashCode()
}

/** [original] with other contents. Its user data stays in one place: the original request. */
private class GuardedRequest(
    private val original: SimpleDiffRequest,
    guard: (DiffContent) -> DiffContent,
) : SimpleDiffRequest(original.title, original.contents.map(guard), original.contentTitles) {
    override fun <T : Any?> getUserData(key: Key<T>): T? = original.getUserData(key)
    override fun <T : Any?> putUserData(key: Key<T>, value: T?) = original.putUserData(key, value)
}

/** [delegate] in every respect except where "Jump to Source" leads. */
private class GuardedDocumentContent(
    private val project: Project,
    private val delegate: DocumentContent,
    private val branch: ReviewBranch,
) : DocumentContent {
    override fun getNavigatable(position: LineCol): Navigatable =
        BranchGuardNavigatable(project, branch, delegate.getNavigatable(position))

    override fun getNavigatable(): Navigatable = getNavigatable(LineCol(0))

    override fun getDocument(): Document = delegate.document
    override fun getHighlightFile(): VirtualFile? = delegate.highlightFile
    override fun getLineSeparator(): LineSeparator? = delegate.lineSeparator
    override fun getCharset(): Charset? = delegate.charset
    override fun hasBom(): Boolean? = delegate.hasBom()
    override fun getContentType(): FileType? = delegate.contentType
    override fun onAssigned(isAssigned: Boolean) = delegate.onAssigned(isAssigned)
    override fun <T : Any?> getUserData(key: Key<T>): T? = delegate.getUserData(key)
    override fun <T : Any?> putUserData(key: Key<T>, value: T?) = delegate.putUserData(key, value)
}

/**
 * Opens [local] - the local file at the line of the diff - while the review's branch is checked
 * out. Otherwise the local file is another branch's version (or does not exist at all), so it
 * explains that and offers to check the branch out.
 */
private class BranchGuardNavigatable(
    private val project: Project,
    private val branch: ReviewBranch,
    private val local: Navigatable?,
) : Navigatable {
    private fun currentBranch(): String? = BranchReviewService.getInstance(project).currentBranch(branch.root)

    override fun canNavigate(): Boolean =
        !isCurrentBranch(branch.name, currentBranch()) || local?.canNavigate() == true

    override fun canNavigateToSource(): Boolean = canNavigate()

    override fun navigate(requestFocus: Boolean) {
        val current = currentBranch()
        if (isCurrentBranch(branch.name, current)) {
            local?.navigate(requestFocus)
        } else {
            BranchHint.show(project, branch, current)
        }
    }
}

private object BranchHint {
    /**
     * Shows the "wrong branch" balloon at the caret of the focused diff. The checkout runs only when
     * the user clicks the link - this is the only place where the plugin can switch branches.
     */
    fun show(project: Project, branch: ReviewBranch, currentBranch: String?) {
        val name = StringUtil.escapeXmlEntities(branch.name)
        val text = if (currentBranch != null) {
            BranchReviewBundle.message("diff.hint.other.branch", name, StringUtil.escapeXmlEntities(currentBranch))
        } else {
            BranchReviewBundle.message("diff.hint.detached", name)
        }
        val link = BranchReviewBundle.message("diff.hint.checkout", name)
        val html = "$text<br><a href=\"checkout\">$link</a>"

        val popups = JBPopupFactory.getInstance()
        val focusOwner = IdeFocusManager.getInstance(project).focusOwner
        val location = if (focusOwner != null) {
            popups.guessBestPopupLocation(DataManager.getInstance().getDataContext(focusOwner))
        } else {
            RelativePoint.getCenterOf(WindowManager.getInstance().getIdeFrame(project)?.component ?: return)
        }

        var balloon: Balloon? = null
        balloon = popups
            .createHtmlTextBalloonBuilder(html, MessageType.WARNING) { event ->
                if (event.eventType == HyperlinkEvent.EventType.ACTIVATED) {
                    balloon?.hide()
                    checkout(project, branch)
                }
            }
            .setHideOnClickOutside(true)
            .setHideOnKeyOutside(true)
            .setFadeoutTime(15_000)
            .createBalloon()
        balloon.show(location, Balloon.Position.above)
    }

    private fun checkout(project: Project, branch: ReviewBranch) {
        val repository = BranchReviewService.getInstance(project).repository(branch.root) ?: return
        GitBrancher.getInstance(project).checkout(branch.name, false, listOf(repository), null)
    }
}
