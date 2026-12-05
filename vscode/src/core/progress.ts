import { ChangedFile, MarkSet, isReviewed, weightOf } from './model';

export interface Progress {
    readonly reviewedFiles: number;
    readonly totalFiles: number;
    readonly reviewedLines: number;
    readonly totalLines: number;
}

/** Rounded down, so 100 is shown only when everything is reviewed. */
export function percentOf(progress: Progress): number {
    return progress.totalLines === 0 ? 0 : Math.floor((progress.reviewedLines * 100) / progress.totalLines);
}

export function calculateProgress(files: readonly ChangedFile[], marks: MarkSet): Progress {
    const reviewed = files.filter((file) => isReviewed(file, marks));
    const sum = (list: readonly ChangedFile[]) => list.reduce((total, file) => total + weightOf(file), 0);
    return {
        reviewedFiles: reviewed.length,
        totalFiles: files.length,
        reviewedLines: sum(reviewed),
        totalLines: sum(files),
    };
}
