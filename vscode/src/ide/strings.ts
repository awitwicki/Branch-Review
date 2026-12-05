/**
 * Every user-visible string of the extension's code. Titles of commands, views and welcome
 * screens live in `package.json`.
 */
export const strings = {
    viewTitleList: 'Reviews',
    loading: 'Loading…',

    listRow: (source: string, target: string) => `${source} → ${target}`,
    listPercent: (percent: number) => `${percent}%`,

    deleteConfirm: (source: string, target: string) => `Delete review '${source} → ${target}' and its checkmarks?`,
    deleteConfirmButton: 'Delete',

    newReviewRepository: 'New Review: repository',
    newReviewSource: 'New Review: my branch',
    newReviewTarget: (source: string) => `New Review: target branch for '${source}'`,
    newReviewRepositoryPlaceholder: 'Choose the repository',
    newReviewSourcePlaceholder: 'Choose the branch to review',
    newReviewTargetPlaceholder: 'Choose the branch it will be merged into',
    newReviewCurrent: 'current',
    newReviewLastUsed: 'last used',
    newReviewNoBranches: 'A review needs two local branches, and this repository has fewer.',

    progress: (percent: number, reviewed: number, total: number) => `${percent}% · ${reviewed} of ${total} files`,
    reviewEmpty: (target: string, source: string) => `No changes between ${target} and ${source}`,
    allHidden: 'All files are reviewed',
    groupUncommitted: 'Uncommitted changes',
    groupBranch: 'Branch changes',
    fileStats: (added: number, deleted: number) => `+${added} −${deleted}`,
    fileBinary: 'binary',
    fileRenamedFrom: (oldPath: string) => `← ${oldPath}`,
    kindLabel: {
        ADDED: 'Added',
        MODIFIED: 'Modified',
        DELETED: 'Deleted',
        RENAMED: 'Renamed',
        COPIED: 'Copied',
        TYPE_CHANGED: 'Type changed',
    },

    diffTitle: (name: string, source: string) => `Review: ${name} (${source})`,
    hintOtherBranch: (branch: string, current: string) =>
        `This review is for branch '${branch}', but '${current}' is checked out. The local file may differ.`,
    hintDetached: (branch: string) =>
        `This review is for branch '${branch}', but no branch is checked out. The local file may differ.`,
    hintCheckout: (branch: string) => `Checkout '${branch}'`,
    localFileMissing: (path: string) => `'${path}' does not exist in the working tree.`,
    checkoutFailed: (branch: string, reason: string) => `Cannot check out '${branch}': ${reason}`,

    errorNoRepository: 'This directory is not a Git repository',
    errorReviewDeleted: 'This review no longer exists',
    errorBranchMissing: (branch: string) => `Branch '${branch}' does not exist`,
    errorNoMergeBase: (source: string, target: string) => `Branches '${source}' and '${target}' have no common ancestor`,
    errorGitFailed: 'Git command failed',
    errorCannotRead: (reason: string) => `Cannot read review data: ${reason}`,
    errorCannotSave: (reason: string) => `Cannot save review data: ${reason}`,
    errorUnknownContent: 'This content does not belong to an open repository',
};
