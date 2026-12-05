import assert from 'node:assert/strict';
import { test } from 'node:test';
import { buildFileTree, filesUnder } from '../../core/fileTree';
import { ChangedFile, ZERO_BLOB, fileMark, isReviewed, isZeroBlob, markKey, markOf, markSet } from '../../core/model';
import { calculateProgress, percentOf } from '../../core/progress';
import {
    findReview,
    isCurrentBranch,
    pruned,
    visibleFiles,
    withMarks,
    withReview,
    withoutReview,
} from '../../core/reviewStateOps';
import { EMPTY_STATE } from '../../core/model';

function file(path: string, added: number, deleted: number, extra: Partial<ChangedFile> = {}): ChangedFile {
    return { path, oldPath: null, kind: 'MODIFIED', oldBlob: 'a'.repeat(40), newBlob: 'b'.repeat(40), added, deleted, binary: false, ...extra };
}

test('mark keys round-trip paths with colons', () => {
    const mark = { path: 'dir/we:ird name.txt', blob: '1'.repeat(40) };
    assert.deepEqual(markOf(markKey(mark)), mark);
});

test('zero blob of both hash lengths', () => {
    assert.ok(isZeroBlob(ZERO_BLOB));
    assert.ok(isZeroBlob('0'.repeat(64)));
    assert.ok(!isZeroBlob('0'.repeat(39) + '1'));
});

test('progress is weighted by changed lines and floored', () => {
    const files = [file('a', 1, 0), file('b', 100, 99), file('c', 0, 0, { binary: true, added: 50 })];
    const marks = markSet([fileMark(files[1])]);
    const progress = calculateProgress(files, marks);
    assert.deepEqual(progress, { reviewedFiles: 1, totalFiles: 3, reviewedLines: 199, totalLines: 201 });
    assert.equal(percentOf(progress), 99);
    assert.equal(percentOf(calculateProgress(files, markSet(files.map(fileMark)))), 100);
    assert.equal(percentOf(calculateProgress([], new Set())), 0);
});

test('a file with no line changes still weighs one', () => {
    const progress = calculateProgress([file('renamed', 0, 0)], new Set());
    assert.equal(progress.totalLines, 1);
});

test('a mark matches only the same path and the same blob', () => {
    const original = file('a.txt', 1, 1);
    const marks = markSet([fileMark(original)]);
    assert.ok(isReviewed(original, marks));
    assert.ok(!isReviewed({ ...original, newBlob: 'c'.repeat(40) }, marks));
    assert.ok(!isReviewed({ ...original, path: 'b.txt' }, marks));
});

test('withReview adds once and remembers the target', () => {
    const once = withReview(EMPTY_STATE, 'f', 't');
    const twice = withReview(once, 'f', 't');
    assert.equal(twice.reviews.length, 1);
    assert.equal(twice.lastTarget, 't');
    assert.equal(withReview(twice, 'f', 'other').lastTarget, 'other');
});

test('withMarks touches only its review; marks survive until removed', () => {
    const mark = { path: 'a', blob: '1'.repeat(40) };
    let state = withReview(withReview(EMPTY_STATE, 'f', 't'), 'g', 't');
    state = withMarks(state, 'f', 't', [mark], []);
    assert.deepEqual([...findReview(state, 'f', 't')!.marks], [markKey(mark)]);
    assert.equal(findReview(state, 'g', 't')!.marks.size, 0);
    state = withMarks(state, 'f', 't', [], [mark]);
    assert.equal(findReview(state, 'f', 't')!.marks.size, 0);
});

test('withoutReview removes exactly one pair', () => {
    const state = withoutReview(withReview(withReview(EMPTY_STATE, 'f', 't'), 'f', 'u'), 'f', 't');
    assert.deepEqual(state.reviews.map((review) => review.target), ['u']);
});

test('pruned drops reviews of deleted source branches only', () => {
    const state = withReview(withReview(EMPTY_STATE, 'gone', 't'), 'alive', 'missing-target');
    assert.deepEqual(pruned(state, new Set(['alive', 'main'])).reviews.map((review) => review.source), ['alive']);
    assert.equal(pruned(state, new Set()).reviews.length, 2);
});

test('isCurrentBranch is never true on a detached HEAD', () => {
    assert.ok(isCurrentBranch('f', 'f'));
    assert.ok(!isCurrentBranch('f', 'g'));
    assert.ok(!isCurrentBranch('f', null));
    assert.ok(!isCurrentBranch('f', undefined));
});

test('visibleFiles hides reviewed files on request', () => {
    const files = [file('a', 1, 0), file('b', 1, 0, { newBlob: 'c'.repeat(40) })];
    const marks = markSet([fileMark(files[0])]);
    assert.deepEqual(visibleFiles(files, marks, false), files);
    assert.deepEqual(visibleFiles(files, marks, true), [files[1]]);
});

test('file tree: folders first, sorted, single-child chains merged', () => {
    const paths = ['src/main/kotlin/B.kt', 'src/main/kotlin/A.kt', 'src/test/T.kt', 'README.md', 'docs/a/b/c.md'];
    const tree = buildFileTree(paths, (path) => path);
    assert.deepEqual(tree.files, ['README.md']);
    assert.deepEqual(tree.dirs.map((dir) => [dir.name, dir.path]), [
        ['docs/a/b', 'docs/a/b'],
        ['src', 'src'],
    ]);
    const src = tree.dirs[1];
    assert.deepEqual(src.dirs.map((dir) => [dir.name, dir.path]), [
        ['main/kotlin', 'src/main/kotlin'],
        ['test', 'src/test'],
    ]);
    assert.deepEqual(src.dirs[0].files, ['src/main/kotlin/A.kt', 'src/main/kotlin/B.kt']);
    assert.deepEqual(filesUnder(src).sort(), ['src/main/kotlin/A.kt', 'src/main/kotlin/B.kt', 'src/test/T.kt']);
});

test('file tree: empty input is an empty root', () => {
    const tree = buildFileTree([], (path: string) => path);
    assert.deepEqual(tree, { name: '', path: '', dirs: [], files: [] });
});
