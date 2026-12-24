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
- manual test checklist lives in `TESTS.org` (user keeps statuses; automated testing may come
  later) — whenever we fix a bug, add or update the matching check there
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
gradle --console=plain assembleDebug        # debug APK
```

- When a compilation check passes, follow it up with `gradle --console=plain assembleDebug`
  so a fresh `app/build/outputs/apk/debug/app-debug.apk` is always available for the human
  to install and test. Incremental: only tasks whose inputs changed re-run.

- Builds must be incremental: never run `gradle clean` (or delete `app/build/`,
  `GRADLE_USER_HOME`, the Kotlin daemon data) unless explicitly requested. Gradle's
  up-to-date checks make re-compiles take seconds.
- Do not pass `--no-daemon`; let the daemon persist across builds (it caches the
  toolchain and configuration).
