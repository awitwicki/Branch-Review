import type { Event, Uri } from 'vscode';

/*
 * The part of the built-in Git extension's API (`vscode.git`, version 1) that this extension uses.
 * See extensions/git/src/api/git.d.ts in the VS Code repository.
 */

export interface GitExtension {
    readonly enabled: boolean;
    readonly onDidChangeEnablement: Event<boolean>;
    getAPI(version: 1): GitApi;
}

export interface GitApi {
    readonly git: { readonly path: string };
    readonly repositories: Repository[];
    readonly onDidOpenRepository: Event<Repository>;
    readonly onDidCloseRepository: Event<Repository>;
    toGitUri(uri: Uri, ref: string): Uri;
}

export interface Repository {
    readonly rootUri: Uri;
    readonly state: RepositoryState;
    checkout(treeish: string): Promise<void>;
}

export interface RepositoryState {
    readonly HEAD: { readonly name?: string } | undefined;
    readonly rebaseCommit: unknown | undefined;
    readonly mergeChanges: GitChange[];
    readonly indexChanges: GitChange[];
    readonly workingTreeChanges: GitChange[];
    readonly untrackedChanges?: GitChange[];
    readonly onDidChange: Event<void>;
}

export interface GitChange {
    readonly uri: Uri;
}
