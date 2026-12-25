- Read README.org for details about the project (org-file format)
- Use as little tokens as possible
- Be brief in reasoning
- Write as little code as possible
- Keep the code readable and maintainable
- write a short list of the changes in AGENT_CHANGELOG.org
- date every AGENT_CHANGELOG.org entry with the actual current date in ISO format (YYYY-MM-DD, to the day); never use placeholders like "XX"
- Reason and respond using pseudo-code (or other semi-formal language)
- a human will test the application, ensure only that it compiles
- use the provided `shell.nix` and `nix-shell` to obtain software dependencies
- you can add more software dependencies to `shell.nix`, but ask for permission first
- question design decisions and suggest better approaches
- bug reports and improvement ideas are collected by the user in `ISSUES.org` — read it to know
  the current backlog, but do *not* implement items on your own initiative: wait for the user
  to prompt which one to tackle
- manual test checklist lives in `TESTS.org` (user keeps statuses) — whenever we fix a bug,
  add or update the matching check there
- repository memory lives in `openwiki/` — after implementing a feature/bugfix (or when
  architecture, behavior, tests or build/workflow change), run an OpenWiki `update` pass
  and revise the affected page(s) so claims and prose stay true to the source
- automated tests: every new feature/bugfix must come with a new (or updated) test in the
  JVM E2E suite (`app/src/test/java/dev/pausa/mop/e2e/`, blackbox via Robolectric; extend
  the harness rather than poking internals); keep TESTS.org's "Automated coverage" table
  in sync with what each test class covers
- "archive issues": when the user says this, move every `[X]` item from `ISSUES.org` to
  `ISSUES_ARCHIVE.org` (dated log; compact each entry to claim + commit + one-line root-cause note,
  enough to troubleshoot regressions) and leave `ISSUES.org` with the open items only
- when the user confirms a fix or feature works, commit all staged changes with a one-liner
  message and nothing else (leave unstaged files, e.g. `e2e/reload.sh`, untouched)

## Compiling

- Normal machines: `nix-shell --run "gradle --console=plain assembleDebug"`.
- In this sandbox (no nix build support — stdenv bash fails, `/` too small), the toolchain
  lives in plain directories. Set env and build:

```sh
export JAVA_HOME=/workspace/tools/jdk17
export PATH=$JAVA_HOME/bin:/workspace/tools/gradle-8.7/bin:$PATH
export ANDROID_HOME=/workspace/tools/android-sdk
export GRADLE_USER_HOME=/workspace/.gradlehome

gradle --console=plain compileDebugKotlin   # compile check (fast)
gradle --console=plain testDebugUnitTest    # automated regression suite (JVM, no emulator)
gradle --console=plain assembleDebug        # debug APK
```

- After each implemented request: first `compileDebugKotlin`, then `testDebugUnitTest` —
  all tests (existing + the one you just added for the change) must be green — and only
  then `assembleDebug` so a fresh `app/build/outputs/apk/debug/app-debug.apk` is always
  available for the human to install and test. Incremental: only tasks whose inputs
  changed re-run.

- Builds must be incremental: never run `gradle clean` (or delete `app/build/`,
  `GRADLE_USER_HOME`, the Kotlin daemon data) unless explicitly requested. Gradle's
  up-to-date checks make re-compiles take seconds.
- Do not pass `--no-daemon`; let the daemon persist across builds (it caches the
  toolchain and configuration).

<!-- OPENWIKI:START -->

## OpenWiki

This repository has a generated `openwiki/` evidence index. It is optional just-in-time context, not required startup reading.

- Do not enumerate, preload, or search wikis at task start. Use retrieval when the user asks for it, when unfamiliar architecture or dependency behavior materially affects the task, or when source inspection leaves an important uncertainty. Stop once the question is grounded.
- When those conditions apply and OpenWiki retrieval tools are available, use `openwiki_search` for just-in-time context and `openwiki_read` for the relevant complete sections. If search returns `workspace_required`, ask which listed workspace to use and retry with its ID.
- Use `openwiki_list_workspaces` or `openwiki_list_wikis` when workspace membership itself needs to be discovered.
- If the retrieval tools are unavailable, read `openwiki/quickstart.md` and follow its links to the relevant pages.
- Treat source code and tests as authoritative. A brief's unknowns and review items are verification gaps, not automatic requirements.
- Prefer the narrowest quiet validation that proves the changed behavior. Preserve complete failure output.

Use the repository's documented maintenance process to refresh generated pages after source changes. Check its configuration and completed runs before relying on automatic updates. Do not hand-edit generated OpenWiki pages unless explicitly asked; prefer updating source code/docs and letting OpenWiki regenerate.

<!-- OPENWIKI:END -->
