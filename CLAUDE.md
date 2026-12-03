# Branch Review

A JetBrains Rider plugin (Kotlin, IntelliJ Platform, no .NET part) for self-reviewing a branch:
a tool window with the files a branch changed, "reviewed" checkboxes and line-based progress.

- User documentation: `README.md`
- Structure, architecture, storage format, release process: `docs/DEVELOPMENT.md` — read it before
  changing code, and keep it up to date when the structure or behaviour changes.

## Commands

```sh
./gradlew test            # logic tests (need `git` on the PATH)
./gradlew buildPlugin     # build/distributions/branch-review-<version>.zip
./gradlew verifyPlugin    # JetBrains Plugin Verifier
./gradlew runIde          # sandbox IDE with the plugin
```

Gradle needs a JDK 17+ to start. If the default Java is older, set `JAVA_HOME` to a newer JDK, for
example the runtime bundled with an installed Rider. Add `-PlocalIdePath=<path to IDE>` to use an
installed IDE instead of downloading one.

## Rules

- `core/` is plain Kotlin: no `com.intellij.*` or `git4idea.*` imports. Logic goes there, test-first,
  against real temporary repositories (`TempGitRepo`).
- `ide/`, `ui/`, `diff/` are thin glue over platform components; do not reimplement what the platform
  already has (changes tree, diff viewer).
- Git in the IDE only through Git4Idea (`IdeGitRunner`), never `ProcessBuilder`, never on the EDT.
- The plugin is read-only towards Git and makes no network requests. The single exception is the
  checkout started by the user's click on the *Checkout* link.
- Checkmarks are set only by a user's click. A mark is `(path, blob)` and is never deleted because a
  file changed.
- Every user-visible string goes into `BranchReviewBundle.properties`.
- UI text, code comments, commit messages and documentation are in English.
- Changing the storage format: keep older files readable, see "Storage" in `docs/DEVELOPMENT.md`.

## Versions and releases

Every push to `main` that changes non-documentation files is released automatically by
`.github/workflows/release.yml`; the patch version is computed from the latest `vX.Y.Z` tag.

- Do not bump `pluginVersion` in `gradle.properties` for ordinary changes. Change it only to start a
  new minor or major version.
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
