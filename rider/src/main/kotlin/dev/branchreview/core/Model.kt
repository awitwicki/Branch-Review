package dev.branchreview.core

/** Blob id git reports for "no content" (the new side of a deleted file, the old side of an added one). */
const val ZERO_BLOB = "0000000000000000000000000000000000000000"

/**
 * A "reviewed" checkmark: this exact content at this exact path was looked at.
 *
 * Kept as a class of its own so that finer-grained marks (per-hunk hashes) can be added later
 * without changing the code that passes marks around.
 */
data class Mark(val path: String, val blob: String)

/** A review of [source] (my branch) against [target], with every mark ever set and not manually removed. */
data class Review(val source: String, val target: String, val marks: Set<Mark> = emptySet())

/** Everything persisted for one repository. */
data class ReviewState(val lastTarget: String? = null, val reviews: List<Review> = emptyList())

enum class ChangeKind { ADDED, MODIFIED, DELETED, RENAMED, COPIED, TYPE_CHANGED }

/** One file changed between the merge-base and the tip of the reviewed branch. */
data class ChangedFile(
    val path: String,
    val oldPath: String?,
    val kind: ChangeKind,
    val oldBlob: String,
    val newBlob: String,
    val added: Int,
    val deleted: Int,
    val binary: Boolean,
) {
    /** Share of this file in the progress: changed lines, but never less than one. */
    val weight: Int
        get() = if (binary) 1 else maxOf(1, added + deleted)

    /** The mark that means "this file, as it is now, is reviewed". */
    val mark: Mark
        get() = Mark(path, newBlob)
}

fun ChangedFile.isReviewed(marks: Set<Mark>): Boolean = mark in marks

/** Changes of a branch since it forked from its target. */
data class BranchDiff(val mergeBase: String, val head: String, val files: List<ChangedFile>)
