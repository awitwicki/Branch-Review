# Branch Review for JetBrains Rider

The JetBrains plugin of [Branch Review](../README.md): a tool window with the files your branch
changed, a "reviewed" checkbox next to each one, and a progress bar. What a review is and how
checkmarks behave is described in the [main README](../README.md#how-it-works).

Specific to this plugin:

- **Native look** — the standard changes tree (with *Group By*, *Expand All* and *Collapse All*) and
  the standard diff viewer, plus a *Hide Reviewed* toggle.
- **Diff that follows the tree** — as in the Commit window: once the diff tab is open, selecting
  another file in the tree shows that file in the same tab.
- **Safe F4** — *Jump to Source* from a diff opens the file only when the review's branch is checked
  out; otherwise you get a hint with a *Checkout* link instead of the wrong version of the file.

## Requirements

- JetBrains Rider 2026.3 or newer. The plugin has no .NET part and also loads in other
  IntelliJ-based IDEs of the same version.
- The bundled Git plugin enabled.

## Installing

1. Download `branch-review-rider-<version>.zip` from the
   [latest release](../../../releases/latest) (or [build it yourself](#building)). Do not unpack it.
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

## Building

You need Git and a JDK 17 or newer to start Gradle; everything else is downloaded. Run in this
folder:

```sh
./gradlew buildPlugin
```

The plugin archive is written to `build/distributions/branch-review-<version>.zip`.

The first build downloads Rider to compile against, which is large. To build against a Rider that is
already installed instead, pass its path:

```sh
./gradlew buildPlugin -PlocalIdePath=/Applications/Rider.app
```

More in [docs/DEVELOPMENT.md](../docs/DEVELOPMENT.md).
