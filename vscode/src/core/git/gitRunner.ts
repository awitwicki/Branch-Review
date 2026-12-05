export class GitError extends Error {}

export class BranchNotFoundError extends GitError {
    constructor(readonly branch: string) {
        super(`Branch '${branch}' does not exist`);
    }
}

export class NoMergeBaseError extends GitError {
    constructor(readonly source: string, readonly target: string) {
        super(`Branches '${source}' and '${target}' have no common ancestor`);
    }
}

/**
 * Runs one git command in a fixed repository and resolves to its standard output, untrimmed.
 * Rejects with a `GitError` when the command fails.
 */
export interface GitRunner {
    run(args: readonly string[]): Promise<string>;
}
