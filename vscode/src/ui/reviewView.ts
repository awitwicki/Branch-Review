import * as path from 'node:path';
import * as vscode from 'vscode';
import { DirNode, buildFileTree, filesUnder } from '../core/fileTree';
import { ChangeKind, ChangedFile, fileMark, isReviewed, markKey } from '../core/model';
import { calculateProgress, percentOf } from '../core/progress';
import { visibleFiles } from '../core/reviewStateOps';
import { closeReviewDiffs, contentUri } from '../diff/reviewContent';
import { BranchReviewService, LoadedReview, ReviewError, ReviewId, ReviewSummary, sameReview } from '../ide/service';
import { strings } from '../ide/strings';
import { newReview } from './newReview';

export const VIEW_ID = 'branchReview.view';

/** Scheme of the tree rows of review files; it exists to give them status badges and colours. */
const ROW_SCHEME = 'branch-review-row';
const HIDE_REVIEWED_KEY = 'branchReview.hideReviewed';
const BAR_CELLS = 10;

/** A file with uncommitted changes; `path` is relative to the repository root, with slashes. */
interface LocalFile {
    readonly uri: vscode.Uri;
    readonly path: string;
}

type Group = 'branch' | 'uncommitted';

type Node =
    | { readonly type: 'review'; readonly summary: ReviewSummary }
    | { readonly type: 'group'; readonly group: Group }
    | { readonly type: 'branchDir'; readonly dir: DirNode<ChangedFile> }
    | { readonly type: 'localDir'; readonly dir: DirNode<LocalFile> }
    | { readonly type: 'file'; readonly file: ChangedFile }
    | { readonly type: 'local'; readonly file: LocalFile };

/**
 * The Branch Review view: the list of reviews, or one opened review with its tree of changed
 * files. Committed files have checkboxes. Uncommitted files, when shown, live in their own group
 * on top and have none.
 */
export class ReviewView implements vscode.TreeDataProvider<Node>, vscode.FileDecorationProvider, vscode.Disposable {
    private readonly treeChanged = new vscode.EventEmitter<void>();
    readonly onDidChangeTreeData = this.treeChanged.event;

    private readonly view: vscode.TreeView<Node>;
    private readonly disposables: vscode.Disposable[] = [this.treeChanged];

    private summaries: ReviewSummary[] = [];
    private currentId: ReviewId | undefined;
    private review: LoadedReview | undefined;
    private branchTree: DirNode<ChangedFile> = { name: '', path: '', dirs: [], files: [] };
    private localTree: DirNode<LocalFile> = { name: '', path: '', dirs: [], files: [] };
    private requests = 0;
    private stale = false;
    /** Writes of marks happen one at a time, in click order. */
    private writes: Promise<void> = Promise.resolve();

    constructor(private readonly context: vscode.ExtensionContext, private readonly service: BranchReviewService) {
        this.view = vscode.window.createTreeView(VIEW_ID, { treeDataProvider: this, showCollapseAll: true });
        this.disposables.push(
            this.view,
            this.view.onDidChangeCheckboxState((event) => this.onCheckboxes(event.items)),
            this.view.onDidChangeVisibility((event) => {
                if (event.visible && this.stale) this.refresh();
            }),
            vscode.window.registerFileDecorationProvider(this),
            service.onDidChange(() => this.refresh()),
            // Another IDE may have changed the shared state file meanwhile.
            vscode.window.onDidChangeWindowState((state) => {
                if (state.focused) service.signal();
            }),
        );
        void this.setContext('mode', 'list');
        void this.setContext('hideReviewed', this.hideReviewed);
        this.view.title = strings.viewTitleList;
        this.view.message = strings.loading;
        this.refresh(true);
    }

    dispose(): void {
        for (const disposable of this.disposables) disposable.dispose();
    }

    private get hideReviewed(): boolean {
        return this.context.workspaceState.get(HIDE_REVIEWED_KEY, false);
    }

    private setContext(key: string, value: unknown): Thenable<unknown> {
        return vscode.commands.executeCommand('setContext', `branchReview.${key}`, value);
    }

    // --- commands ---

    async newReview(): Promise<void> {
        await this.guarded(async () => {
            const id = await newReview(this.service);
            if (id) this.open(id);
        });
    }

    open(id: ReviewId): void {
        void closeReviewDiffs();
        this.currentId = id;
        this.review = undefined;
        void this.setContext('mode', 'review');
        this.view.title = strings.listRow(id.source, id.target);
        this.view.message = strings.loading;
        this.render();
        this.refresh(true);
    }

