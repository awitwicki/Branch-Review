/** Blob id git reports for "no content" (the new side of a deleted file, the old side of an added one). */
export const ZERO_BLOB = '0'.repeat(40);

/** True for the all-zero id of either hash length (SHA-1 or SHA-256 repositories). */
export function isZeroBlob(blob: string): boolean {
    return /^0+$/.test(blob);
}

/**
 * A "reviewed" checkmark: this exact content at this exact path was looked at.
 *
 * Kept as a type of its own so that finer-grained marks (per-hunk hashes) can be added later
 * without changing the code that passes marks around.
 */
export interface Mark {
    readonly path: string;
    readonly blob: string;
}

/** Marks compared by value. Blob ids are hexadecimal, so the first ':' always ends the blob. */
export type MarkKey = string;

export function markKey(mark: Mark): MarkKey {
    return `${mark.blob}:${mark.path}`;
}

export function markOf(key: MarkKey): Mark {
    const colon = key.indexOf(':');
    return { blob: key.substring(0, colon), path: key.substring(colon + 1) };
}

export type MarkSet = ReadonlySet<MarkKey>;

export function markSet(marks: Iterable<Mark>): MarkSet {
    const result = new Set<MarkKey>();
    for (const mark of marks) result.add(markKey(mark));
    return result;
}

/** A review of `source` (my branch) against `target`, with every mark ever set and not manually removed. */
export interface Review {
    readonly source: string;
    readonly target: string;
    readonly marks: MarkSet;
}

/** Everything persisted for one repository. */
export interface ReviewState {
    readonly lastTarget: string | null;
    readonly reviews: readonly Review[];
}

export const EMPTY_STATE: ReviewState = { lastTarget: null, reviews: [] };

export type ChangeKind = 'ADDED' | 'MODIFIED' | 'DELETED' | 'RENAMED' | 'COPIED' | 'TYPE_CHANGED';

/** One file changed between the merge-base and the tip of the reviewed branch. */
export interface ChangedFile {
    readonly path: string;
    readonly oldPath: string | null;
    readonly kind: ChangeKind;
    readonly oldBlob: string;
    readonly newBlob: string;
    readonly added: number;
    readonly deleted: number;
    readonly binary: boolean;
}

/** Share of a file in the progress: changed lines, but never less than one. */
export function weightOf(file: ChangedFile): number {
    return file.binary ? 1 : Math.max(1, file.added + file.deleted);
}

/** The mark that means "this file, as it is now, is reviewed". */
export function fileMark(file: ChangedFile): Mark {
    return { path: file.path, blob: file.newBlob };
}

export function isReviewed(file: ChangedFile, marks: MarkSet): boolean {
    return marks.has(markKey(fileMark(file)));
}

/** Changes of a branch since it forked from its target. */
export interface BranchDiff {
    readonly mergeBase: string;
    readonly head: string;
    readonly files: readonly ChangedFile[];
}
