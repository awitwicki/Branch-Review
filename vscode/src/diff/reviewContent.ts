import * as vscode from 'vscode';
import { GitError } from '../core/git/gitRunner';
import { isZeroBlob } from '../core/model';
import { BranchReviewService } from '../ide/service';
import { strings } from '../ide/strings';

/** Scheme of the read-only documents shown on both sides of a review diff. */
export const SCHEME = 'branch-review';

/** What a review document shows and where it belongs; travels in the query of its URI. */
export interface ContentRef {
    /** Repository root. */
    readonly root: string;
    /** Blob with the content. */
    readonly blob: string;
    /** Branch of the review. */
    readonly source: string;
    /** Path, relative to the root, of the local file "Open File" leads to. */
    readonly local: string;
    /** Keeps the two sides distinct when they show the same blob at the same path (a mode change). */
    readonly side: 'old' | 'new';
}

/** `displayPath` is the file's path at that side of the diff; it gives the document its name and language. */
export function contentUri(displayPath: string, ref: ContentRef): vscode.Uri {
    return vscode.Uri.from({ scheme: SCHEME, path: '/' + displayPath, query: JSON.stringify(ref) });
}

export function parseContentUri(uri: vscode.Uri): ContentRef | undefined {
    if (uri.scheme !== SCHEME) return undefined;
    try {
        const ref = JSON.parse(uri.query) as Partial<ContentRef>;
        if (
            typeof ref.root === 'string' &&
            typeof ref.blob === 'string' &&
            typeof ref.source === 'string' &&
            typeof ref.local === 'string'
        ) {
            return { root: ref.root, blob: ref.blob, source: ref.source, local: ref.local, side: ref.side === 'old' ? 'old' : 'new' };
        }
    } catch {
        // Not one of ours.
    }
    return undefined;
}

/** Serves file contents by blob id, straight from the object database: no checkout, no working tree. */
export class ReviewContentProvider implements vscode.TextDocumentContentProvider {
    constructor(private readonly service: BranchReviewService) {}

    async provideTextDocumentContent(uri: vscode.Uri): Promise<string> {
        const ref = parseContentUri(uri);
        // A URI can come from anywhere (a restored tab, another extension): the blob id ends up on a
        // git command line and the root decides where git runs, so both are checked.
        if (!ref || !/^[0-9a-f]{40,64}$/.test(ref.blob) || !this.service.repository(ref.root)) {
            throw new Error(strings.errorUnknownContent);
        }
        if (isZeroBlob(ref.blob)) return '';
        try {
            return await this.service.runner(ref.root).run(['cat-file', 'blob', ref.blob]);
        } catch (e) {
            throw new Error(e instanceof GitError && e.message ? e.message : strings.errorGitFailed);
        }
    }
}

/** Closes the diff tabs of reviews, in every editor group. */
export async function closeReviewDiffs(): Promise<void> {
    const tabs = vscode.window.tabGroups.all
        .flatMap((group) => group.tabs)
        .filter((tab) => tab.input instanceof vscode.TabInputTextDiff && tab.input.modified.scheme === SCHEME);
    if (tabs.length > 0) await vscode.window.tabGroups.close(tabs, true);
}

/** Whether a diff tab of a review shows one of these files; `paths` are relative to the repository root. */
export function isReviewDiffOpen(root: string, paths: readonly string[]): boolean {
    return vscode.window.tabGroups.all
        .flatMap((group) => group.tabs)
        .some((tab) => {
            if (!(tab.input instanceof vscode.TabInputTextDiff)) return false;
            const ref = parseContentUri(tab.input.modified);
            return ref !== undefined && ref.root === root && paths.includes(ref.local);
        });
}
