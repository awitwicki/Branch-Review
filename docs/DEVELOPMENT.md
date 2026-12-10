# Developing Branch Review

For what the plugins do and how to install them, see the [README](../README.md).

## Repository layout

```
rider/                   the JetBrains Rider plugin (Kotlin, Gradle)        -> rider/README.md
vscode/                  the VS Code extension (TypeScript, npm)            -> vscode/README.md
docs/DEVELOPMENT.md      this file
.github/workflows/release.yml   CI: builds and tests both, releases both together
```

The two plugins are independent builds with no shared code: one runs on the JVM inside the IDE, the
other in VS Code's Node.js extension host. What they share is the design described below — the same
two layers, the same rules, the same behaviour and the same file on disk — and it has to stay that
way: **a change of logic or of the storage format is made in both plugins in the same push.**

## Shared design

### Two layers

**`core`** holds all the logic and knows nothing about the IDE. It talks to Git only through the
`GitRunner` interface (run these arguments, give back the standard output), so the same code runs
against the `git` executable in tests and inside the IDE. State changes are pure functions on an
immutable `ReviewState`. The two cores mirror each other file by file:

| Rider (`rider/src/main/kotlin/dev/branchreview/core/`) | VS Code (`vscode/src/core/`) | Contents |
| --- | --- | --- |
| `Model.kt` | `model.ts` | Mark, Review, ReviewState, ChangedFile, ChangeKind, BranchDiff |
| `Progress.kt` | `progress.ts` | progress by changed lines |
| `ReviewStateOps.kt` | `reviewStateOps.ts` | pure state transitions: add/remove review, marks, prune; where the selection goes when its row is hidden |
| `git/GitRunner.kt` | `git/gitRunner.ts` | the only door to Git, plus the error types |
| `git/DiffParsers.kt` | `git/diffParsers.ts` | parsers for `git diff --raw -z` and `--numstat -z` |
| `git/BranchDiffLoader.kt` | `git/branchDiffLoader.ts` | merge-base..tip diff of a branch, list of local branches |
| `storage/GitDirLocator.kt` | `storage/gitDirLocator.ts` | finds the Git common directory (handles worktrees) |
| `storage/ReviewStateJson.kt` | `storage/reviewStateJson.ts` | on-disk format |
| `storage/ReviewStore.kt` | `storage/reviewStore.ts` | locked read-modify-write of the state file |
| — (the platform's changes tree) | `fileTree.ts` | folders of the files tree, the file rows that can be seen |
| `TreeCollapse.kt` | — (the view tracks collapse and expand events) | which folders stay collapsed over a rebuild of the tree |
| — (Git4Idea) | `git/execGitRunner.ts` | `GitRunner` on top of a git executable |

**Everything else** is thin glue over what the IDE already has — its changes tree, its diff viewer,
its Git integration. Do not reimplement those.

### Rules both plugins rely on

- `core` does not import the IDE: no `com.intellij.*` or `git4idea.*` in Kotlin, no `vscode` in
  TypeScript.
- The plugins only read from Git. They never fetch, push or check out, with one exception: the
  explicit *Checkout* link shown when jumping from a diff to the local file, which goes through the
  IDE's own checkout.
- No network access.
- A checkmark is set only by a user's click. No code path ticks a file automatically.
- A mark is the pair `(path, blob)` and is visible only on an exact match of both. Marks are not
  removed when a file changes — only when the user unticks the file or deletes the review. That is
  what makes a checkmark come back when the old content returns.
- A deleted file is marked with the all-zero blob id that Git reports for its new side.
- Uncommitted changes never count towards progress and have no checkboxes.
- User-visible strings live in one place per plugin (see below). UI text, comments and docs are in
  English.

### Behaviour worth knowing

| Topic | Behaviour |
| --- | --- |
| Diff range | Merge-base of the two branch tips to the tip of the source branch, with rename detection (`-M`). |
| Progress | File weight is `added + deleted`, or `1` for a binary file or when that sum is `0`. The percentage is floored; 100% only when every file is ticked. |
| Folder checkboxes | Ticking a folder ticks the files under it. |
| Refresh | Manual button, plus an automatic reload when the repository changes. |
| Collapsed folders | A folder the user collapsed stays collapsed when the tree changes - after a reload, a change of the uncommitted files, a tick with *Hide Reviewed* on - and also when it comes back after all its files were hidden. Nothing but the user collapses or expands a folder. Remembered per review until the IDE window is closed; not stored on disk. |
| Hide Reviewed | Hides ticked files, and folders left with none, at once; it never collapses or expands what stays. A ticked file whose content changed comes back unticked. Uncommitted changes are never hidden. |
| Selection | The selected file stays selected when the tree changes. When its row is hidden, the selection moves to the next file row below that can be seen (or the nearest above), and an open diff of the hidden file moves with it. Rows inside a collapsed folder are skipped. |
| Pruning | A review is removed automatically only when its *source* branch is gone. A missing target branch, or no merge-base, shows a message and keeps the review. An empty branch list is treated as "not loaded yet" and prunes nothing. |
| Detached HEAD, rebase | The current branch is `null`: the uncommitted group is hidden and the jump to the local file behaves as on a foreign branch. |
| Multi-repository projects | A review belongs to one Git root. The repository is asked for only when there is more than one. |
| Paths | Git output is parsed in `-z` mode, so paths with spaces, tabs, quotes or non-ASCII characters are kept intact. |

### Storage

State is one file, `branch-review.json`, in the repository's Git **common** directory, so linked
worktrees share it with the main repository — and so do the two plugins.

```json
{
  "version": 1,
  "lastTarget": "release/1.0",
  "reviews": [
    {
      "source": "feature/example",
      "target": "release/1.0",
      "marks": [
        { "path": "src/Example.kt", "blob": "<40-character blob id>" }
      ]
    }
  ]
}
```

- Nothing is cached. Every update takes a lock, re-reads the file, applies the change and replaces
  the file atomically.
- The lock differs per plugin: Rider takes an OS file lock on `branch-review.json.lock`, VS Code
  creates the directory `branch-review.json.vscode-lock` (Node.js has no file locks). They do not
  exclude each other; the atomic replace keeps the file whole, and only two writes within the same
  few milliseconds from the two IDEs can lose one of them.
- A file that cannot be read — malformed, or written by a newer version — is copied to
  `branch-review.json.bak` and the plugin starts with an empty state. It is never silently destroyed.
- Unknown fields are ignored on read. Marks are objects rather than tuples so later versions can
  attach more data to them (for example hashes of reviewed hunks).
- The format is a contract between the two plugins. Bump the version (`ReviewStateJson.VERSION`,
  `VERSION` in `reviewStateJson.ts`) only for a change older versions cannot read, and in both
  plugins at once. `vscode/src/test/core/storage.test.ts` pins the exact text both must write.

## Rider plugin (`rider/`)

All commands run in `rider/`.

### Prerequisites

- **Git** on the `PATH` (the tests create real temporary repositories).
- **A JDK 17 or newer** to start Gradle. The build itself targets the Java version of the IDE
  platform (Java 25 for Rider 2026.3); Gradle provisions that toolchain when it is missing.
- Nothing else: use the Gradle wrapper (`./gradlew`), not a system Gradle.

If your default Java is too old, point `JAVA_HOME` at any newer JDK, for example the runtime bundled
with an installed Rider (`<Rider>/Contents/jbr/Contents/Home` on macOS, `<Rider>/jbr` elsewhere).

### Gradle tasks

| Task | What it does |
| --- | --- |
| `./gradlew test` | Runs the logic tests. |
| `./gradlew buildPlugin` | Builds `build/distributions/branch-review-<version>.zip`. |
| `./gradlew runIde` | Starts a sandbox Rider with the plugin installed. |
| `./gradlew verifyPlugin` | Runs the JetBrains Plugin Verifier against the target IDE. |

Useful properties:

| Property | Effect |
| --- | --- |
| `-PlocalIdePath=<path to IDE>` | Build, run and verify against an installed IDE instead of downloading one. |
| `-PpluginVersion=<x.y.z>` | Override the version from `gradle.properties` (this is what CI does). |
| `platformVersion` in `gradle.properties` | The Rider version the plugin is compiled against. |

### Structure

```
build.gradle.kts, settings.gradle.kts, gradle.properties   build configuration
src/main/resources/
  META-INF/plugin.xml                     plugin descriptor: tool window
  icons/                                  tool window icon (light and dark)
  messages/BranchReviewBundle.properties  every user-visible string
src/main/kotlin/dev/branchreview/
  core/                    plain Kotlin, no IDE dependencies (see the table above)
  ide/                     glue between the core and the IDE
    BranchReviewService.kt project service: stores, loading, change notifications
    IdeGitRunner.kt        GitRunner on top of Git4Idea
    ChangeFactory.kt       ChangedFile -> platform Change
    BranchReviewBundle.kt  access to the message bundle
  ui/                      tool window, review list, New Review dialog, changes tree, progress bar
  diff/                    the diff tab and "Jump to Source"
    ReviewDiffPreview.kt   diff preview that follows the selection in the tree
    BranchGuard.kt         F4 guard: where "Jump to Source" leads, and the Checkout hint
src/test/kotlin/dev/branchreview/
  core/...                 mirrors core/
  testutil/TempGitRepo.kt  throwaway Git repository for tests
```

`BranchReviewService` (one per project) owns a `ReviewStore` per repository root, loads branch diffs
off the UI thread, and notifies the UI when Git4Idea reports a repository change. The UI reuses
platform components — `AsyncChangesTree` with an `InclusionModel` for the checkboxes, and the editor
diff preview of the Commit window (`TreeHandlerEditorDiffPreview`).

The platform's tree resets itself each time it is rebuilt (`ChangesTree.ALWAYS_RESET` is its
default): it expands the folders, collapses those without a ticked file and selects the first ticked
file, which also moves the diff tab there. `ReviewChangesTree` passes a `TreeStateStrategy` of its
own instead, which collapses the remembered folders again and restores the selection, or moves it
to the next row when the selected one is gone. The platform's `ALWAYS_KEEP` does not fit: it
knows a node by its place in the tree, and the files of the review move under a group header as
soon as the first uncommitted change appears.

