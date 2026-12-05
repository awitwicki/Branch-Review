import { randomBytes } from 'node:crypto';
import * as fs from 'node:fs';
import * as path from 'node:path';
import { EMPTY_STATE, ReviewState } from '../model';
import { commonGitDir } from './gitDirLocator';
import { MalformedStateError, decodeState, encodeState } from './reviewStateJson';

export const FILE_NAME = 'branch-review.json';

/** A lock older than this was left behind by a process that died; an update takes milliseconds. */
const STALE_LOCK_MS = 10_000;
const LOCK_RETRY_MS = 15;

/**
 * Persists `ReviewState` in one JSON file.
 *
 * The file may be shared by several windows (one per linked worktree) and by other IDEs, so
 * nothing is cached: every `update` takes a lock, re-reads the file, applies the change and
 * replaces the file atomically.
 *
 * Everything here is synchronous on purpose: the file is tiny, and a read-modify-write cycle that
 * never yields cannot interleave with another one in the same process.
 */
export class ReviewStore {
    constructor(private readonly file: string) {}

    /** Store for the repository whose working tree root is `root`, or `null` if it is not a git working tree. */
    static forWorkTree(root: string): ReviewStore | null {
        const dir = commonGitDir(root);
        return dir === null ? null : new ReviewStore(path.join(dir, FILE_NAME));
    }

    /** Missing file: empty state. Unreadable file: it is kept as `<name>.bak` and an empty state is returned. */
    load(): ReviewState {
        if (!fs.statSync(this.file, { throwIfNoEntry: false })?.isFile()) return EMPTY_STATE;
        const text = fs.readFileSync(this.file, 'utf8');
        try {
            return decodeState(text);
        } catch (e) {
            if (!(e instanceof MalformedStateError)) throw e;
            replaceFile(this.file + '.bak', text);
            return EMPTY_STATE;
        }
    }

    update(transform: (state: ReviewState) => ReviewState): ReviewState {
        return this.locked(() => {
            const current = this.load();
            const updated = transform(current);
            if (encodeState(updated) !== encodeState(current)) this.write(updated);
            return updated;
        });
    }

    /**
     * Serializes read-modify-write cycles across processes with a lock directory next to the file:
     * creating a directory is atomic everywhere. (The JetBrains plugin uses an OS file lock on
     * `<name>.lock`, which Node cannot take; the two do not exclude each other, but the atomic
     * replace below keeps the file whole either way.)
     */
    private locked<T>(block: () => T): T {
        fs.mkdirSync(path.dirname(this.file), { recursive: true });
        const lockDir = this.file + '.vscode-lock';
        const deadline = Date.now() + STALE_LOCK_MS;
        for (;;) {
            try {
                fs.mkdirSync(lockDir);
                break;
            } catch (e) {
                if ((e as NodeJS.ErrnoException).code !== 'EEXIST') throw e;
                const age = Date.now() - (fs.statSync(lockDir, { throwIfNoEntry: false })?.mtimeMs ?? Date.now());
                if (age > STALE_LOCK_MS || Date.now() > deadline) {
                    fs.rmSync(lockDir, { recursive: true, force: true });
                } else {
                    sleep(LOCK_RETRY_MS);
                }
            }
        }
        try {
            return block();
        } finally {
            fs.rmSync(lockDir, { recursive: true, force: true });
        }
    }

    private write(state: ReviewState): void {
        replaceFile(this.file, encodeState(state));
    }
}

/**
 * Atomically replaces `file` through a freshly created, uniquely named file. Writing to a
 * predictable name directly would follow a symlink planted under that name in the repository and
 * redirect the write; "wx" refuses an existing name, and the rename replaces a link, never follows
 * it.
 */
function replaceFile(file: string, text: string): void {
    const temp = `${file}.${randomBytes(8).toString('hex')}.tmp`;
    try {
        fs.writeFileSync(temp, text, { encoding: 'utf8', flag: 'wx' });
        fs.renameSync(temp, file);
    } finally {
        fs.rmSync(temp, { force: true });
    }
}

function sleep(ms: number): void {
    Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, ms);
}
