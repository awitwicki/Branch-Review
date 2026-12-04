# Branch Review

A JetBrains Rider plugin for reviewing your own branch before you open a pull request.

Rider's *Changes* view shows what differs between two branches, but it does not remember which files
you have already looked at. Branch Review adds that: a list of the files your branch changed, a
"reviewed" checkbox next to each one, and a progress bar. It works with any Git hosting because it
never talks to one.

## Features

- **Reviews** — a review is a pair *my branch → target branch* with its own checkmarks. You can keep
  several at once; the tool window lists them with their progress.
- **Only your changes** — files are compared from the merge-base to the tip of your branch, so commits
  that landed on the target branch in the meantime never show up.
- **No branch switching** — a review can be opened and read while another branch is checked out.
- **Checkmarks bound to content** — a checkmark is stored as *path + Git blob hash*. Change the file
  and the checkmark disappears; bring the old content back and it reappears. A renamed file loses its
  checkmark. Nothing is ever ticked automatically.
- **Progress by lines** — the percentage is the share of changed lines in ticked files; the counter
  next to it shows files ("37 of 90").
- **Uncommitted changes** — shown as a separate group when the review's branch is checked out. They
  have no checkboxes and do not count towards progress.
- **Native look** — the standard changes tree and the standard diff viewer, plus a *Hide Reviewed*
  toggle.
- **Diff that follows the tree** — as in the Commit window: once the diff tab is open, selecting
  another file in the tree shows that file in the same tab.
- **Safe F4** — *Jump to Source* from a diff opens the file only when the review's branch is checked
  out; otherwise you get a hint with a *Checkout* link instead of the wrong version of the file.

## Requirements

- JetBrains Rider 2026.3 or newer. The plugin has no .NET part and also loads in other
  IntelliJ-based IDEs of the same version.
- The bundled Git plugin enabled.

## Installing

1. Download `branch-review-<version>.zip` from the
   [latest release](../../releases/latest) (or [build it yourself](#building)). Do not unpack it.
2. In Rider open **Settings → Plugins**, click the gear icon and choose **Install Plugin from Disk…**
3. Select the zip file and confirm. Restart Rider if it asks.

## Usage

1. Open the **Branch Review** tool window (left side, next to *Commit*).
2. Click **New Review…**, pick *My branch* (defaults to the current one) and *Target branch*
   (defaults to the one you picked last time). Only local branches are listed.
3. Double-click a file (or press Enter) to open its diff. While the diff tab is open, a single click
   on another file switches the diff to it. Tick the checkbox when you are done with a file.
4. Use **Back to Reviews** to return to the list.

To delete a review, right-click it in the list (or select it and press Delete), or use
**Delete Review** in the toolbar of the opened review. A review is also removed automatically when
its branch no longer exists.

## Privacy and data

Everything is local. The plugin makes no network requests and only runs read-only Git commands
(`rev-parse`, `merge-base`, `diff`, `for-each-ref`). It never switches branches on its own; the only
checkout it can start is the one you trigger with the *Checkout* link in the F4 hint.

All state lives in one file, `branch-review.json`, inside the repository's Git directory
(`.git/branch-review.json`). It is never committed and does not appear in `git status`. Delete the
file to reset everything.

## Building

You need Git and a JDK 17 or newer to start Gradle; everything else is downloaded.

```sh
./gradlew buildPlugin
```

The plugin archive is written to `build/distributions/branch-review-<version>.zip`.

The first build downloads Rider to compile against, which is large. To build against a Rider that is
already installed instead, pass its path:

```sh
./gradlew buildPlugin -PlocalIdePath=/Applications/Rider.app
```

## Contributing

Project structure, architecture, testing and the release process are described in
[docs/DEVELOPMENT.md](docs/DEVELOPMENT.md).

## Roadmap

- Checkmarks on individual hunks inside a diff, with a partial state for a file.
- Progress by lines of ticked hunks.
- A "mark and go to the next file" shortcut.