All Git calls go through Git4Idea (`IdeGitRunner`), never `ProcessBuilder`, and never on the EDT.

### Diff and "Jump to Source"

`ReviewDiffPreview` gives the tree the behaviour of the Commit window: a double click or Enter opens
the diff tab, and while the tab is open it follows the selection in the tree. The platform does the
tracking; the plugin only says which changes the tree holds.

F4 in that diff is the platform's own action, and it opens the *local* file. For a file of the review
that is right only while the review's branch is checked out. Do not try to put another action on the
same shortcut: inside a diff the built-in action suppresses every other action bound to it, so a
competitor is silently never called. Instead `BranchGuard.kt` wraps the diff contents so that the
navigation target they hand out checks the branch at the moment of the jump: on the review's branch
it opens the local file at the same line, otherwise it shows the hint with the *Checkout* link.
Uncommitted changes are local files already and are not wrapped.

### Testing

`./gradlew test` runs plain JUnit 5 tests of `core` against real temporary Git repositories
(`TempGitRepo`). New logic belongs in `core` with a test next to it.

The IDE layer has no automated tests. After changing it, click through these in `./gradlew runIde`:

- the tool window opens; a review can be created, opened, and deleted;
- ticking a file and a folder updates the progress bar and survives an IDE restart;
- editing a ticked file removes its checkmark; reverting the edit brings it back;
- *Hide Reviewed* and refresh work;
- a collapsed folder stays collapsed after editing a file of the branch, after ticking a file with
  *Hide Reviewed* on, and after *Back to Reviews* and opening the review again;
