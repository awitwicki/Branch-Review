import * as path from 'node:path';
import * as vscode from 'vscode';
import { BranchReviewService, ReviewId } from '../ide/service';
import { strings } from '../ide/strings';

interface Item<T> extends vscode.QuickPickItem {
    readonly value: T;
}

/** Asks for the repository (when there are several) and the two local branches, then creates the review. */
export async function newReview(service: BranchReviewService): Promise<ReviewId | undefined> {
    const roots = service.repositories().map((repository) => repository.rootUri.fsPath);
    if (roots.length === 0) return undefined;

    let root = roots[0];
    if (roots.length > 1) {
        const items = roots.map((value) => ({ label: path.basename(value), description: value, value }));
        const chosen = await pick(strings.newReviewRepository, strings.newReviewRepositoryPlaceholder, items, undefined);
        if (chosen === undefined) return undefined;
        root = chosen;
    }

    const branches = await service.localBranches(root);
    if (branches.length < 2) {
        void vscode.window.showInformationMessage(strings.newReviewNoBranches);
        return undefined;
    }

    const current = service.currentBranch(root);
    const source = await pick(
        strings.newReviewSource,
        strings.newReviewSourcePlaceholder,
        branches.map((value) => ({ label: value, description: value === current ? strings.newReviewCurrent : undefined, value })),
        current ?? undefined,
    );
    if (source === undefined) return undefined;

    // No guess for the target: either the one chosen last time, or the user picks it.
    const lastTarget = service.lastTarget(root);
    const target = await pick(
        strings.newReviewTarget(source),
        strings.newReviewTargetPlaceholder,
        branches
            .filter((value) => value !== source)
            .map((value) => ({ label: value, description: value === lastTarget ? strings.newReviewLastUsed : undefined, value })),
        lastTarget ?? undefined,
    );
    if (target === undefined) return undefined;

    return service.createReview(root, source, target);
}

/** A quick pick with `active` highlighted, so that Enter accepts the default. */
function pick<T>(title: string, placeholder: string, items: Item<T>[], active: T | undefined): Promise<T | undefined> {
    return new Promise((resolve) => {
        const quickPick = vscode.window.createQuickPick<Item<T>>();
        quickPick.title = title;
        quickPick.placeholder = placeholder;
        quickPick.items = items;
        quickPick.matchOnDescription = true;
        const activeItem = items.find((item) => item.value === active);
        if (activeItem) quickPick.activeItems = [activeItem];
        let result: T | undefined;
        quickPick.onDidAccept(() => {
            result = quickPick.selectedItems[0]?.value;
            quickPick.hide();
        });
        quickPick.onDidHide(() => {
            quickPick.dispose();
            resolve(result);
        });
        quickPick.show();
    });
}
