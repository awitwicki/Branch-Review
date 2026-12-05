import * as vscode from 'vscode';
import { listLocalBranches, loadBranchDiff } from '../core/git/branchDiffLoader';
import { ExecGitRunner } from '../core/git/execGitRunner';
import { BranchNotFoundError, GitError, GitRunner, NoMergeBaseError } from '../core/git/gitRunner';
import { BranchDiff, ChangedFile, MarkSet, ReviewState, fileMark } from '../core/model';
import { Progress, calculateProgress } from '../core/progress';
import { findReview, isCurrentBranch, pruned, withMarks, withReview, withoutReview } from '../core/reviewStateOps';
import { commonGitDir } from '../core/storage/gitDirLocator';
import { ReviewStore } from '../core/storage/reviewStore';
import { GitApi, GitExtension, Repository } from './gitApi';
import { strings } from './strings';

/** Identifies a review: a repository root (a file system path) plus the "my branch -> target branch" pair. */
export interface ReviewId {
    readonly root: string;
    readonly source: string;
    readonly target: string;
}

export function sameReview(a: ReviewId | undefined, b: ReviewId | undefined): boolean {
    return a !== undefined && b !== undefined && a.root === b.root && a.source === b.source && a.target === b.target;
}

/** A row of the review list. `progress` is null when the review cannot be computed; `problem` says why. */
export interface ReviewSummary {
    readonly id: ReviewId;
    readonly progress: Progress | null;
    readonly problem: string | null;
}

/** Everything the view needs to show one review. */
export interface LoadedReview {
    readonly id: ReviewId;
    readonly diff: BranchDiff;
    readonly marks: MarkSet;
    readonly progress: Progress;
    readonly isCurrentBranch: boolean;
}

/** A failure that can be shown to the user as is. */
export class ReviewError extends Error {}

const DEBOUNCE_MS = 300;

/**
 * Entry point of the extension's logic for one window: owns the per-repository stores, computes
 * branch diffs and tells the UI when something changed.
 *
 * Repositories, the current branch, uncommitted changes and the checkout come from the built-in
 * Git extension. The diff itself needs plumbing commands that its API does not offer, so those run
 * through the same git executable the Git extension uses. All of them only read.
 */
export class BranchReviewService implements vscode.Disposable {
    private readonly changeEmitter = new vscode.EventEmitter<void>();
    /** Fires, debounced, after a repository or the stored reviews changed. */
    readonly onDidChange = this.changeEmitter.event;

    private readonly disposables: vscode.Disposable[] = [this.changeEmitter];
    private readonly repositoryListeners = new Map<Repository, vscode.Disposable>();
    private readonly stores = new Map<string, ReviewStore | null>();
    private api: GitApi | undefined;
    private timer: NodeJS.Timeout | undefined;

    static async create(): Promise<BranchReviewService> {
        const service = new BranchReviewService();
        const extension = vscode.extensions.getExtension<GitExtension>('vscode.git');
        if (extension) {
            const git = extension.isActive ? extension.exports : await extension.activate();
            service.disposables.push(git.onDidChangeEnablement((enabled) => service.connect(enabled ? git : undefined)));
            service.connect(git.enabled ? git : undefined);
        }
        return service;
    }

    private connect(git: GitExtension | undefined): void {
        for (const listener of this.repositoryListeners.values()) listener.dispose();
        this.repositoryListeners.clear();
        this.api = git?.getAPI(1);
        const api = this.api;
        if (api) {
            const watch = (repository: Repository) => {
                const listeners = [repository.state.onDidChange(() => this.signal())];
                // The Git extension can miss a change of refs that lands while it is refreshing itself
                // (a branch deleted from a terminal, say), so the refs are watched directly as well.
                const gitDir = commonGitDir(repository.rootUri.fsPath);
                if (gitDir) {
                    const pattern = new vscode.RelativePattern(vscode.Uri.file(gitDir), '{HEAD,packed-refs,refs/heads/**}');
                    const watcher = vscode.workspace.createFileSystemWatcher(pattern);
                    const signal = () => this.signal();
                    listeners.push(watcher, watcher.onDidCreate(signal), watcher.onDidChange(signal), watcher.onDidDelete(signal));
                }
                this.repositoryListeners.set(repository, vscode.Disposable.from(...listeners));
                this.signal();
            };
            api.repositories.forEach(watch);
            this.disposables.push(
                api.onDidOpenRepository(watch),
                api.onDidCloseRepository((repository) => {
                    this.repositoryListeners.get(repository)?.dispose();
                    this.repositoryListeners.delete(repository);
                    this.signal();
                }),
            );
        }
        this.signal();
    }

    /** Asks for a debounced `onDidChange`. */
    signal(): void {
        if (this.timer) clearTimeout(this.timer);
        this.timer = setTimeout(() => this.changeEmitter.fire(), DEBOUNCE_MS);
    }

    dispose(): void {
        if (this.timer) clearTimeout(this.timer);
        for (const listener of this.repositoryListeners.values()) listener.dispose();
        for (const disposable of this.disposables) disposable.dispose();
    }

    repositories(): Repository[] {
        return this.api?.repositories ?? [];
    }

    repository(root: string): Repository | undefined {
        return this.repositories().find((repository) => repository.rootUri.fsPath === root);
    }

