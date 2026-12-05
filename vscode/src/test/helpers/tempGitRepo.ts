import { execFileSync } from 'node:child_process';
import * as fs from 'node:fs';
import * as os from 'node:os';
import * as path from 'node:path';
import { ExecGitRunner } from '../../core/git/execGitRunner';
import { GitRunner } from '../../core/git/gitRunner';

/** A fresh temporary directory, with symlinks resolved so paths compare equal to what git prints. */
export function tempDir(): string {
    return fs.realpathSync(fs.mkdtempSync(path.join(os.tmpdir(), 'branch-review-')));
}

/** A real git repository in a temporary directory, driven through the `git` executable. */
export class TempGitRepo {
    readonly runner: GitRunner;

    constructor(readonly root: string) {
        fs.mkdirSync(root, { recursive: true });
        this.runner = new ExecGitRunner('git', root);
        this.git('init', '-q', '-b', 'main');
        this.git('config', 'user.name', 'Test');
        this.git('config', 'user.email', 'test@example.com');
        this.git('config', 'commit.gpgsign', 'false');
        this.git('config', 'core.autocrlf', 'false');
    }

    git(...args: string[]): string {
        return execFileSync('git', ['-c', 'core.quotepath=false', ...args], {
            cwd: this.root,
            encoding: 'utf8',
            stdio: ['ignore', 'pipe', 'pipe'],
        }).trim();
    }

    write(file: string, content: string | Uint8Array): void {
        const full = path.join(this.root, file);
        fs.mkdirSync(path.dirname(full), { recursive: true });
        fs.writeFileSync(full, content);
    }

    commitAll(message: string): string {
        this.git('add', '-A');
        this.git('commit', '-q', '--allow-empty', '-m', message);
        return this.git('rev-parse', 'HEAD');
    }
}
