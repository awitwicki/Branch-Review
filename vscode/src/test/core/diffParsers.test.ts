import assert from 'node:assert/strict';
import { test } from 'node:test';
import { parseNumstat, parseRawDiff } from '../../core/git/diffParsers';

const A = 'a'.repeat(40);
const B = 'b'.repeat(40);
const ZERO = '0'.repeat(40);

test('raw: modified, added, deleted', () => {
    const output = `:100644 100644 ${A} ${B} M\0a.txt\0:000000 100644 ${ZERO} ${B} A\0new file.txt\0:100644 000000 ${A} ${ZERO} D\0gone.txt\0`;
    assert.deepEqual(parseRawDiff(output), [
        { kind: 'MODIFIED', oldBlob: A, newBlob: B, oldPath: null, path: 'a.txt' },
        { kind: 'ADDED', oldBlob: ZERO, newBlob: B, oldPath: null, path: 'new file.txt' },
        { kind: 'DELETED', oldBlob: A, newBlob: ZERO, oldPath: null, path: 'gone.txt' },
    ]);
});

test('raw: rename and copy carry two paths, old first', () => {
    const output = `:100644 100644 ${A} ${A} R100\0old.txt\0new.txt\0:100644 100644 ${A} ${B} C75\0src.txt\0copy.txt\0`;
    assert.deepEqual(parseRawDiff(output), [
        { kind: 'RENAMED', oldBlob: A, newBlob: A, oldPath: 'old.txt', path: 'new.txt' },
        { kind: 'COPIED', oldBlob: A, newBlob: B, oldPath: 'src.txt', path: 'copy.txt' },
    ]);
});

test('raw: paths with tabs, quotes and non-ASCII stay intact', () => {
    const path = 'dir\twith tab/"ü".txt';
    assert.equal(parseRawDiff(`:100644 100644 ${A} ${B} T\0${path}\0`)[0].path, path);
    assert.equal(parseRawDiff(`:100644 100644 ${A} ${B} T\0${path}\0`)[0].kind, 'TYPE_CHANGED');
});

test('raw: empty and truncated output', () => {
    assert.deepEqual(parseRawDiff(''), []);
    assert.deepEqual(parseRawDiff(`:100644 100644 ${A} ${B} R100\0only-old.txt`), []);
});

test('numstat: plain, binary and rename records', () => {
    const output = '2\t1\ta.txt\0-\t-\tbin.dat\x000\t0\t\0old.txt\0new.txt\x003\t0\tdir with space/ü.txt\0';
    assert.deepEqual(parseNumstat(output), [
        { path: 'a.txt', added: 2, deleted: 1, binary: false },
        { path: 'bin.dat', added: 0, deleted: 0, binary: true },
        { path: 'new.txt', added: 0, deleted: 0, binary: false },
        { path: 'dir with space/ü.txt', added: 3, deleted: 0, binary: false },
    ]);
});

test('numstat: a tab inside a path belongs to the path', () => {
    assert.deepEqual(parseNumstat('1\t2\tdir\tname.txt\0'), [
        { path: 'dir\tname.txt', added: 1, deleted: 2, binary: false },
    ]);
});