- with the diff tab open, editing a file of the branch leaves the selection and the diff tab on the
  same file;
- with *Hide Reviewed* on, ticking the selected file hides it, selects the next file and moves the
  diff tab there; no folder collapses or expands; the last file of a folder takes the folder with it;
- the uncommitted group appears only when the review's branch is checked out;
- double-click and Enter open the diff tab; with the tab open, a single click on another file (and
  the arrow keys) switch the diff to it; with the tab closed, a single click opens nothing;
- *Back to Reviews* and opening another review close the diff tab;
- F4 in the diff opens the file on the review's branch, and shows the *Checkout*
  hint on any other branch;
- deleting the source branch removes the review; deleting the target branch leaves it with a message.

### Updating the target IDE

Change `platformVersion` in `gradle.properties` and, if the plugin starts using newer APIs,
`sinceBuild` in `build.gradle.kts`. Update the JDK version in the workflow when the platform moves to
a newer Java.

## VS Code extension (`vscode/`)

All commands run in `vscode/`.

### Prerequisites

- **Git** on the `PATH` (the tests create real temporary repositories).
- **Node.js 20 or newer** with npm. `npm install` brings the rest. The extension has no runtime
  dependencies; everything in `package.json` is a development tool.

### npm scripts

| Script | What it does |
| --- | --- |
| `npm test` | Compiles and runs the logic tests (`node:test`). |
| `npm run test:ide -- "<VS Code executable>"` | Drives the extension inside a real VS Code window. |
| `npm run package` | Builds `branch-review-<version>.vsix`. |
| `npm run compile`, `npm run watch` | TypeScript only. |

