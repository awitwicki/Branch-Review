import { ChangeKind } from '../model';

export interface RawEntry {
    readonly kind: ChangeKind;
    readonly oldBlob: string;
    readonly newBlob: string;
    readonly oldPath: string | null;
    readonly path: string;
}

/**
 * Parses `git diff --raw -z --no-abbrev -M`.
 *
 * Records look like `:<oldmode> <newmode> <oldsha> <newsha> <status>[score] NUL <path> NUL`,
 * with a second `<path> NUL` (old first, new second) for renames and copies.
 */
export function parseRawDiff(output: string): RawEntry[] {
    const tokens = output.split('\0');
    const result: RawEntry[] = [];
    let i = 0;
    while (i < tokens.length) {
        const header = tokens[i++];
        if (!header.startsWith(':')) continue;
        const fields = header.substring(1).split(' ');
        if (fields.length < 5 || i >= tokens.length) break;
        const status = fields[4].charAt(0);
        if (!status) break;
        const first = tokens[i++];
        if (status === 'R' || status === 'C') {
            if (i >= tokens.length) break;
            const second = tokens[i++];
            result.push({ kind: kindOf(status), oldBlob: fields[2], newBlob: fields[3], oldPath: first, path: second });
        } else {
            result.push({ kind: kindOf(status), oldBlob: fields[2], newBlob: fields[3], oldPath: null, path: first });
        }
    }
    return result;
}

function kindOf(status: string): ChangeKind {
    switch (status) {
        case 'A':
            return 'ADDED';
        case 'D':
            return 'DELETED';
        case 'R':
            return 'RENAMED';
        case 'C':
            return 'COPIED';
        case 'T':
            return 'TYPE_CHANGED';
        default:
            return 'MODIFIED';
    }
}

export interface NumstatEntry {
    readonly path: string;
    readonly added: number;
    readonly deleted: number;
    readonly binary: boolean;
}

/**
 * Parses `git diff --numstat -z -M`.
 *
 * Records look like `<added> TAB <deleted> TAB <path> NUL`; for renames and copies the path is
 * empty and followed by `<old> NUL <new> NUL`. Binary files report `-` for both counts.
 */
export function parseNumstat(output: string): NumstatEntry[] {
    const tokens = output.split('\0');
    const result: NumstatEntry[] = [];
    let i = 0;
    while (i < tokens.length) {
        const token = tokens[i++];
        const firstTab = token.indexOf('\t');
        const secondTab = firstTab < 0 ? -1 : token.indexOf('\t', firstTab + 1);
        if (secondTab < 0) continue;
        const added = token.substring(0, firstTab);
        const deleted = token.substring(firstTab + 1, secondTab);
        let path = token.substring(secondTab + 1);
        if (path === '') {
            if (i + 1 >= tokens.length) break;
            i++; // old path
            path = tokens[i++];
        }
        result.push({ path, added: count(added), deleted: count(deleted), binary: added === '-' || deleted === '-' });
    }
    return result;
}

function count(text: string): number {
    return /^\d+$/.test(text) ? Number(text) : 0;
}
