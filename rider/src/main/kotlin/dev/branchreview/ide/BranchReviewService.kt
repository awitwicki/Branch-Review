package dev.branchreview.ide

import com.intellij.dvcs.repo.Repository
import com.intellij.dvcs.repo.VcsRepositoryManager
import com.intellij.dvcs.repo.VcsRepositoryMappingListener
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vcs.changes.Change
import com.intellij.openapi.vfs.VirtualFile
import dev.branchreview.core.BranchDiff
import dev.branchreview.core.ChangedFile
import dev.branchreview.core.Mark
import dev.branchreview.core.Progress
import dev.branchreview.core.ProgressCalculator
import dev.branchreview.core.ReviewState
import dev.branchreview.core.find
import dev.branchreview.core.git.BranchDiffLoader
import dev.branchreview.core.git.BranchNotFoundException
import dev.branchreview.core.git.GitException
import dev.branchreview.core.git.NoMergeBaseException
import dev.branchreview.core.isCurrentBranch
import dev.branchreview.core.pruned
import dev.branchreview.core.storage.ReviewStore
import dev.branchreview.core.withMarks
import dev.branchreview.core.withReview
import dev.branchreview.core.withoutReview
import git4idea.repo.GitRepository
import git4idea.repo.GitRepositoryChangeListener
import git4idea.repo.GitRepositoryManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** Identifies a review: a repository root plus the "my branch -> target branch" pair. */
data class ReviewId(val root: VirtualFile, val source: String, val target: String)

/** A row of the review list. [progress] is null when the review cannot be computed; [problem] says why. */
data class ReviewSummary(val id: ReviewId, val progress: Progress?, val problem: String?)

/** Everything the review panel needs to show one review. */
data class LoadedReview(
    val id: ReviewId,
    val diff: BranchDiff,
    val changes: List<Pair<ChangedFile, Change>>,
    val marks: Set<Mark>,
    val progress: Progress,
    val isCurrentBranch: Boolean,
)

/** A failure that can be shown to the user as is. */
class ReviewException(message: String) : Exception(message)

/**
 * Entry point of the plugin's logic for one project: owns the per-repository stores, computes
 * branch diffs through the IDE's Git integration and tells the UI when something changed.
 *
 * It only ever reads from git. It never checks out, fetches or pushes.
 */
@Service(Service.Level.PROJECT)
class BranchReviewService(private val project: Project, private val scope: CoroutineScope) {
    /** Scope for UI-triggered background work; cancelled when the project closes. */
    val coroutineScope: CoroutineScope get() = scope

    private val stores = ConcurrentHashMap<VirtualFile, ReviewStore>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val changeSignal = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    init {
        project.messageBus.connect(scope).subscribe(
            GitRepository.GIT_REPO_CHANGE,
            GitRepositoryChangeListener { changeSignal.tryEmit(Unit) },
        )
        // Repositories are discovered asynchronously after the project opens.
        project.messageBus.connect(scope).subscribe(
            VcsRepositoryManager.VCS_REPOSITORY_MAPPING_UPDATED,
            VcsRepositoryMappingListener { changeSignal.tryEmit(Unit) },
        )
        @OptIn(FlowPreview::class)
        scope.launch {
            changeSignal.debounce(300).collect {
                withContext(Dispatchers.EDT) {
                    for (listener in listeners) {
                        try {
                            listener()
                        } catch (e: Exception) {
                            LOG.warn(e)
                        }
                    }
                }
            }
        }
    }

    fun repositories(): List<GitRepository> = GitRepositoryManager.getInstance(project).repositories

    fun repository(root: VirtualFile): GitRepository? = repositories().firstOrNull { it.root == root }

    /**
     * Name of the branch checked out in [root]; null on a detached HEAD, for an unknown root, and
     * while a rebase, merge or similar operation is in progress - the working tree does not
     * represent the branch then, even though Git4Idea still reports its name.
     */
    fun currentBranch(root: VirtualFile): String? =
        repository(root)?.takeIf { it.state == Repository.State.NORMAL }?.currentBranch?.name

    fun localBranches(root: VirtualFile): List<String> =
        repository(root)?.branches?.localBranches?.map { it.name }?.sorted().orEmpty()

    /** Runs [listener] on the EDT after the repository or the stored reviews changed. */
    fun addChangeListener(parent: Disposable, listener: () -> Unit) {
        listeners += listener
        Disposer.register(parent) { listeners -= listener }
    }

