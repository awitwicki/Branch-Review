# Branch Review for VS Code

The VS Code extension of Branch Review: a view with the files your branch changed, a "reviewed"
checkbox next to each one, and progress measured in changed lines. Review your own branch before you
open a pull request, without leaving the editor and without any Git hosting involved.

It has a twin for JetBrains Rider in the same repository. Both keep their state in the same file,
so checkmarks set in one IDE show up in the other.

## Features

- **Reviews** — a review is a pair *my branch → target branch* with its own checkmarks. The view
  lists them with their progress.
- **Only your changes** — files are compared from the merge-base to the tip of your branch.
- **No branch switching** — a review can be opened and read while another branch is checked out.
- **Checkmarks bound to content** — a checkmark is stored as *path + Git blob hash*. Change the file
  and the checkmark disappears; bring the old content back and it reappears. Nothing is ever ticked
  automatically.
- **Progress by lines** — the percentage is the share of changed lines in ticked files.
- **Uncommitted changes** — a separate group, shown when the review's branch is checked out. No
  checkboxes, not counted.
- **Native look** — a tree view with checkboxes, file icons and status badges, the standard diff
  editor, and a *Hide Reviewed* toggle.
- **Safe "Open File"** — the button in the title of a review diff opens the local file only when the
  review's branch is checked out; otherwise it explains why not and offers a *Checkout* button.

## Requirements

VS Code 1.90 or newer with the built-in Git extension enabled, and a trusted workspace.

## Installing

1. Download `branch-review-vscode-<version>.vsix` from the latest release of the repository (or
   [build it yourself](#building)).
2. In VS Code open the **Extensions** view, click `…` and choose **Install from VSIX…** — or run
   `code --install-extension <file>.vsix`.

## Usage

1. Click the **Branch Review** icon in the Activity Bar.
2. Click **New Review…** (`+`), pick *my branch* (the current one is preselected) and the *target
   branch* (the one you picked last time is preselected). Only local branches are listed.
3. Click a file to open its diff; clicking another file reuses the same preview tab. Tick the
   checkbox when you are done with a file. Ticking a folder ticks the files under it.
4. **Back to Reviews** (`←`) returns to the list and closes the review's diff tabs.

To delete a review, use the trash icon on its row, its context menu, or the Delete key
(Cmd+Backspace on macOS); or **Delete Review** in the toolbar of the opened review. A review is also
removed automatically when its branch no longer exists.

## Differences from the Rider plugin

| Rider | VS Code |
| --- | --- |
| Progress bar above the tree | A text bar in the first line of the view: `▰▰▰▰▰▱▱▱▱▱  52% · 3 of 7 files` |
| Double click or Enter opens the diff | Single click opens it in a preview tab, as everywhere in VS Code |
| F4 (*Jump to Source*) with a hint balloon | **Open File** button in the diff's title bar with a notification |
| *Group By* and *Expand All* in the toolbar | Folders only, with single-child chains merged; *Collapse All* |

Diffs of binary files are opened through the built-in Git extension (so images are rendered); its own
*Open File* button is not guarded by the branch check.

Using both IDEs on one repository is fine. The state file is always replaced atomically, so it
cannot be corrupted; ticking checkboxes in both IDEs within the same few milliseconds can lose one
of the two clicks.

## Privacy and data

Everything is local. The extension makes no network requests and runs only read-only Git commands
(`rev-parse`, `merge-base`, `diff`, `for-each-ref`, `cat-file`). The only checkout it can start is
the one you trigger with the *Checkout* button.

All state lives in `branch-review.json` inside the repository's Git directory
(`.git/branch-review.json`). It is never committed and does not appear in `git status`. Delete the
file to reset everything.

## Building

You need Git and Node.js 20 or newer. Run in this folder:

```sh
npm install
npm run package
```

The extension is written to `branch-review-<version>.vsix`. Architecture, testing and the release
process are described in `docs/DEVELOPMENT.md` of the repository.
