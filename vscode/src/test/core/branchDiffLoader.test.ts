import assert from 'node:assert/strict';
import * as path from 'node:path';
import { beforeEach, test } from 'node:test';
import { listLocalBranches, loadBranchDiff } from '../../core/git/branchDiffLoader';
import { BranchNotFoundError, NoMergeBaseError } from '../../core/git/gitRunner';
import { ZERO_BLOB, weightOf } from '../../core/model';
import { TempGitRepo, tempDir } from '../helpers/tempGitRepo';

const uPath = 'dir with space/ü.txt';
let repo: TempGitRepo;
let forkPoint: string;

beforeEach(() => {
    repo = new TempGitRepo(path.join(tempDir(), 'repo'));
    repo.write('a.txt', 'one\ntwo\nthree\n');
    repo.write('b.txt', 'bee\n');
    repo.write('old.txt', 'same content\nline two\n');
    repo.write('bin.dat', Uint8Array.from([0, 1, 2, 0, 3]));
    repo.commitAll('base');
    repo.git('branch', 'release/1.0');
    forkPoint = repo.git('rev-parse', 'release/1.0');

    repo.git('checkout', '-q', '-b', 'feature/x', 'release/1.0');
    repo.write('a.txt', 'one\nTWO\nthree\nfour\n');
    repo.git('rm', '-q', 'b.txt');
    repo.git('mv', 'old.txt', 'new.txt');
    repo.write(uPath, '1\n2\n3\n');
    repo.write('bin.dat', Uint8Array.from([0, 9, 9, 0, 9, 0]));
    repo.commitAll('feature work');

    repo.git('checkout', '-q', 'release/1.0');
    repo.write('other.txt', 'from someone else\n');
    repo.commitAll('foreign change on target');
    repo.git('checkout', '-q', 'main');
});

const load = () => loadBranchDiff(repo.runner, 'feature/x', 'release/1.0');

test('lists only branch changes since merge-base', async () => {
    const diff = await load();
    assert.deepEqual(diff.files.map((file) => file.path), ['a.txt', 'b.txt', 'bin.dat', uPath, 'new.txt']);
    assert.equal(diff.mergeBase, forkPoint);
    assert.equal(diff.head, repo.git('rev-parse', 'feature/x'));
});

test('line counts and kinds', async () => {
    const files = new Map((await load()).files.map((file) => [file.path, file]));

    const a = files.get('a.txt')!;
    assert.equal(a.kind, 'MODIFIED');
    assert.deepEqual([a.added, a.deleted], [2, 1]);

    const b = files.get('b.txt')!;
    assert.equal(b.kind, 'DELETED');
    assert.equal(b.newBlob, ZERO_BLOB);

    const renamed = files.get('new.txt')!;
    assert.equal(renamed.kind, 'RENAMED');
    assert.equal(renamed.oldPath, 'old.txt');
    assert.equal(weightOf(renamed), 1);

    const bin = files.get('bin.dat')!;
    assert.ok(bin.binary);
    assert.equal(weightOf(bin), 1);

    const u = files.get(uPath)!;
    assert.equal(u.kind, 'ADDED');
    assert.deepEqual([u.added, u.deleted], [3, 0]);
});

test("newBlob equals git's blob id", async () => {
    const a = (await load()).files.find((file) => file.path === 'a.txt')!;
    assert.equal(a.newBlob, repo.git('rev-parse', 'feature/x:a.txt'));
    assert.equal(a.oldBlob, repo.git('rev-parse', `${forkPoint}:a.txt`));
});

test('blob returns after revert', async () => {
    const blobOfA = async () => (await load()).files.find((file) => file.path === 'a.txt')!.newBlob;
    const original = await blobOfA();

    repo.git('checkout', '-q', 'feature/x');
    repo.write('a.txt', 'completely different\n');
    repo.commitAll('change a');
    assert.notEqual(await blobOfA(), original);

    repo.write('a.txt', 'one\nTWO\nthree\nfour\n');
    repo.commitAll('restore a');
    assert.equal(await blobOfA(), original);
});

test('works without checking out the source branch', async () => {
    await load();
    assert.equal(repo.git('rev-parse', '--abbrev-ref', 'HEAD'), 'main');
});

test('missing target rejects with BranchNotFoundError', async () => {
    await assert.rejects(loadBranchDiff(repo.runner, 'feature/x', 'release/9.9'), (e) => {
        assert.ok(e instanceof BranchNotFoundError);
        assert.equal(e.branch, 'release/9.9');
        return true;
    });
});

test('unrelated histories reject with NoMergeBaseError', async () => {
    repo.git('checkout', '-q', '--orphan', 'island');
    repo.write('island.txt', 'alone\n');
    repo.commitAll('orphan');
    await assert.rejects(loadBranchDiff(repo.runner, 'island', 'release/1.0'), NoMergeBaseError);
});

test('branch with no changes has an empty file list', async () => {
    repo.git('branch', 'feature/empty', 'release/1.0');
    assert.deepEqual((await loadBranchDiff(repo.runner, 'feature/empty', 'release/1.0')).files, []);
});

test('localBranches lists names with slashes', async () => {
    assert.deepEqual([...(await listLocalBranches(repo.runner))].sort(), ['feature/x', 'main', 'release/1.0']);
});

test('localBranches reports plain names even when a tag has the same name', async () => {
    repo.git('branch', 'v1', 'main');
    repo.git('tag', 'v1', 'main');
    assert.ok((await listLocalBranches(repo.runner)).has('v1'));
});
