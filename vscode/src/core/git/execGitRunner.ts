import { execFile } from 'node:child_process';
import { GitError, GitRunner } from './gitRunner';

/** `GitRunner` on top of a git executable, run in `root`. */
export class ExecGitRunner implements GitRunner {
    constructor(private readonly gitPath: string, private readonly root: string) {}

    run(args: readonly string[]): Promise<string> {
        return new Promise((resolve, reject) => {
            execFile(
                this.gitPath,
                ['-c', 'core.quotepath=false', ...args],
                {
                    cwd: this.root,
                    encoding: 'utf8',
                    maxBuffer: 256 * 1024 * 1024,
                    timeout: 60_000,
                    windowsHide: true,
                    // Reading must not take locks that would get in the way of the user's own git commands.
                    env: { ...process.env, GIT_OPTIONAL_LOCKS: '0' },
                },
                (error, stdout, stderr) => {
                    if (error) {
                        reject(new GitError(stderr.trim() || `git ${args.join(' ')} failed`));
                    } else {
                        resolve(stdout);
                    }
                },
            );
        });
    }
}
