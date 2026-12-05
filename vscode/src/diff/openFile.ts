import * as fs from 'node:fs';
import * as path from 'node:path';
import * as vscode from 'vscode';
import { isCurrentBranch } from '../core/reviewStateOps';
import { BranchReviewService } from '../ide/service';
import { strings } from '../ide/strings';
import { parseContentUri } from './reviewContent';

/**
 * "Open File" in a diff of review files.
 *
 * The diff shows the file as it is on the review's branch, and the file on disk is the same file
 * only while that branch is checked out - which can change while the diff stays open. So the
 * branch is checked at the moment of the jump: on the review's branch the local file opens at the
 * same line, otherwise a message explains why not and offers to check the branch out.
 */
export async function openLocalFile(service: BranchReviewService, uri?: vscode.Uri): Promise<void> {
    const editor = vscode.window.activeTextEditor;
    const target = uri ?? editor?.document.uri;
    const ref = target && parseContentUri(target);
    if (!ref) return;

    const current = service.currentBranch(ref.root);
    if (!isCurrentBranch(ref.source, current)) {
        await offerCheckout(service, ref.root, ref.source, current);
        return;
    }

    const file = path.join(ref.root, ref.local);
    if (!fs.existsSync(file)) {
        void vscode.window.showWarningMessage(strings.localFileMissing(ref.local));
        return;
    }
    // The line is meaningful only when the cursor is in a document of this same file.
    const line = editor && parseContentUri(editor.document.uri)?.local === ref.local ? editor.selection.active.line : 0;
    const position = new vscode.Position(line, 0);
    await vscode.window.showTextDocument(vscode.Uri.file(file), { selection: new vscode.Range(position, position) });
}

/** The checkout runs only when the user clicks the button - this is the only place where the extension can switch branches. */
async function offerCheckout(
    service: BranchReviewService,
    root: string,
    branch: string,
    current: string | null,
): Promise<void> {
    const text = current !== null ? strings.hintOtherBranch(branch, current) : strings.hintDetached(branch);
    const checkout = strings.hintCheckout(branch);
    if ((await vscode.window.showWarningMessage(text, checkout)) !== checkout) return;
    try {
        await service.repository(root)?.checkout(branch);
    } catch (e) {
        void vscode.window.showErrorMessage(strings.checkoutFailed(branch, e instanceof Error ? e.message : String(e)));
    }
}
