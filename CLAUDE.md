# Branch Review

Two plugins for self-reviewing a branch — a list of the files a branch changed, "reviewed"
checkboxes and line-based progress — that share one design and one state file:

- `rider/` — JetBrains Rider plugin (Kotlin, IntelliJ Platform, no .NET part).
- `vscode/` — VS Code extension (TypeScript, no runtime dependencies).

Documentation:

- User documentation: `README.md` (overview), `rider/README.md`, `vscode/README.md`.
- Layout, shared design, storage format, per-plugin structure, release process:
  `docs/DEVELOPMENT.md` — read it before changing code, and keep it up to date when the structure or
  behaviour changes.

## Commands

Rider plugin, in `rider/`:

```sh
./gradlew test            # logic tests (need `git` on the PATH)
./gradlew buildPlugin     # build/distributions/branch-review-<version>.zip
./gradlew verifyPlugin    # JetBrains Plugin Verifier
./gradlew runIde          # sandbox IDE with the plugin
```

Gradle needs a JDK 17+ to start. If the default Java is older, set `JAVA_HOME` to a newer JDK, for
example the runtime bundled with an installed Rider. Add `-PlocalIdePath=<path to IDE>` to use an
installed IDE instead of downloading one.

VS Code extension, in `vscode/`:

```sh
npm install
npm test                                     # logic tests (need `git` on the PATH)
npm run test:ide -- "<VS Code executable>"   # the extension inside a real VS Code window
npm run package                              # branch-review-<version>.vsix
```

## Rules

For both plugins:

- The two plugins behave the same and write the same `branch-review.json`. A change of logic,
  behaviour or storage format is made in both, in the same push, with a test in each.
- `core/` is plain code: no `com.intellij.*` or `git4idea.*` imports in Kotlin, no `vscode` import in
  TypeScript. Logic goes there, test-first, against real temporary repositories (`TempGitRepo`).
- Everything outside `core/` is thin glue over platform components; do not reimplement what the
  platform already has (changes tree, diff viewer, Git integration).
- The plugins are read-only towards Git and make no network requests. The single exception is the
  checkout started by the user's click on the *Checkout* link.
- Checkmarks are set only by a user's click. A mark is `(path, blob)` and is never deleted because a
  file changed.
- UI text, code comments, commit messages and documentation are in English.
- Changing the storage format: keep older files readable, see "Storage" in `docs/DEVELOPMENT.md`.

Rider:

- Git only through Git4Idea (`IdeGitRunner`), never `ProcessBuilder`, never on the EDT.
- Every user-visible string goes into `BranchReviewBundle.properties`.

VS Code:

- Repositories, branches, uncommitted changes and the checkout come from the built-in Git
  extension's API. Only the read-only plumbing commands it lacks run a process, and only through
  `ExecGitRunner`.
- Every user-visible string goes into `src/ide/strings.ts`, or into `package.json` for what the
  manifest declares.
- No runtime dependencies: `dependencies` in `package.json` stays empty.

## Versions and releases

Every push to `main` that changes non-documentation files releases both plugins automatically
through `.github/workflows/release.yml`, under one version; the patch version is computed from the
latest `vX.Y.Z` tag.

- After changing non-documentation files, bump the version to the one the push will release: the
  latest `vX.Y.Z` tag (`git tag --sort=-v:refname | head -1`, after `git fetch --tags`) with the
  patch number increased by one. Set it in `pluginVersion` in `rider/gradle.properties`, in
  `version` in `vscode/package.json` and in the two `version` fields at the top of
  `vscode/package-lock.json` - always the same value in all of them. One bump per push is enough.
- To start a new minor or major version, set that version in the same places instead.
- Do not create `v*` tags or releases by hand.
- GitHub Actions are pinned to commit hashes with the version in a comment; keep both in sync.

## This repository is public

- No personal or machine-specific data in committed files: no real names, e-mail addresses, home
  directory paths, host names, employer or internal project names, internal URLs, ticket ids.
  Examples use neutral values (`feature/example`, `/Applications/Rider.app`).
- No secrets, tokens or credentials anywhere, including tests, workflow files and commit messages.
  The workflow uses only the built-in `GITHUB_TOKEN`.
- Working notes, plans and specs produced during development stay out of Git
  (`docs/superpowers/` and `.claude/` local files are ignored). What is worth keeping goes into
  `docs/DEVELOPMENT.md` in a cleaned-up form.
- Before committing, review `git status` and the diff for files that should not be published.
