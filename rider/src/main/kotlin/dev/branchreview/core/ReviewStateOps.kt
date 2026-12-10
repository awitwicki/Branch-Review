package dev.branchreview.core

fun ReviewState.find(source: String, target: String): Review? =
    reviews.firstOrNull { it.source == source && it.target == target }

/** Adds the review if it does not exist yet. Always remembers [target] as the last chosen one. */
fun ReviewState.withReview(source: String, target: String): ReviewState {
    val reviews = if (find(source, target) != null) reviews else reviews + Review(source, target)
    return copy(lastTarget = target, reviews = reviews)
}

fun ReviewState.withoutReview(source: String, target: String): ReviewState =
    copy(reviews = reviews.filterNot { it.source == source && it.target == target })

fun ReviewState.withMarks(
    source: String,
    target: String,
    add: Collection<Mark>,
    remove: Collection<Mark>,
): ReviewState = copy(
    reviews = reviews.map { review ->
        if (review.source == source && review.target == target) {
            review.copy(marks = review.marks - remove.toSet() + add)
        } else {
            review
        }
    },
)

/**
 * Drops reviews whose source branch no longer exists.
 *
 * An empty branch set means "the repository is not readable right now", not "all branches were
 * deleted" - a repository always has at least one local branch once it has reviews.
 */
fun ReviewState.pruned(localBranches: Set<String>): ReviewState =
    if (localBranches.isEmpty()) this else copy(reviews = reviews.filter { it.source in localBranches })

/** Whether a review of [reviewSource] describes the branch that is checked out. Never true on a detached HEAD. */
fun isCurrentBranch(reviewSource: String, currentBranch: String?): Boolean =
    currentBranch != null && currentBranch == reviewSource

fun visibleFiles(files: List<ChangedFile>, marks: Set<Mark>, hideReviewed: Boolean): List<ChangedFile> =
    if (hideReviewed) files.filterNot { it.isReviewed(marks) } else files

/**
 * The row to select after the [selected] rows went away: the nearest one below them that
 * [remains], or else the nearest one above. [order] is the rows from top to bottom as they were
 * before. `null` when no row remains or none of [selected] was a row.
 */
fun <T> selectionAfterHiding(order: List<T>, selected: Collection<T>, remains: (T) -> Boolean): T? {
    val positions = selected.map { order.indexOf(it) }.filter { it >= 0 }
    if (positions.isEmpty()) return null
    return order.drop(positions.max() + 1).firstOrNull(remains)
        ?: order.take(positions.min()).lastOrNull(remains)
}
