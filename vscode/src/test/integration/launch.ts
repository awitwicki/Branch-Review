import { spawnSync } from 'node:child_process';
import * as fs from 'node:fs';
import * as path from 'node:path';
import { TempGitRepo, tempDir } from '../helpers/tempGitRepo';

/*
 * Runs the integration suite inside a real VS Code: `node out/test/integration/launch.js <VS Code executable>`.
 * The window uses throwaway profile and extension directories, so it does not touch the user's setup.
 */

const executable = process.argv[2] ?? process.env.VSCODE_EXECUTABLE;
if (!executable) {
    console.error('Pass the path of the VS Code executable (the Electron binary, not the `code` script).');
    process.exit(2);
}

const base = tempDir();
const repo = new TempGitRepo(path.join(base, 'repo'));
repo.write('README.md', 'readme\n');
repo.write('src/app/main.ts', 'one\ntwo\nthree\n');
repo.write('src/app/old-name.ts', 'same content\nline two\n');
repo.write('src/gone.ts', 'bye\n');
repo.commitAll('base');
repo.git('checkout', '-q', '-b', 'feature/x');
repo.write('src/app/main.ts', 'one\nTWO\nthree\nfour\n');
repo.git('mv', 'src/app/old-name.ts', 'src/app/new-name.ts');
repo.git('rm', '-q', 'src/gone.ts');
repo.write('docs/deep/guide.md', '1\n2\n3\n');
repo.commitAll('feature work');
repo.git('checkout', '-q', 'main');

const extensionRoot = path.resolve(__dirname, '..', '..', '..');
const result = spawnSync(
    executable,
    [
        repo.root,
        `--extensionDevelopmentPath=${extensionRoot}`,
        `--extensionTestsPath=${path.join(__dirname, 'suite.js')}`,
        `--user-data-dir=${path.join(base, 'user-data')}`,
        `--extensions-dir=${path.join(base, 'extensions')}`,
        '--disable-workspace-trust',
        '--skip-welcome',
        '--skip-release-notes',
        '--disable-updates',
        '--no-sandbox',
    ],
    { stdio: 'inherit', env: { ...process.env, BRANCH_REVIEW_TEST_REPO: repo.root } },
);
fs.rmSync(base, { recursive: true, force: true });
process.exit(result.status ?? 1);
