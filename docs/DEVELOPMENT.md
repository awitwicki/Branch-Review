# Developing Branch Review

For what the plugin does and how to install it, see the [README](../README.md).

## Prerequisites

- **Git** on the `PATH` (the tests create real temporary repositories).
- **A JDK 17 or newer** to start Gradle. The build itself targets the Java version of the IDE
  platform (Java 25 for Rider 2026.3); Gradle provisions that toolchain when it is missing.
- Nothing else: use the Gradle wrapper (`./gradlew`), not a system Gradle.

If your default Java is too old, point `JAVA_HOME` at any newer JDK, for example the runtime bundled
with an installed Rider (`<Rider>/Contents/jbr/Contents/Home` on macOS, `<Rider>/jbr` elsewhere).

## Gradle tasks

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

## Project structure

```
build.gradle.kts, settings.gradle.kts, gradle.properties   build configuration
.github/workflows/release.yml                              CI: build, test, verify, release
src/main/resources/
  META-INF/plugin.xml                     plugin descriptor: tool window
  icons/                                  tool window icon (light and dark)
  messages/BranchReviewBundle.properties  every user-visible string
src/main/kotlin/dev/branchreview/
  core/                    plain Kotlin, no IDE dependencies
    Model.kt               Mark, Review, ReviewState, ChangedFile, ChangeKind, BranchDiff
    Progress.kt            Progress, ProgressCalculator
    ReviewStateOps.kt      pure state transitions: add/remove review, marks, prune
    git/GitRunner.kt       the only door to Git, plus the exception types
    git/DiffParsers.kt     parsers for `git diff --raw -z` and `--numstat -z`
    git/BranchDiffLoader.kt  merge-base..tip diff of a branch, list of local branches
    storage/GitDirLocator.kt   finds the Git common directory (handles worktrees)
    storage/ReviewStateJson.kt on-disk format
    storage/ReviewStore.kt     locked read-modify-write of the state file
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

## Architecture

Two layers.

**`core`** holds all the logic and knows nothing about the IDE. It talks to Git only through the
`GitRunner` interface (`run(args): String`), so the same code runs against the `git` executable in
tests and against Git4Idea in the IDE. State changes are pure functions on the immutable
`ReviewState`.

**`ide`, `ui`, `diff`** are thin glue. `BranchReviewService` (one per project) owns a `ReviewStore`
per repository root, loads branch diffs off the UI thread, and notifies the UI when Git4Idea reports
a repository change. The UI reuses platform components — `AsyncChangesTree` with an `InclusionModel`
for the checkboxes, and the editor diff preview of the Commit window (`TreeHandlerEditorDiffPreview`)
— instead of drawing its own.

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

### Rules the code relies on

- `core` must not import `com.intellij.*` or `git4idea.*`.
- All Git calls in the IDE go through Git4Idea (`IdeGitRunner`), never `ProcessBuilder`, and never on
  the EDT.
- The plugin only reads from Git. It never fetches, pushes or checks out, with one exception: the
  explicit *Checkout* link in the F4 hint, which goes through the IDE's own checkout.
- No network access.
- A checkmark is set only by a user's click. No code path ticks a file automatically.
- A mark is the pair `(path, blob)` and is visible only on an exact match of both. Marks are not
  removed when a file changes — only when the user unticks the file or deletes the review. That is
  what makes a checkmark come back when the old content returns.
- A deleted file is marked with the all-zero blob id that Git reports for its new side.
- Uncommitted changes never count towards progress and have no checkboxes.
- User-visible strings live in `BranchReviewBundle.properties`. UI text, comments and docs are in
  English.

### Behaviour worth knowing

| Topic | Behaviour |
| --- | --- |
| Diff range | Merge-base of the two branch tips to the tip of the source branch, with rename detection (`-M`). |
| Progress | File weight is `added + deleted`, or `1` for a binary file or when that sum is `0`. The percentage is floored; 100% only when every file is ticked. |
| Folder checkboxes | Ticking a folder ticks the files under it, as in the Commit window. |
| Refresh | Manual button, plus an automatic reload when the repository changes. |
| Pruning | A review is removed automatically only when its *source* branch is gone. A missing target branch, or no merge-base, shows a message and keeps the review. An empty branch list is treated as "not loaded yet" and prunes nothing. |
| Detached HEAD, rebase | The current branch is `null`: the uncommitted group is hidden and F4 behaves as on a foreign branch. |
| Multi-repository projects | A review belongs to one Git root. The dialog shows a repository picker only when there is more than one. |
| Paths | Git output is parsed in `-z` mode, so paths with spaces, tabs, quotes or non-ASCII characters are kept intact. |

## Storage

State is one file, `branch-review.json`, in the repository's Git **common** directory, so linked
worktrees share it with the main repository.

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

- Nothing is cached. Every update takes a lock (in-process, plus `branch-review.json.lock` across IDE
  processes), re-reads the file, applies the change and replaces the file atomically.
- A file that cannot be read — malformed, or written by a newer version — is copied to
  `branch-review.json.bak` and the plugin starts with an empty state. It is never silently destroyed.
- Unknown fields are ignored on read. Marks are objects rather than tuples so later versions can
  attach more data to them (for example hashes of reviewed hunks). Bump `ReviewStateJson.VERSION`
  only for a change older versions cannot read.

## Testing

`./gradlew test` runs plain JUnit 5 tests of `core` against real temporary Git repositories
(`TempGitRepo`). New logic belongs in `core` with a test next to it.

The IDE layer has no automated tests. After changing it, click through these in `./gradlew runIde`:

- the tool window opens; a review can be created, opened, and deleted;
- ticking a file and a folder updates the progress bar and survives an IDE restart;
- editing a ticked file removes its checkmark; reverting the edit brings it back;
- *Hide Reviewed* and refresh work;
- the uncommitted group appears only when the review's branch is checked out;
- double-click and Enter open the diff tab; with the tab open, a single click on another file (and
  the arrow keys) switch the diff to it; with the tab closed, a single click opens nothing;
- *Back to Reviews* and opening another review close the diff tab;
- F4 in the diff opens the file on the review's branch, and shows the *Checkout*
  hint on any other branch;
- deleting the source branch removes the review; deleting the target branch leaves it with a message.

## Versioning and releases

Releases are fully automatic. `.github/workflows/release.yml` runs on every push to `main` that
touches something other than documentation:

1. **Version.** The next version is the latest `vX.Y.Z` tag with the patch number increased by one.
   If `pluginVersion` in `gradle.properties` is higher than that, it wins.
2. **Build.** `./gradlew test buildPlugin verifyPlugin -PpluginVersion=<version>`.
3. **Release.** A `v<version>` tag and a GitHub release are created on the pushed commit, with the
   plugin zip attached and release notes generated from the commits.

So:

- an ordinary push produces the next **patch** release, and you do not touch any version;
- for a new **minor or major** version, set `pluginVersion` in `gradle.properties` (for example
  `0.2.0`) in the same push; later pushes continue from there (`0.2.1`, `0.2.2`, …);
- CI never commits back to the repository, so `pluginVersion` is only a floor: a local build may show
  an older version than the latest release.

Pull requests run the same build without the release step. The workflow can also be started by hand
from the *Actions* tab.

Changes to `*.md` files and `docs/` do not trigger a release.

### Updating the target IDE

Change `platformVersion` in `gradle.properties` and, if the plugin starts using newer APIs,
`sinceBuild` in `build.gradle.kts`. Update the JDK version in the workflow when the platform moves to
a newer Java. Actions in the workflow are pinned to commit hashes; update the hash together with the
version comment next to it.
