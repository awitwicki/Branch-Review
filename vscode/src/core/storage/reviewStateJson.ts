import { Mark, Review, ReviewState, markOf, markSet } from '../model';

/**
 * On-disk format of `ReviewState`. It is the format of the JetBrains plugin, so both IDEs share
 * one file.
 *
 * Marks are objects rather than tuples so that later versions can attach more data to a mark
 * (for example hashes of individual reviewed hunks). Unknown fields are ignored on read.
 */
export const VERSION = 1;

/** The text is not a state this version can read. */
export class MalformedStateError extends Error {}

export function encodeState(state: ReviewState): string {
    const compare = (a: string, b: string) => (a < b ? -1 : a > b ? 1 : 0);
    const root: Record<string, unknown> = { version: VERSION };
    if (state.lastTarget !== null) root.lastTarget = state.lastTarget;
    root.reviews = state.reviews.map((review) => ({
        source: review.source,
        target: review.target,
        marks: [...review.marks]
            .map(markOf)
            .sort((a, b) => compare(a.path, b.path) || compare(a.blob, b.blob))
            .map((mark) => ({ path: mark.path, blob: mark.blob })),
    }));
    return JSON.stringify(root, null, 2) + '\n';
}

export function decodeState(json: string): ReviewState {
    let root: unknown;
    try {
        root = JSON.parse(json);
    } catch (e) {
        throw new MalformedStateError(`Malformed review state: ${(e as Error).message}`);
    }
    const object = asObject(root, 'state');
    const version = object.version;
    if (typeof version !== 'number' || !Number.isInteger(version)) throw new MalformedStateError("Missing 'version'");
    if (version < 1 || version > VERSION) throw new MalformedStateError(`Unsupported version ${version}`);

    const reviews: Review[] = asArray(object.reviews, 'reviews').map((element) => {
        const review = asObject(element, 'review');
        const marks: Mark[] = asArray(review.marks, 'marks').map((markElement) => {
            const mark = asObject(markElement, 'mark');
            return { path: asString(mark.path, 'path'), blob: asString(mark.blob, 'blob') };
        });
        return { source: asString(review.source, 'source'), target: asString(review.target, 'target'), marks: markSet(marks) };
    });
    const lastTarget = object.lastTarget == null ? null : asString(object.lastTarget, 'lastTarget');
    return { lastTarget, reviews };
}

function asObject(value: unknown, name: string): Record<string, unknown> {
    if (typeof value !== 'object' || value === null || Array.isArray(value)) {
        throw new MalformedStateError(`Malformed review state: '${name}' is not an object`);
    }
    return value as Record<string, unknown>;
}

/** A missing list is an empty one. */
function asArray(value: unknown, name: string): unknown[] {
    if (value == null) return [];
    if (!Array.isArray(value)) throw new MalformedStateError(`Malformed review state: '${name}' is not a list`);
    return value;
}

function asString(value: unknown, name: string): string {
    if (typeof value !== 'string') throw new MalformedStateError(`Missing '${name}'`);
    return value;
}
