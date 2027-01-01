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
- work flow: before implementing anything, summarise the approach in chat and wait
  for the user's approval; do not touch code before that
- check-ins: if a task looks like it will run longer than ~5 minutes, check in with
  the user first with the strategy to go forward (before continuing it)
- manual test checklist lives in `TESTS.org` (user keeps statuses) — whenever we fix a bug,
  add or update the matching check there
- repository memory is the human-curated files themselves (README.org, AGENTS.md,
  ISSUES.org, TESTS.org, AGENT_CHANGELOG.org) — keep them true; an agent must never rely
  on a stale generated summary over them
- if the project ever grows too big for a fresh agent session to read in one pass,
  regenerate a repository wiki instead of expecting agents to grep blind:
  `pi install npm:openwiki`, then run an OpenWiki `init` pass in the repo
- automated tests: every new feature/bugfix must come with a new (or updated) test in the
  JVM E2E suite (`app/src/test/java/dev/pausa/mop/e2e/`, blackbox via Robolectric; extend
  the harness rather than poking internals); keep TESTS.org's "Automated coverage" table
  in sync with what each test class covers
- test data stays anonymous: fixture/synthetic conversations use generic names ("Alice",
  "Bob") and generic message texts — never real contact names, message texts, or ids
  lifted from bug reports, device logs, or screenshots; only the bug's SHAPE goes into
  the test (comes from where, which shape order), not the reproducing data itself
- "archive issues": when the user says this, move every `[X]` item from `ISSUES.org` to
  `ISSUES_ARCHIVE.org` (dated log; compact each entry to claim + commit + one-line root-cause note,
  enough to troubleshoot regressions) and leave `ISSUES.org` with the open items only
- when the user confirms a fix or feature works, commit all staged changes with a one-liner
  message and nothing else (leave unstaged files untouched)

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