    /** Back to the list of reviews; the diff tabs of this review go away with it. */
    back(): void {
        void closeReviewDiffs();
        this.currentId = undefined;
        this.review = undefined;
        void this.setContext('mode', 'list');
        this.view.title = strings.viewTitleList;
        this.view.message = undefined;
        this.render();
        this.refresh(true);
    }

    async setHideReviewed(hide: boolean): Promise<void> {
        await this.context.workspaceState.update(HIDE_REVIEWED_KEY, hide);
        await this.setContext('hideReviewed', hide);
        this.showReview();
    }

    /** Deletes the review of a list row, the selected row, or the opened review - after a confirmation. */
    async deleteReview(node?: Node): Promise<void> {
        const selected = node ?? this.view.selection[0];
        const id = this.currentId ?? (selected?.type === 'review' ? selected.summary.id : undefined);
        if (!id) return;
        const answer = await vscode.window.showWarningMessage(
            strings.deleteConfirm(id.source, id.target),
            { modal: true },
            strings.deleteConfirmButton,
        );
        if (answer !== strings.deleteConfirmButton) return;
        await this.guarded(async () => {
            this.service.deleteReview(id);
            if (sameReview(this.currentId, id)) this.back();
        });
    }

    async openDiff(file: ChangedFile): Promise<void> {
        const review = this.review;
        if (!review) return;
        const { root, source } = review.id;
        const oldPath = file.oldPath ?? file.path;
        let left: vscode.Uri | undefined;
        let right: vscode.Uri | undefined;
        if (file.binary) {
            // The Git extension's documents can be shown by the image and binary viewers; ours are text.
            left = this.service.gitUri(vscode.Uri.file(path.join(root, oldPath)), review.diff.mergeBase);
            right = this.service.gitUri(vscode.Uri.file(path.join(root, file.path)), review.diff.head);
        }
        left ??= contentUri(oldPath, { root, source, blob: file.oldBlob, local: file.path, side: 'old' });
        right ??= contentUri(file.path, { root, source, blob: file.newBlob, local: file.path, side: 'new' });
        const title = strings.diffTitle(path.posix.basename(file.path), source);
        await vscode.commands.executeCommand('vscode.diff', left, right, title, { preview: true, preserveFocus: true });
    }

    async openUncommitted(uri: vscode.Uri): Promise<void> {
        try {
            await vscode.commands.executeCommand('git.openChange', uri);
        } catch {
            await vscode.commands.executeCommand('vscode.open', uri);
        }
    }

    // --- loading ---

    /** Reloads what is on screen: the opened review, or the list. Skipped while the view is hidden. */
    refresh(force = false): void {
        if (!force && !this.view.visible) {
            this.stale = true;
            return;
        }
        this.stale = false;
        const request = ++this.requests;
        const id = this.currentId;
        void (id ? this.loadReview(id, request) : this.loadList(request));
    }

    private async loadList(request: number): Promise<void> {
        let summaries: ReviewSummary[] = [];
        try {
            summaries = await this.service.summaries();
        } catch (e) {
            console.warn('Branch Review: cannot load reviews', e);
        }
        if (request !== this.requests || this.currentId) return;
        this.summaries = summaries;
        this.view.message = undefined;
        await this.setContext('hasGit', this.service.repositories().length > 0);
        await this.setContext('ready', true);
        this.render();
    }

    private async loadReview(id: ReviewId, request: number): Promise<void> {
        let loaded: LoadedReview | undefined;
        let problem = '';
        try {
            loaded = await this.service.load(id);
        } catch (e) {
            if (!(e instanceof ReviewError)) console.warn('Branch Review: cannot load the review', e);
            problem = e instanceof Error ? e.message : String(e);
        }
        if (request !== this.requests || !sameReview(id, this.currentId)) return;
        this.review = loaded;
        if (loaded) {
            this.showReview();
        } else {
            this.view.message = problem;
            this.render();
        }
    }

