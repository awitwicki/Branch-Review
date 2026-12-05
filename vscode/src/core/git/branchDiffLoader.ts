import { BranchDiff, ChangedFile } from '../model';
import { parseNumstat, parseRawDiff } from './diffParsers';
import { BranchNotFoundError, GitError, GitRunner, NoMergeBaseError } from './gitRunner';

/** Computes what a branch changed since it forked from its target. Never touches the working tree. */
export async function loadBranchDiff(git: GitRunner, source: string, target: string): Promise<BranchDiff> {
    const head = await resolveBranch(git, source);
    const targetHead = await resolveBranch(git, target);
    const mergeBase = await quiet(git, ['merge-base', targetHead, head]);
    if (mergeBase === '') throw new NoMergeBaseError(source, target);

    const raw = parseRawDiff(await git.run(['diff', '--raw', '-z', '--no-abbrev', '-M', mergeBase, head, '--']));
    const stats = new Map(
        parseNumstat(await git.run(['diff', '--numstat', '-z', '-M', mergeBase, head, '--'])).map((entry) => [
            entry.path,
            entry,
        ]),
    );

    const files: ChangedFile[] = raw
        .map((entry) => {
            const stat = stats.get(entry.path);
            return {
                path: entry.path,
                oldPath: entry.oldPath,
                kind: entry.kind,
                oldBlob: entry.oldBlob,
                newBlob: entry.newBlob,
                added: stat?.added ?? 0,
                deleted: stat?.deleted ?? 0,
                binary: stat?.binary ?? false,
            };
        })
        .sort((a, b) => (a.path < b.path ? -1 : a.path > b.path ? 1 : 0));
    return { mergeBase, head, files };
}

export async function listLocalBranches(git: GitRunner): Promise<Set<string>> {
    // Not %(refname:short): that prints "heads/x" when a tag or remote ref is also called "x".
    const output = await git.run(['for-each-ref', '--format=%(refname:lstrip=2)', 'refs/heads']);
    return new Set(
        output
            .split('\n')
            .map((line) => line.trim())
            .filter((line) => line !== ''),
    );
}

async function resolveBranch(git: GitRunner, branch: string): Promise<string> {
    const sha = await quiet(git, ['rev-parse', '--verify', '--quiet', `refs/heads/${branch}^{commit}`]);
    if (sha === '') throw new BranchNotFoundError(branch);
    return sha;
}

/** Trimmed output, or an empty string when the command fails. */
async function quiet(git: GitRunner, args: string[]): Promise<string> {
    try {
        return (await git.run(args)).trim();
    } catch (e) {
        if (e instanceof GitError) return '';
        throw e;
    }
}
