# Contributing to SeliaLists

Anyone can contribute code, tests, documentation and fixes. You do not need collaborator access.

## Before you start

Search existing issues and PRs. For a small fix, fork the repository, branch from `main`, and open a PR. For a new feature, a permission change or a substantial redesign, open an issue first and agree on the scope with a maintainer.

## Build and verify

Start with the [README](README.md) for the applicable setup and distribution. Test the changed behavior and check one nearby case that should stay the same. Add a regression test when practical.

Use a synthetic two-page score for page turns; separately try moving between two one-page songs in a set. Name which transition you tested rather than treating them as the same case.

### Project-specific checks and constraints

### Set up

Use JDK 17 and Android SDK 37. Add your local SDK path to the ignored `local.properties` file:

```properties
sdk.dir=C\:/path/to/Android/Sdk
```

### Check a change

```powershell
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug --no-daemon --console=plain
.\gradlew.bat assembleDebugAndroidTest --no-daemon --console=plain
```

Run connected tests on an unlocked emulator or device with the screen kept awake. Keep changes small. Do not add permissions, network services, telemetry, or PDF dependencies without explaining why Android platform APIs are insufficient.

Use Conventional Commits, such as `fix: reject malformed PDF imports`.

## What to put in the PR

Submit one reviewable change. Explain the problem, link the issue if there is one, and describe the observed result before and after the change. List commands or manual steps and their results, not just “tested.” Name anything you could not verify. Do not mix in unrelated refactors or generated files.

## Review and AI-assisted work

A human maintainer reviews external contributions and decides what merges. Passing checks alone is not approval. You are responsible for every line you submit, including AI-assisted changes: read the diff, run the relevant checks yourself and respond to review. Please do not send speculative bulk fixes or repeated variants of the same PR.

## Security and licensing

Report sensitive issues privately as described in [SECURITY.md](SECURITY.md).

Use synthetic or public fixtures. Remove credentials, signing files and personal data from logs and screenshots. Only submit material you have the right to contribute under the repository’s applicable terms. The [MIT license](LICENSE) covers the project’s original work; third-party code and assets keep their own licenses and attribution.
