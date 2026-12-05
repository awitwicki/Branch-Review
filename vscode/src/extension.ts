import * as vscode from 'vscode';
import { ChangedFile } from './core/model';
import { openLocalFile } from './diff/openFile';
import { ReviewContentProvider, SCHEME } from './diff/reviewContent';
import { BranchReviewService, ReviewId } from './ide/service';
import { ReviewView } from './ui/reviewView';

/** What `activate` hands out; used by the integration test. */
export interface BranchReviewExtension {
    readonly service: BranchReviewService;
    readonly view: ReviewView;
}

export async function activate(context: vscode.ExtensionContext): Promise<BranchReviewExtension> {
    const service = await BranchReviewService.create();
    const view = new ReviewView(context, service);
    const command = (id: string, handler: (...args: any[]) => unknown) => vscode.commands.registerCommand(id, handler);

    context.subscriptions.push(
        service,
        view,
        vscode.workspace.registerTextDocumentContentProvider(SCHEME, new ReviewContentProvider(service)),
        command('branchReview.newReview', () => view.newReview()),
        command('branchReview.refresh', () => view.refresh(true)),
        command('branchReview.back', () => view.back()),
        command('branchReview.hideReviewed', () => view.setHideReviewed(true)),
        command('branchReview.showReviewed', () => view.setHideReviewed(false)),
        command('branchReview.deleteReview', (node) => view.deleteReview(node)),
        command('branchReview.openReview', (id: ReviewId) => view.open(id)),
        command('branchReview.openDiff', (file: ChangedFile) => view.openDiff(file)),
        command('branchReview.openUncommitted', (uri: vscode.Uri) => view.openUncommitted(uri)),
        command('branchReview.openFile', (uri?: vscode.Uri) => openLocalFile(service, uri)),
    );
    return { service, view };
}

export function deactivate(): void {
    // Everything is disposed through the extension context.
}
