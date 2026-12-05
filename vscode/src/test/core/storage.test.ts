import assert from 'node:assert/strict';
import { execFile } from 'node:child_process';
import * as fs from 'node:fs';
import * as path from 'node:path';
import { beforeEach, test } from 'node:test';
import { promisify } from 'node:util';
import { EMPTY_STATE, ReviewState, markSet } from '../../core/model';
import { withMarks, withReview } from '../../core/reviewStateOps';
import { commonGitDir } from '../../core/storage/gitDirLocator';
import { MalformedStateError, decodeState, encodeState } from '../../core/storage/reviewStateJson';
import { FILE_NAME, ReviewStore } from '../../core/storage/reviewStore';
import { TempGitRepo, tempDir } from '../helpers/tempGitRepo';

let dir: string;
let file: string;

beforeEach(() => {
    dir = tempDir();
    file = path.join(dir, FILE_NAME);
});

const mark = { path: 'a.txt', blob: '1'.repeat(40) };
const sources = (state: ReviewState) => state.reviews.map((review) => review.source);

// --- format ---

test('encode writes the format of the JetBrains plugin', () => {
    const state: ReviewState = {
        lastTarget: 'release/1.0',
        reviews: [{ source: 'feature/example', target: 'release/1.0', marks: markSet([{ path: 'src/Example.kt', blob: 'b'.repeat(40) }, mark]) }],
    };
    assert.equal(
        encodeState(state),
        `{
  "version": 1,
  "lastTarget": "release/1.0",
  "reviews": [
    {
      "source": "feature/example",
      "target": "release/1.0",
      "marks": [
        {
          "path": "a.txt",
          "blob": "${'1'.repeat(40)}"
        },
        {
          "path": "src/Example.kt",
          "blob": "${'b'.repeat(40)}"
        }
      ]
    }
  ]
}
`,
    );
});

test('decode reverses encode', () => {
    const state = withMarks(withReview(EMPTY_STATE, 'f', 't'), 'f', 't', [mark], []);
    assert.deepEqual(decodeState(encodeState(state)), state);
    assert.deepEqual(decodeState(encodeState(EMPTY_STATE)), EMPTY_STATE);
});

test('decode ignores unknown fields and tolerates missing lists', () => {
    const state = decodeState('{"version":1,"future":true,"reviews":[{"source":"f","target":"t","extra":[1]}]}');
    assert.deepEqual(sources(state), ['f']);
    assert.equal(state.reviews[0].marks.size, 0);
    assert.deepEqual(decodeState('{"version":1}'), EMPTY_STATE);
});

test('decode rejects what it cannot read', () => {
    for (const text of ['{not json', '[]', '{}', '{"version":2,"reviews":[]}', '{"version":1,"reviews":[{"source":"f"}]}', '{"version":1,"reviews":{}}']) {
        assert.throws(() => decodeState(text), MalformedStateError, text);
    }
});

// --- store ---

test('load on missing file is empty state', () => {
    assert.deepEqual(new ReviewStore(file).load(), EMPTY_STATE);
    assert.ok(!fs.existsSync(file));
});

test('update persists and a new store instance reads it back', () => {
    const returned = new ReviewStore(file).update((state) => withMarks(withReview(state, 'f', 't'), 'f', 't', [mark], []));
    const expected: ReviewState = { lastTarget: 't', reviews: [{ source: 'f', target: 't', marks: markSet([mark]) }] };
    assert.deepEqual(returned, expected);
    assert.deepEqual(new ReviewStore(file).load(), expected);
});

test('update re-reads the file before transforming', () => {
    const first = new ReviewStore(file);
    const second = new ReviewStore(file);
    first.load();
    second.load();
    first.update((state) => withReview(state, 'one', 't'));
    second.update((state) => withReview(state, 'two', 't'));
    assert.deepEqual(sources(new ReviewStore(file).load()), ['one', 'two']);
});

test('corrupt file is backed up and replaced by empty state', () => {
    fs.writeFileSync(file, '{not json');
    const store = new ReviewStore(file);

    assert.deepEqual(store.load(), EMPTY_STATE);
    assert.equal(fs.readFileSync(file + '.bak', 'utf8'), '{not json');

    store.update((state) => withReview(state, 'f', 't'));
    assert.deepEqual(sources(new ReviewStore(file).load()), ['f']);
});