The executable for `test:ide` is the application binary, not the `code` script — for example
`/Applications/Visual Studio Code.app/Contents/MacOS/Code`. The window it opens uses throwaway
profile and extension directories, so it does not touch your setup. Press F5 with `vscode/` opened as
the workspace to try the extension by hand.

### Structure

```
package.json             manifest: view, commands, menus, welcome screens and their titles
resources/               Activity Bar icon
src/
  extension.ts           activation: wires the service, the view and the commands
  core/                  plain TypeScript, no `vscode` import (see the table above)
  ide/
    service.ts           stores, loading, change notifications, on top of the built-in Git extension
    gitApi.ts            the part of the Git extension's API that is used
    strings.ts           every user-visible string of the code
  ui/
    reviewView.ts        the tree view: review list, files tree, checkboxes, progress line
    newReview.ts         the New Review prompts
  diff/
    reviewContent.ts     documents of both sides of a review diff, served by blob id
    openFile.ts          the guarded "Open File" and the Checkout offer
  test/
    core/                logic tests, mirroring the Kotlin ones
    helpers/             TempGitRepo and the worker of the cross-process locking test
    integration/         launch.ts starts VS Code on a prepared repository, suite.ts runs inside it
```

### How it maps onto VS Code

- **Git.** Repositories, the current branch, uncommitted changes, change notifications and the
  checkout come from the API of the built-in Git extension (`vscode.git`). That API has no plumbing
  commands, so `merge-base`, `diff --raw`, `for-each-ref` and `cat-file` run through
  `ExecGitRunner` with the git executable the Git extension is configured with. Nothing else may
  start a process.
- **Change notifications.** The Git extension can miss a change of refs that lands while it is
  refreshing itself, so `service.ts` also watches `HEAD`, `packed-refs` and `refs/heads` of the
  common directory. Regaining window focus triggers a reload too: the other IDE may have written the
  state file.