    /** Pushes the current review into the tree, the checkboxes and the progress line. */
    private showReview(): void {
        const review = this.review;
        if (!review) return;
        const { progress, diff, id } = review;
        const percent = percentOf(progress);
        const filled = Math.floor((percent * BAR_CELLS) / 100);
        const line = `${'▰'.repeat(filled)}${'▱'.repeat(BAR_CELLS - filled)}  ${strings.progress(percent, progress.reviewedFiles, progress.totalFiles)}`;
        if (diff.files.length === 0) {
            this.view.message = strings.reviewEmpty(id.target, id.source);
        } else if (this.hideReviewed && progress.reviewedFiles === progress.totalFiles) {
            this.view.message = `${line}  ·  ${strings.allHidden}`;
        } else {
            this.view.message = line;
        }
        this.render();
    }

    private render(): void {
        const review = this.review;
        const committed = review ? visibleFiles(review.diff.files, review.marks, this.hideReviewed) : [];
        const local = review?.isCurrentBranch ? this.localFiles(review.id.root) : [];
        this.branchTree = buildFileTree(committed, (file) => file.path);
        this.localTree = buildFileTree(local, (file) => file.path);
        this.treeChanged.fire();
    }

    private localFiles(root: string): LocalFile[] {
        return this.service
            .uncommittedFiles(root)
            .map((uri) => ({ uri, path: path.relative(root, uri.fsPath).split(path.sep).join('/') }))
            .filter((file) => !file.path.startsWith('../'));
    }

    // --- checkboxes ---

    private onCheckboxes(items: ReadonlyArray<[Node, vscode.TreeItemCheckboxState]>): void {
        const ticked: ChangedFile[] = [];
        const unticked: ChangedFile[] = [];
        for (const [node, state] of items) {
            // Ticking a folder ticks the files under it.
            const files = node.type === 'file' ? [node.file] : node.type === 'branchDir' ? filesUnder(node.dir) : [];
            (state === vscode.TreeItemCheckboxState.Checked ? ticked : unticked).push(...files);
        }
        this.toggle(ticked, true);
        this.toggle(unticked, false);
    }

    /** The user ticked or unticked checkboxes: update the screen at once, then persist. */
    private toggle(files: ChangedFile[], marked: boolean): void {
        const current = this.review;
        if (!current || files.length === 0) return;
        const marks = new Set(current.marks);
        for (const file of files) {
            if (marked) marks.add(markKey(fileMark(file)));
            else marks.delete(markKey(fileMark(file)));
        }
        this.review = { ...current, marks, progress: calculateProgress(current.diff.files, marks) };
        // A reload that is already running read the marks before this click; drop its result.
        // The write below triggers a fresh one.
        this.requests++;
        this.showReview();

        const id = current.id;
        this.writes = this.writes.then(() => {
            try {
                this.service.setMarked(id, files, marked);
            } catch (e) {
                void vscode.window.showErrorMessage(e instanceof Error ? e.message : String(e));
                this.refresh(true);
            }
        });
    }

    private async guarded(action: () => Promise<void>): Promise<void> {
        try {
            await action();
        } catch (e) {
            if (!(e instanceof ReviewError)) throw e;
            void vscode.window.showErrorMessage(e.message);
        }
    }

    // --- tree ---

    getChildren(node?: Node): Node[] {
        if (!node) {
            if (!this.currentId) return this.summaries.map((summary) => ({ type: 'review', summary }));
            if (this.localTree.dirs.length + this.localTree.files.length === 0) return branchChildren(this.branchTree);
            return [
                { type: 'group', group: 'uncommitted' },
                { type: 'group', group: 'branch' },
            ];
        }
        switch (node.type) {
            case 'group':
                return node.group === 'branch' ? branchChildren(this.branchTree) : localChildren(this.localTree);
            case 'branchDir':
                return branchChildren(node.dir);
            case 'localDir':
                return localChildren(node.dir);
            default:
                return [];
        }
    }

    getTreeItem(node: Node): vscode.TreeItem {
        switch (node.type) {
            case 'review':
                return this.reviewItem(node.summary);
            case 'group': {
                const label = node.group === 'branch' ? strings.groupBranch : strings.groupUncommitted;
                const item = new vscode.TreeItem(label, vscode.TreeItemCollapsibleState.Expanded);
                item.id = `group:${node.group}`;
                return item;
            }
            case 'branchDir': {
                const item = dirItem(node.dir, 'branch');
                const marks = this.review?.marks ?? new Set<string>();
                item.checkboxState = checkbox(filesUnder(node.dir).every((file) => isReviewed(file, marks)));
                return item;
            }
            case 'localDir':
                return dirItem(node.dir, 'uncommitted');
            case 'file':
                return this.fileItem(node.file);
            case 'local': {
                const item = new vscode.TreeItem(node.file.uri, vscode.TreeItemCollapsibleState.None);
                item.id = `local:${node.file.path}`;
                item.command = { command: 'branchReview.openUncommitted', title: '', arguments: [node.file.uri] };
                return item;
            }
        }
    }