test('no temp or lock file is left behind after update', () => {
    new ReviewStore(file).update((state) => withReview(state, 'f', 't'));
    assert.deepEqual(fs.readdirSync(dir), [FILE_NAME]);
});

test('an update that changes nothing does not rewrite the file', () => {
    const store = new ReviewStore(file);
    store.update((state) => withReview(state, 'f', 't'));
    const before = fs.statSync(file, { bigint: true }).ino;
    store.update((state) => withReview(state, 'f', 't'));
    assert.equal(fs.statSync(file, { bigint: true }).ino, before);
});

test('a stale lock left by a dead process is taken over', () => {
    const lock = file + '.vscode-lock';
    fs.mkdirSync(lock);
    const old = new Date(Date.now() - 60_000);
    fs.utimesSync(lock, old, old);
    new ReviewStore(file).update((state) => withReview(state, 'f', 't'));
    assert.deepEqual(fs.readdirSync(dir), [FILE_NAME]);
});

test('update replaces a planted symlink instead of writing through it', () => {
    const victim = path.join(dir, 'victim.txt');
    fs.writeFileSync(victim, 'precious');
    fs.symlinkSync(victim, file);

    new ReviewStore(file).update((state) => withReview(state, 'f', 't'));

    assert.equal(fs.readFileSync(victim, 'utf8'), 'precious');
    assert.ok(!fs.lstatSync(file).isSymbolicLink());
});

test('concurrent updates from separate processes are not lost', async () => {
    const worker = path.join(__dirname, '..', 'helpers', 'storeWorker.js');
    const perWorker = 25;
    await Promise.all(
        ['a', 'b', 'c', 'd'].map((name) => promisify(execFile)(process.execPath, [worker, file, name, String(perWorker)])),
    );
    assert.equal(new ReviewStore(file).load().reviews.length, 4 * perWorker);
});

// --- git directory ---

test('forWorkTree places the file in the common dir of a linked worktree', () => {
    const repo = new TempGitRepo(path.join(dir, 'repo'));
    repo.write('a.txt', 'a\n');
    repo.commitAll('init');
    const worktree = path.join(dir, 'wt');
    repo.git('worktree', 'add', '-q', worktree, '-b', 'wt-branch');

    ReviewStore.forWorkTree(worktree)!.update((state) => withReview(state, 'wt-branch', 'main'));

    assert.ok(fs.existsSync(path.join(repo.root, '.git', FILE_NAME)));
    assert.deepEqual(sources(ReviewStore.forWorkTree(repo.root)!.load()), ['wt-branch']);
    assert.equal(repo.git('status', '--porcelain'), '');
});

test('forWorkTree is null outside a repository', () => {
    const plain = path.join(dir, 'plain');
    fs.mkdirSync(plain);
    assert.equal(ReviewStore.forWorkTree(plain), null);
});

test('commonGitDir: plain repository, and a .git file pointing nowhere', () => {
    const repo = new TempGitRepo(path.join(dir, 'repo'));
    assert.equal(commonGitDir(repo.root), path.join(repo.root, '.git'));

    const fake = path.join(dir, 'fake');
    fs.mkdirSync(fake);
    fs.writeFileSync(path.join(fake, '.git'), `gitdir: ${dir}\n`);
    assert.equal(commonGitDir(fake), null);
});

test('commonGitDir: a submodule keeps its own git directory', () => {
    const inner = new TempGitRepo(path.join(dir, 'inner'));
    inner.write('a.txt', 'a\n');
    inner.commitAll('init');
    const outer = new TempGitRepo(path.join(dir, 'outer'));
    outer.git('-c', 'protocol.file.allow=always', 'submodule', 'add', '-q', inner.root, 'sub');
    assert.equal(commonGitDir(path.join(outer.root, 'sub')), path.join(outer.root, '.git', 'modules', 'sub'));
});

test('backup of a corrupt file replaces a symlink instead of writing through it', () => {
    const outside = file + '.outside';
    fs.writeFileSync(outside, 'untouched');
    fs.symlinkSync(outside, file + '.bak');
    fs.writeFileSync(file, '{not json');

    assert.deepEqual(new ReviewStore(file).load(), EMPTY_STATE);

    assert.equal(fs.readFileSync(outside, 'utf8'), 'untouched');
    assert.equal(fs.lstatSync(file + '.bak').isSymbolicLink(), false);
    assert.equal(fs.readFileSync(file + '.bak', 'utf8'), '{not json');
});
