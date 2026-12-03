package dev.branchreview.ui

import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.asContextElement
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import dev.branchreview.ide.BranchReviewBundle
import dev.branchreview.ide.BranchReviewService
import dev.branchreview.ide.ReviewException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val LOG = Logger.getInstance("dev.branchreview.ui")

/** Runs [block] on the EDT regardless of open dialogs. */
internal suspend fun <T> onEdt(block: () -> T): T =
    withContext(Dispatchers.EDT + ModalityState.any().asContextElement()) { block() }

/** Launches background work for the UI; a [ReviewException] is shown to the user, anything else is logged. */
internal fun launchUi(project: Project, block: suspend () -> Unit): Job =
    BranchReviewService.getInstance(project).coroutineScope.launch {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: ReviewException) {
            onEdt { Messages.showErrorDialog(project, e.message, BranchReviewBundle.message("error.title")) }
        } catch (e: Exception) {
            LOG.warn(e)
        }
    }