    private reviewItem(summary: ReviewSummary): vscode.TreeItem {
        const { id, progress, problem } = summary;
        const item = new vscode.TreeItem(strings.listRow(id.source, id.target), vscode.TreeItemCollapsibleState.None);
        item.id = `review:${id.root}:${id.source}:${id.target}`;
        item.contextValue = 'review';
        item.command = { command: 'branchReview.openReview', title: '', arguments: [id] };
        const repository = this.service.repositories().length > 1 ? path.basename(id.root) : '';
        const status = progress ? strings.listPercent(percentOf(progress)) : problem ?? '';
        item.description = [repository, status].filter((part) => part !== '').join('  ·  ');
        item.iconPath = progress
            ? new vscode.ThemeIcon(progress.totalFiles > 0 && progress.reviewedFiles === progress.totalFiles ? 'pass' : 'git-branch')
            : new vscode.ThemeIcon('warning', new vscode.ThemeColor('list.warningForeground'));
        item.tooltip = progress
            ? strings.progress(percentOf(progress), progress.reviewedFiles, progress.totalFiles)
            : problem ?? undefined;
        return item;
    }

    private fileItem(file: ChangedFile): vscode.TreeItem {
        const item = new vscode.TreeItem(
            vscode.Uri.from({ scheme: ROW_SCHEME, path: '/' + file.path, query: file.kind }),
            vscode.TreeItemCollapsibleState.None,
        );
        item.id = `file:${file.path}`;
        item.checkboxState = checkbox(isReviewed(file, this.review?.marks ?? new Set<string>()));
        item.command = { command: 'branchReview.openDiff', title: '', arguments: [file] };
        const stats = file.binary ? strings.fileBinary : strings.fileStats(file.added, file.deleted);
        item.description = file.oldPath ? `${stats}  ${strings.fileRenamedFrom(file.oldPath)}` : stats;
        item.tooltip = `${file.path}\n${strings.kindLabel[file.kind]} · ${stats}`;
        return item;
    }

    // --- status badges of review files ---

    provideFileDecoration(uri: vscode.Uri): vscode.FileDecoration | undefined {
        if (uri.scheme !== ROW_SCHEME) return undefined;
        const decoration = DECORATIONS[uri.query as ChangeKind];
        return decoration && new vscode.FileDecoration(decoration[0], strings.kindLabel[uri.query as ChangeKind], new vscode.ThemeColor(decoration[1]));
    }
}

const DECORATIONS: Partial<Record<ChangeKind, [badge: string, color: string]>> = {
    ADDED: ['A', 'gitDecoration.addedResourceForeground'],
    MODIFIED: ['M', 'gitDecoration.modifiedResourceForeground'],
    DELETED: ['D', 'gitDecoration.deletedResourceForeground'],
    RENAMED: ['R', 'gitDecoration.renamedResourceForeground'],
    COPIED: ['C', 'gitDecoration.addedResourceForeground'],
    TYPE_CHANGED: ['T', 'gitDecoration.modifiedResourceForeground'],
};

function branchChildren(dir: DirNode<ChangedFile>): Node[] {
    return [
        ...dir.dirs.map((child): Node => ({ type: 'branchDir', dir: child })),
        ...dir.files.map((file): Node => ({ type: 'file', file })),
    ];
}

function localChildren(dir: DirNode<LocalFile>): Node[] {
    return [
        ...dir.dirs.map((child): Node => ({ type: 'localDir', dir: child })),
        ...dir.files.map((file): Node => ({ type: 'local', file })),
    ];
}

function dirItem(dir: DirNode<unknown>, group: Group): vscode.TreeItem {
    const item = new vscode.TreeItem(dir.name, vscode.TreeItemCollapsibleState.Expanded);
    item.id = `dir:${group}:${dir.path}`;
    item.iconPath = vscode.ThemeIcon.Folder;
    item.resourceUri = vscode.Uri.from({ scheme: ROW_SCHEME, path: '/' + dir.path });
    item.tooltip = dir.path;
    return item;
}

function checkbox(checked: boolean): vscode.TreeItemCheckboxState {
    return checked ? vscode.TreeItemCheckboxState.Checked : vscode.TreeItemCheckboxState.Unchecked;
}
