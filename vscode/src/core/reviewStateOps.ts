import { ChangedFile, Mark, MarkSet, Review, ReviewState, isReviewed, markKey } from './model';

export function findReview(state: ReviewState, source: string, target: string): Review | undefined {
    return state.reviews.find((review) => review.source === source && review.target === target);
}

/** Adds the review if it does not exist yet. Always remembers `target` as the last chosen one. */
export function withReview(state: ReviewState, source: string, target: string): ReviewState {
    const reviews = findReview(state, source, target)
        ? state.reviews
        : [...state.reviews, { source, target, marks: new Set<string>() }];
    return { lastTarget: target, reviews };
}

export function withoutReview(state: ReviewState, source: string, target: string): ReviewState {
    return {
        ...state,
        reviews: state.reviews.filter((review) => !(review.source === source && review.target === target)),
    };
}

export function withMarks(
    state: ReviewState,
    source: string,
    target: string,
    add: Iterable<Mark>,
    remove: Iterable<Mark>,
): ReviewState {
    return {
        ...state,
        reviews: state.reviews.map((review) => {
            if (review.source !== source || review.target !== target) return review;
            const marks = new Set(review.marks);
            for (const mark of remove) marks.delete(markKey(mark));
            for (const mark of add) marks.add(markKey(mark));
            return { ...review, marks };
        }),
    };
}

/**
 * Drops reviews whose source branch no longer exists.
 *
 * An empty branch set means "the repository is not readable right now", not "all branches were
 * deleted" - a repository always has at least one local branch once it has reviews.
 */
export function pruned(state: ReviewState, localBranches: ReadonlySet<string>): ReviewState {
    if (localBranches.size === 0) return state;
    return { ...state, reviews: state.reviews.filter((review) => localBranches.has(review.source)) };
}

/** Whether a review of `reviewSource` describes the branch that is checked out. Never true on a detached HEAD. */
export function isCurrentBranch(reviewSource: string, currentBranch: string | null | undefined): boolean {
    return currentBranch != null && currentBranch === reviewSource;
}

export function visibleFiles(
    files: readonly ChangedFile[],
    marks: MarkSet,
    hideReviewed: boolean,
): readonly ChangedFile[] {
    return hideReviewed ? files.filter((file) => !isReviewed(file, marks)) : files;
}

/**
 * The row to select after the `selected` rows went away: the nearest one below them that
 * `remains`, or else the nearest one above. `order` is the rows from top to bottom as they were
 * before. `undefined` when no row remains or none of `selected` was a row.
 */
export function selectionAfterHiding<T>(
    order: readonly T[],
    selected: readonly T[],
    remains: (row: T) => boolean,
): T | undefined {
    const positions = selected.map((row) => order.indexOf(row)).filter((index) => index >= 0);
    if (positions.length === 0) return undefined;
    return (
        order.slice(Math.max(...positions) + 1).find(remains) ??
        order.slice(0, Math.min(...positions)).reverse().find(remains)
    );
}
