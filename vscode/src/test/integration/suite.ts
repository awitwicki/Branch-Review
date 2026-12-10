import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import * as fs from 'node:fs';
import * as path from 'node:path';
import * as vscode from 'vscode';
import { findReview } from '../../core/reviewStateOps';
import { ReviewStore } from '../../core/storage/reviewStore';
import { SCHEME } from '../../diff/reviewContent';
import type { BranchReviewExtension } from '../../extension';

/** Entry point VS Code calls for `--extensionTestsPath`. Drives the real extension in a real window. */
export async function run(): Promise<void> {
    const root = process.env.BRANCH_REVIEW_TEST_REPO!;
    const git = (...args: string[]) => execFileSync('git', args, { cwd: root, encoding: 'utf8' }).trim();
    const store = ReviewStore.forWorkTree(root)!;

    const extension = vscode.extensions.getExtension<BranchReviewExtension>('branchreview.branch-review');
    assert.ok(extension, 'the extension is installed');
    const { service, view } = await extension.activate();
    const anyView = view as any;
    // A hidden view postpones its reloads.
    await vscode.commands.executeCommand('branchReview.view.focus');

    const labels = (node?: unknown) =>
        view.getChildren(node as never).map((child) => {
            const item = view.getTreeItem(child);
            return typeof item.label === 'string' ? item.label : path.posix.basename(item.resourceUri!.path);
        });
    const child = (label: string, parent?: unknown) => {
        const found = view.getChildren(parent as never).find((node) => {
            const item = view.getTreeItem(node);
            return (typeof item.label === 'string' ? item.label : path.posix.basename(item.resourceUri!.path)) === label;
        });
        assert.ok(found, `tree row '${label}'`);
        return found;
    };
    const message = () => anyView.view.message as string | undefined;
    const marks = () => findReview(store.load(), 'feature/x', 'main')?.marks.size ?? -1;

    step('contributed commands are registered');
    const commands = await vscode.commands.getCommands(true);
    for (const contributed of extension.packageJSON.contributes.commands) {
        assert.ok(commands.includes(contributed.command), contributed.command);
    }

    step('the repository is discovered and the list starts empty');
    await until(() => service.repositories().length === 1);
    assert.equal(fs.realpathSync(service.repositories()[0].rootUri.fsPath), root);
    assert.deepEqual(await service.summaries(), []);
    assert.ok(!fs.existsSync(path.join(root, '.git', 'branch-review.json')), 'reading creates no file');
    assert.deepEqual(await service.localBranches(root), ['feature/x', 'main']);
    // The Git extension reads HEAD a moment after it reports the repository.
    await until(() => service.currentBranch(service.repositories()[0].rootUri.fsPath) === 'main');

    step('a review opens without switching branches');
    const repositoryRoot = service.repositories()[0].rootUri.fsPath;
    const id = service.createReview(repositoryRoot, 'feature/x', 'main');
    await vscode.commands.executeCommand('branchReview.openReview', id);
    await until(() => view.getChildren().length > 0);
    assert.deepEqual(labels(), ['docs/deep', 'src']);
    assert.deepEqual(labels(child('src')), ['app', 'gone.ts']);
    assert.deepEqual(labels(child('app', child('src'))), ['main.ts', 'new-name.ts']);
    assert.match(message()!, /0% · 0 of 4 files/);
    assert.equal(git('rev-parse', '--abbrev-ref', 'HEAD'), 'main');

    step('rows show the kind of change and start unticked');
    const main = child('main.ts', child('app', child('src')));
    const mainItem = view.getTreeItem(main);
    assert.equal(mainItem.checkboxState, vscode.TreeItemCheckboxState.Unchecked);
    assert.equal(mainItem.description, '+2 −1');
    assert.equal(view.provideFileDecoration(mainItem.resourceUri!)?.badge, 'M');
    const renamed = view.getTreeItem(child('new-name.ts', child('app', child('src'))));
    assert.equal(view.provideFileDecoration(renamed.resourceUri!)?.badge, 'R');
    assert.match(String(renamed.description), /← src\/app\/old-name.ts/);
    assert.equal(view.provideFileDecoration(view.getTreeItem(child('gone.ts', child('src'))).resourceUri!)?.badge, 'D');

    step('ticking a file is persisted and counted by lines');
    anyView.onCheckboxes([[main, vscode.TreeItemCheckboxState.Checked]]);
    await until(() => marks() === 1);
    // main.ts weighs 3 lines of 3 + 1 (rename) + 1 (deleted) + 3 (added) = 8.
    assert.match(message()!, /37% · 1 of 4 files/);
    assert.equal(
        view.getTreeItem(child('main.ts', child('app', child('src')))).checkboxState,
        vscode.TreeItemCheckboxState.Checked,
    );
    assert.equal(view.getTreeItem(child('src')).checkboxState, vscode.TreeItemCheckboxState.Unchecked);

    step('ticking a folder ticks the files under it');
    anyView.onCheckboxes([[child('src'), vscode.TreeItemCheckboxState.Checked]]);
    await until(() => marks() === 3);
    assert.match(message()!, /62% · 3 of 4 files/);
    assert.equal(view.getTreeItem(child('src')).checkboxState, vscode.TreeItemCheckboxState.Checked);

    step('Hide Reviewed leaves only what is not ticked');
    await vscode.commands.executeCommand('branchReview.hideReviewed');
    assert.deepEqual(labels(), ['docs/deep']);
    await vscode.commands.executeCommand('branchReview.showReviewed');
    assert.deepEqual(labels(), ['docs/deep', 'src']);

    step('with Hide Reviewed on, ticking the selected file moves the selection and the diff to the next one');
    anyView.onCheckboxes([[child('src'), vscode.TreeItemCheckboxState.Unchecked]]);
    await until(() => marks() === 0);
    await vscode.commands.executeCommand('branchReview.hideReviewed');
    const selected = child('main.ts', child('app', child('src')));
    await anyView.view.reveal(selected, { select: true });
    await vscode.commands.executeCommand('branchReview.openDiff', (selected as any).file);
    await until(() => vscode.window.tabGroups.all.flatMap((group) => group.tabs).some((tab) => tab.label.includes('main.ts')));
    anyView.onCheckboxes([[selected, vscode.TreeItemCheckboxState.Checked]]);
    await until(() => anyView.view.selection[0]?.file?.path === 'src/app/new-name.ts');
    await until(() => vscode.window.tabGroups.all.flatMap((group) => group.tabs).some((tab) => tab.label.includes('new-name.ts')));
    assert.deepEqual(labels(child('app', child('src'))), ['new-name.ts']);
    assert.deepEqual(labels(), ['docs/deep', 'src']);
    await vscode.commands.executeCommand('branchReview.showReviewed');
    await vscode.commands.executeCommand('workbench.action.closeAllEditors');
    anyView.onCheckboxes([[child('src'), vscode.TreeItemCheckboxState.Checked]]);
    await until(() => marks() === 3);

    step('the diff shows both versions from the object database');
    await vscode.commands.executeCommand('branchReview.openDiff', anyView.review.diff.files.find((file: any) => file.path === 'src/app/main.ts'));
    const diffTab = await until(() =>
        vscode.window.tabGroups.all.flatMap((group) => group.tabs).find((tab) => tab.input instanceof vscode.TabInputTextDiff),
    );
    const input = diffTab.input as vscode.TabInputTextDiff;
    assert.equal(input.modified.scheme, SCHEME);
    assert.equal((await vscode.workspace.openTextDocument(input.original)).getText(), 'one\ntwo\nthree\n');
    const modified = await vscode.workspace.openTextDocument(input.modified);
    assert.equal(modified.getText(), 'one\nTWO\nthree\nfour\n');
    assert.equal(modified.languageId, 'typescript');
    assert.match(diffTab.label, /Review: main.ts/);

    step('a diff of a deleted file has an empty right side');
    await vscode.commands.executeCommand('branchReview.openDiff', anyView.review.diff.files.find((file: any) => file.path === 'src/gone.ts'));
    const goneTab = await until(() =>
        vscode.window.tabGroups.all.flatMap((group) => group.tabs).find((tab) => tab.label.includes('gone.ts')),
    );
    const gone = goneTab.input as vscode.TabInputTextDiff;
    assert.equal((await vscode.workspace.openTextDocument(gone.original)).getText(), 'bye\n');
    assert.equal((await vscode.workspace.openTextDocument(gone.modified)).getText(), '');

    step('content of an unknown repository or a forged blob id is refused');
    const forged = input.modified.with({ query: JSON.stringify({ root: repositoryRoot, blob: '--help', source: 'x', local: 'x' }) });
    await assert.rejects(Promise.resolve(vscode.workspace.openTextDocument(forged)));
    const foreign = input.modified.with({ query: JSON.stringify({ root: '/', blob: 'a'.repeat(40), source: 'x', local: 'x' }) });
    await assert.rejects(Promise.resolve(vscode.workspace.openTextDocument(foreign)));

    step('on the review branch: uncommitted group appears, Open File opens the local file');
    git('checkout', '-q', 'feature/x');
    fs.writeFileSync(path.join(root, 'README.md'), 'readme, edited\n');
    await until(() => service.currentBranch(repositoryRoot) === 'feature/x');
    await until(() => labels().join() === 'Uncommitted changes,Branch changes');
    assert.deepEqual(labels(child('Uncommitted changes')), ['README.md']);
    assert.equal(view.getTreeItem(child('README.md', child('Uncommitted changes'))).checkboxState, undefined);
    assert.deepEqual(labels(child('Branch changes')), ['docs/deep', 'src']);
    assert.match(message()!, /62% · 3 of 4 files/, 'uncommitted changes do not count');
    await vscode.commands.executeCommand('branchReview.openFile', input.modified);
    await until(() => vscode.window.activeTextEditor?.document.uri.scheme === 'file');
    assert.equal(fs.realpathSync(vscode.window.activeTextEditor!.document.uri.fsPath), path.join(root, 'src/app/main.ts'));

    step('a changed file loses its checkmark; the old content brings it back');
    git('checkout', '-q', '--', 'README.md');
    fs.writeFileSync(path.join(root, 'src/app/main.ts'), 'rewritten\n');
    git('commit', '-q', '-am', 'rewrite');
    await until(() => /of 4 files/.test(message() ?? '') && view.getTreeItem(child('main.ts', child('app', child('src')))).checkboxState === vscode.TreeItemCheckboxState.Unchecked);
    assert.equal(marks(), 3, 'the mark itself is kept');
    fs.writeFileSync(path.join(root, 'src/app/main.ts'), 'one\nTWO\nthree\nfour\n');
    git('commit', '-q', '-am', 'restore');
    await until(() => view.getTreeItem(child('main.ts', child('app', child('src')))).checkboxState === vscode.TreeItemCheckboxState.Checked);

    step('Back to Reviews closes the diff tabs and lists the review with its progress');
    await vscode.commands.executeCommand('branchReview.back');
    await until(() => labels().join() === 'feature/x → main');
    assert.equal(view.getTreeItem(view.getChildren()[0]).description, '62%');
    await until(() => !vscode.window.tabGroups.all.flatMap((group) => group.tabs).some((tab) => tab.input instanceof vscode.TabInputTextDiff));

    step('a missing target keeps the review with a message; a deleted source removes it');
    // An empty branch list means "not loaded", so one unrelated branch has to stay.
    git('checkout', '-q', '-b', 'keep');
    git('branch', '-q', '-D', 'main');
    await until(() => String(view.getTreeItem(view.getChildren()[0] ?? child('feature/x → main')).description).includes("Branch 'main' does not exist"));
    git('branch', '-q', '-D', 'feature/x');
    await until(() => view.getChildren().length === 0);
    assert.deepEqual(store.load().reviews, []);
    assert.equal(git('status', '--porcelain'), '', 'nothing of ours shows up in git status');
}

function step(name: string): void {
    console.log(`[branch-review] ${name}`);
}

/** Polls until `probe` returns something truthy. */
async function until<T>(probe: () => T | undefined | false, timeoutMs = 20_000): Promise<T> {
    const deadline = Date.now() + timeoutMs;
    let last: unknown;
    for (;;) {
        try {
            const value = probe();
            if (value) return value;
        } catch (e) {
            last = e;
        }
        if (Date.now() > deadline) throw new Error(`Timed out waiting for: ${probe}${last ? `\nlast error: ${last}` : ''}`);
        await new Promise((resolve) => setTimeout(resolve, 100));
    }
}