    /**
     * Name of the branch checked out in `root`; null on a detached HEAD, for an unknown root, and
     * during a rebase - the working tree does not represent the branch then.
     */
    currentBranch(root: string): string | null {
        const state = this.repository(root)?.state;
        if (!state || state.rebaseCommit) return null;
        return state.HEAD?.name ?? null;
    }

    /** Files with uncommitted changes in `root`: staged, unstaged, untracked and conflicting. */
    uncommittedFiles(root: string): vscode.Uri[] {
        const state = this.repository(root)?.state;
        if (!state) return [];
        const byPath = new Map<string, vscode.Uri>();
        const groups = [state.mergeChanges, state.indexChanges, state.workingTreeChanges, state.untrackedChanges ?? []];
        for (const change of groups.flat()) byPath.set(change.uri.fsPath, change.uri);
        return [...byPath.values()];
    }

    /** Runs read-only git commands in `root`. */
    runner(root: string): GitRunner {
        return new ExecGitRunner(this.api?.git.path ?? 'git', root);
    }

    /** A URI the Git extension serves: `file` as it is in commit `ref`. */
    gitUri(file: vscode.Uri, ref: string): vscode.Uri | undefined {
        return this.api?.toGitUri(file, ref);
    }

    async localBranches(root: string): Promise<string[]> {
        try {
            return [...(await listLocalBranches(this.runner(root)))].sort();
        } catch (e) {
            if (e instanceof GitError) return [];
            throw e;
        }
    }

    lastTarget(root: string): string | null {
        try {
            return this.store(root)?.load().lastTarget ?? null;
        } catch {
            return null;
        }
    }

    /** All reviews of all repositories, after dropping the ones whose branch was deleted. */
    async summaries(): Promise<ReviewSummary[]> {
        const result: ReviewSummary[] = [];
        for (const repository of this.repositories()) {
            const root = repository.rootUri.fsPath;
            const store = this.store(root);
            if (!store) continue;
            const git = this.runner(root);
            let state: ReviewState;
            try {
                // Loading first keeps repositories without reviews free of any file of ours.
                state = store.load();
                if (state.reviews.length > 0) {
                    try {
                        const branches = await listLocalBranches(git);
                        state = store.update((current) => pruned(current, branches));
                    } catch (e) {
                        if (!(e instanceof GitError)) throw e;
                    }
                }
            } catch (e) {
                console.warn(`Branch Review: cannot read review data of ${root}`, e);
                continue;
            }
            for (const review of state.reviews) {
                const id = { root, source: review.source, target: review.target };
                try {
                    const diff = await loadBranchDiff(git, review.source, review.target);
                    result.push({ id, progress: calculateProgress(diff.files, review.marks), problem: null });
                } catch (e) {
                    if (!(e instanceof GitError)) throw e;
                    result.push({ id, progress: null, problem: describe(e) });
                }
            }
        }
        return result;
    }

    createReview(root: string, source: string, target: string): ReviewId {
        this.mutate(root, (state) => withReview(state, source, target));
        return { root, source, target };
    }

    deleteReview(id: ReviewId): void {
        this.mutate(id.root, (state) => withoutReview(state, id.source, id.target));
    }

    /** Rejects with a `ReviewError` carrying a message for the user if the review cannot be shown. */
    async load(id: ReviewId): Promise<LoadedReview> {
        const store = this.store(id.root);
        if (!store) throw new ReviewError(strings.errorNoRepository);
        let state: ReviewState;
        try {
            state = store.load();
        } catch (e) {
            throw new ReviewError(strings.errorCannotRead(messageOf(e)));
        }
        const review = findReview(state, id.source, id.target);
        if (!review) throw new ReviewError(strings.errorReviewDeleted);
        let diff: BranchDiff;
        try {
            diff = await loadBranchDiff(this.runner(id.root), id.source, id.target);
        } catch (e) {
            if (!(e instanceof GitError)) throw e;
            throw new ReviewError(describe(e));
        }
        return {
            id,
            diff,
            marks: review.marks,
            progress: calculateProgress(diff.files, review.marks),
            isCurrentBranch: isCurrentBranch(id.source, this.currentBranch(id.root)),
        };
    }

    /** Sets or clears the mark of each file's current content. */
    setMarked(id: ReviewId, files: readonly ChangedFile[], marked: boolean): void {
        const marks = files.map(fileMark);
        this.mutate(id.root, (state) =>
            marked ? withMarks(state, id.source, id.target, marks, []) : withMarks(state, id.source, id.target, [], marks),
        );
    }

    private mutate(root: string, transform: (state: ReviewState) => ReviewState): void {
        const store = this.store(root);
        if (!store) throw new ReviewError(strings.errorNoRepository);
        try {
            store.update(transform);
        } catch (e) {
            throw new ReviewError(strings.errorCannotSave(messageOf(e)));
        }
        this.signal();
    }

    private store(root: string): ReviewStore | null {
        let store = this.stores.get(root);
        if (store === undefined) {
            store = ReviewStore.forWorkTree(root);
            // "Not a repository" is not remembered: the folder may become one.
            if (store) this.stores.set(root, store);
        }
        return store;
    }
}

function describe(e: GitError): string {
    if (e instanceof BranchNotFoundError) return strings.errorBranchMissing(e.branch);
    if (e instanceof NoMergeBaseError) return strings.errorNoMergeBase(e.source, e.target);
    return e.message || strings.errorGitFailed;
}

function messageOf(e: unknown): string {
    return e instanceof Error ? e.message : String(e);
}