    suspend fun lastTarget(root: VirtualFile): String? = io {
        try {
            store(root)?.load()?.lastTarget
        } catch (e: IOException) {
            LOG.warn("Cannot read review data of $root", e)
            null
        }
    }

    /** All reviews of all repositories, after dropping the ones whose branch was deleted. */
    suspend fun summaries(): List<ReviewSummary> = io {
        repositories().flatMap { repository ->
            val root = repository.root
            val store = store(root) ?: return@flatMap emptyList()
            val git = IdeGitRunner(project, root)
            val state = try {
                try {
                    val branches = BranchDiffLoader.localBranches(git)
                    store.update { it.pruned(branches) }
                } catch (e: GitException) {
                    LOG.info("Cannot list branches of $root, skipping cleanup: ${e.message}")
                    store.load()
                }
            } catch (e: IOException) {
                LOG.warn("Cannot read review data of $root", e)
                return@flatMap emptyList()
            }
            state.reviews.map { review ->
                val id = ReviewId(root, review.source, review.target)
                try {
                    val diff = BranchDiffLoader.load(git, review.source, review.target)
                    ReviewSummary(id, ProgressCalculator.calculate(diff.files, review.marks), null)
                } catch (e: GitException) {
                    ReviewSummary(id, null, describe(e))
                }
            }
        }
    }

    suspend fun createReview(root: VirtualFile, source: String, target: String): ReviewId {
        mutate(root) { it.withReview(source, target) }
        return ReviewId(root, source, target)
    }

    suspend fun deleteReview(id: ReviewId) {
        mutate(id.root) { it.withoutReview(id.source, id.target) }
    }

    /** @throws ReviewException with a message for the user if the review cannot be shown. */
    suspend fun load(id: ReviewId): LoadedReview = io {
        val store = store(id.root) ?: throw ReviewException(BranchReviewBundle.message("error.no.repository"))
        val state = try {
            store.load()
        } catch (e: IOException) {
            throw ReviewException(BranchReviewBundle.message("error.cannot.read", e.message.orEmpty()))
        }
        val review = state.find(id.source, id.target)
            ?: throw ReviewException(BranchReviewBundle.message("error.review.deleted"))
        val diff = try {
            BranchDiffLoader.load(IdeGitRunner(project, id.root), id.source, id.target)
        } catch (e: GitException) {
            throw ReviewException(describe(e))
        }
        LoadedReview(
            id = id,
            diff = diff,
            changes = diff.files.map { it to ChangeFactory.create(project, id.root, diff, it) },
            marks = review.marks,
            progress = ProgressCalculator.calculate(diff.files, review.marks),
            isCurrentBranch = isCurrentBranch(id.source, currentBranch(id.root)),
        )
    }

    /** Sets or clears the mark of each file's current content. Returns all marks of the review afterwards. */
    suspend fun setMarked(id: ReviewId, files: Collection<ChangedFile>, marked: Boolean): Set<Mark> {
        val marks = files.map { it.mark }
        val state = mutate(id.root) {
            if (marked) it.withMarks(id.source, id.target, add = marks, remove = emptyList())
            else it.withMarks(id.source, id.target, add = emptyList(), remove = marks)
        }
        return state.find(id.source, id.target)?.marks.orEmpty()
    }

    private suspend fun mutate(root: VirtualFile, transform: (ReviewState) -> ReviewState): ReviewState {
        val state = io {
            val store = store(root) ?: throw ReviewException(BranchReviewBundle.message("error.no.repository"))
            try {
                store.update(transform)
            } catch (e: IOException) {
                throw ReviewException(BranchReviewBundle.message("error.cannot.save", e.message.orEmpty()))
            }
        }
        changeSignal.tryEmit(Unit)
        return state
    }

    private fun store(root: VirtualFile): ReviewStore? {
        stores[root]?.let { return it }
        val created = ReviewStore.forWorkTree(root.toNioPath()) ?: return null
        return stores.putIfAbsent(root, created) ?: created
    }

    private fun describe(e: GitException): String = when (e) {
        is BranchNotFoundException -> BranchReviewBundle.message("error.branch.missing", e.branch)
        is NoMergeBaseException -> BranchReviewBundle.message("error.no.merge.base", e.source, e.target)
        else -> e.message ?: BranchReviewBundle.message("error.git.failed")
    }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    companion object {
        private val LOG = logger<BranchReviewService>()

        fun getInstance(project: Project): BranchReviewService = project.service()
    }
}
