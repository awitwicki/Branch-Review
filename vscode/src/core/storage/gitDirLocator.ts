import * as fs from 'node:fs';
import * as path from 'node:path';

const GITDIR_PREFIX = 'gitdir:';

/**
 * Common git directory for a working tree root - the one shared by all working trees of a
 * repository - or `null` if there is none.
 *
 * - `.git` is a directory: that directory.
 * - `.git` is a file (linked worktree, submodule): follow its `gitdir:` line, then the
 *   `commondir` file inside it if present (linked worktrees have one, submodules do not).
 */
export function commonGitDir(workTreeRoot: string): string | null {
    const dotGit = path.join(workTreeRoot, '.git');
    try {
        if (isDirectory(dotGit)) return path.normalize(dotGit);
        if (isFile(dotGit)) return fromGitFile(workTreeRoot, dotGit);
        return null;
    } catch {
        return null;
    }
}

function fromGitFile(workTreeRoot: string, dotGit: string): string | null {
    const line = fs
        .readFileSync(dotGit, 'utf8')
        .split(/\r?\n/)
        .find((candidate) => candidate.startsWith(GITDIR_PREFIX));
    if (line === undefined) return null;
    const gitDir = path.resolve(workTreeRoot, line.substring(GITDIR_PREFIX.length).trim());
    // The `.git` file is part of the project and may point anywhere; only accept a real git directory.
    if (!isGitDir(gitDir)) return null;

    const commonDirFile = path.join(gitDir, 'commondir');
    if (!isFile(commonDirFile)) return gitDir;
    const common = path.resolve(gitDir, fs.readFileSync(commonDirFile, 'utf8').trim());
    return isGitDir(common) ? common : gitDir;
}

function isGitDir(dir: string): boolean {
    return isDirectory(dir) && isFile(path.join(dir, 'HEAD'));
}

function isDirectory(file: string): boolean {
    return fs.statSync(file, { throwIfNoEntry: false })?.isDirectory() ?? false;
}

function isFile(file: string): boolean {
    return fs.statSync(file, { throwIfNoEntry: false })?.isFile() ?? false;
}
