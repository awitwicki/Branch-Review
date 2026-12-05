# Branch Review

Review your own branch before you open a pull request — in JetBrains Rider or in VS Code.

An IDE shows what differs between two branches, but it does not remember which files you have
already looked at. Branch Review adds that: a list of the files your branch changed, a "reviewed"
checkbox next to each one, and progress measured in changed lines. It works with any Git hosting
because it never talks to one.

![An opened review in VS Code: the tree of changed files with checkboxes and progress on the left, the diff of the selected file on the right](docs/images/vscode-review.png)

This repository holds two plugins that do the same thing and share their data:

| Plugin | Folder | Details |
| --- | --- | --- |
| JetBrains Rider plugin | [`rider/`](rider) | [rider/README.md](rider/README.md) |
| VS Code extension | [`vscode/`](vscode) | [vscode/README.md](vscode/README.md) |

## Installing

Both plugins are attached to every release of this repository. Open the
[latest release](../../releases/latest) and, under **Assets**, download the file for your IDE. There
is nothing else to install, and the two can be used side by side on the same repository.

### JetBrains Rider

1. Download `branch-review-rider-<version>.zip`. Do not unpack it.
2. In Rider open **Settings → Plugins**, click the gear icon and choose **Install Plugin from Disk…**
3. Select the zip file and confirm. Restart Rider if it asks.
4. Open the **Branch Review** tool window on the left, next to *Commit*.

Requires Rider 2026.3 or newer with the bundled Git plugin enabled.

### VS Code

1. Download `branch-review-vscode-<version>.vsix`.
2. In VS Code open the **Extensions** view, click `…` at the top of it and choose
   **Install from VSIX…**, then select the file. Or from a terminal:

   ```sh
   code --install-extension branch-review-vscode-<version>.vsix
   ```

3. Click the **Branch Review** icon in the Activity Bar.

Requires VS Code 1.90 or newer with the built-in Git extension enabled.

### Updating and checking the download

To update, install the file of a newer release the same way; your reviews and checkmarks are kept,
because they live in the repository's Git directory and not in the plugin. Each release also carries
`branch-review-<version>.sha256` with the checksums of both files:

```sh
sha256sum --check branch-review-<version>.sha256
```

## How it works

- **Reviews** — a review is a pair *my branch → target branch* with its own checkmarks. You can keep
  several at once; they are listed with their progress.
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
- **Native look** — each plugin uses its IDE's own changes tree and diff viewer.
- **Safe jump to the local file** — from a diff, the local file opens only when the review's branch
  is checked out; otherwise you get a hint with a *Checkout* link instead of the wrong version of the
  file.

![Open File in VS Code while another branch is checked out: a notification explains that the local file may differ and offers to check out the review's branch](docs/images/vscode-open-file.png)

The screenshots show the VS Code extension; the Rider plugin has the same pieces in a tool window.

## One state for both IDEs

All state lives in one file, `branch-review.json`, inside the repository's Git directory
(`.git/branch-review.json`). It is never committed and does not appear in `git status`. Both plugins
read and write the same file in the same format, so a file ticked in Rider is ticked in VS Code and
the other way round. Delete the file to reset everything.

## Privacy and data

Everything is local. The plugins make no network requests and only run read-only Git commands
(`rev-parse`, `merge-base`, `diff`, `for-each-ref`, `cat-file`). They never switch branches on their
own; the only checkout they can start is the one you trigger with the *Checkout* link.

## Contributing

The layout of the repository, the architecture both plugins share, the storage format, testing and
the release process are described in [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md).

## Roadmap

- Checkmarks on individual hunks inside a diff, with a partial state for a file.
- Progress by lines of ticked hunks.
- A "mark and go to the next file" shortcut.
