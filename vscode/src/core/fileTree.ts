/** A folder of the files tree. The root has an empty name and path. */
export interface DirNode<T> {
    /** Display name; several segments ("a/b") when a chain of single-child folders was merged. */
    readonly name: string;
    /** Full path from the root, without a trailing slash. */
    readonly path: string;
    readonly dirs: DirNode<T>[];
    readonly files: T[];
}

/**
 * Groups items by the folders of their slash-separated paths. Folders come before files, both
 * sorted by name, and a folder whose only child is another folder is merged with it.
 */
export function buildFileTree<T>(items: readonly T[], pathOf: (item: T) => string): DirNode<T> {
    interface Building {
        dirs: Map<string, Building>;
        files: T[];
    }
    const root: Building = { dirs: new Map(), files: [] };
    for (const item of items) {
        const segments = pathOf(item).split('/');
        let node = root;
        for (const segment of segments.slice(0, -1)) {
            let next = node.dirs.get(segment);
            if (!next) {
                next = { dirs: new Map(), files: [] };
                node.dirs.set(segment, next);
            }
            node = next;
        }
        node.files.push(item);
    }

    const baseName = (item: T) => {
        const path = pathOf(item);
        return path.substring(path.lastIndexOf('/') + 1);
    };
    const compare = (a: string, b: string) => (a < b ? -1 : a > b ? 1 : 0);

    function finish(name: string, path: string, node: Building, compact: boolean): DirNode<T> {
        while (compact && node.files.length === 0 && node.dirs.size === 1) {
            const [childName, child] = [...node.dirs.entries()][0];
            name = `${name}/${childName}`;
            path = `${path}/${childName}`;
            node = child;
        }
        const dirs = [...node.dirs.entries()]
            .sort((a, b) => compare(a[0], b[0]))
            .map(([childName, child]) => finish(childName, path ? `${path}/${childName}` : childName, child, true));
        const files = [...node.files].sort((a, b) => compare(baseName(a), baseName(b)));
        return { name, path, dirs, files };
    }
    return finish('', '', root, false);
}

/** Every file in the folder and below it. */
export function filesUnder<T>(node: DirNode<T>): T[] {
    return [...node.dirs.flatMap(filesUnder), ...node.files];
}

/** The files whose rows can be seen, from top to bottom: those of a collapsed folder are left out. */
export function shownFiles<T>(node: DirNode<T>, isCollapsed: (dir: DirNode<T>) => boolean): T[] {
    return [
        ...node.dirs.flatMap((dir) => (isCollapsed(dir) ? [] : shownFiles(dir, isCollapsed))),
        ...node.files,
    ];
}

/** The first folder, from `root` down, that `holds` what is looked for; `undefined` when none does. */
export function findDir<T>(root: DirNode<T>, holds: (dir: DirNode<T>) => boolean): DirNode<T> | undefined {
    if (holds(root)) return root;
    for (const dir of root.dirs) {
        const found = findDir(dir, holds);
        if (found) return found;
    }
    return undefined;
}