- **Tree.** One `TreeView` shows either the list of reviews or an opened review; the context key
  `branchReview.mode` switches the toolbar. Checkbox state of files and folders is computed from the
  marks on every render, never stored in the tree. Every row has a stable `id` that includes the
  review, which is what makes VS Code keep a collapsed folder collapsed over a refresh. The view also
  records collapse and expand events, per review: a folder that comes back after its files were
  hidden gets its state from there, and so does the choice of the next row to select (`getParent`
  exists for `TreeView.reveal`). Rows of review files carry URIs of a scheme of
  their own, which gives them file icons and status badges without picking up the decorations of the
  working tree.
- **Progress.** A tree view has no progress bar; the progress is the first line of the view
  (`TreeView.message`), which is plain text.
- **Diff.** Both sides are read-only documents of the `branch-review:` scheme, loaded from the
  object database by blob id, shown in the standard diff editor in a preview tab. The URI carries the
  repository root and the blob id, and both are validated before they reach a git command line.
  Binary files go through the Git extension's own documents so that images are rendered.
- **Jump to the local file.** The *Open File* button in the title of a review diff checks the branch
  at the moment of the click, like `BranchGuard.kt` does for F4.
- **Strings.** Titles of commands, views and welcome screens are in `package.json`; every other
  user-visible string is in `src/ide/strings.ts`.

### Testing

`npm test` covers `core` against real temporary Git repositories, including the exact text of the
state file and concurrent updates from several processes.

`npm run test:ide` covers the glue in a real VS Code: discovery of the repository, opening a review
without switching branches, the tree and its badges, ticking a file and a folder, *Hide Reviewed*, the selection and the diff moving on when the
selected file is hidden,
both sides of a diff, refusal of forged document URIs, the uncommitted group, *Open File* on the
review's branch, a checkmark disappearing and returning with the content, *Back to Reviews*, and
pruning. It calls the handlers directly, so after changing the UI also click through these by hand:

- **New Review…** with its two prompts, the preselected current branch and last target;
- a click on a checkbox of a file and of a folder;
- a collapsed folder stays collapsed after ticking a file and after a reload, and when it comes back
  after *Hide Reviewed* is switched off;
- the welcome screens: no repository, no reviews;
- *Open File* on another branch: the notification and its *Checkout* button;
- deleting a review from the row, the context menu, the keyboard and the toolbar.

CI runs `npm test` only: the run inside VS Code needs a display.

## Versioning and releases

Releases are fully automatic and both plugins are released together, under one version.
`.github/workflows/release.yml` runs on every push to `main` that touches something other than
documentation:

1. **Version.** The next version is the latest `vX.Y.Z` tag with the patch number increased by one.
   If `pluginVersion` in `rider/gradle.properties` or `version` in `vscode/package.json` is higher
   than that, the higher one wins.
2. **Build.** In parallel: `./gradlew test buildPlugin verifyPlugin -PpluginVersion=<version>` in
   `rider/`, and `npm ci`, `npm test`, `npm run package` with that version in `vscode/`.
3. **Release.** A `v<version>` tag and a GitHub release are created on the pushed commit, with
   `branch-review-rider-<version>.zip`, `branch-review-vscode-<version>.vsix` and their checksums
   attached, and release notes generated from the commits.

So:

- an ordinary push produces the next **patch** release of both plugins, even when only one of them
  changed. CI would compute that version by itself, but the versions in the repository are kept in
  step with the releases: before pushing a change of non-documentation files, set the version the
  push will release (the latest tag plus one patch) in `rider/gradle.properties`,
  `vscode/package.json` and the two `version` fields at the top of `vscode/package-lock.json`;
- for a new **minor or major** version, set it in `rider/gradle.properties` and
  `vscode/package.json` (for example `0.2.0`) in the same push; later pushes continue from there
  (`0.2.1`, `0.2.2`, …);
- CI never commits back to the repository, so the versions in those files are only a floor: if a
  bump was forgotten, the release still gets the right version, and a local build shows an older one.

Pull requests run the same builds without the release step. The workflow can also be started by hand
from the *Actions* tab.

Changes to `*.md` files and `docs/` do not trigger a release.

Actions in the workflow are pinned to commit hashes; update the hash together with the version
comment next to it.
