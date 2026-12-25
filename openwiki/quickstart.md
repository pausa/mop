---
type: quickstart
title: Quickstart — MasterOfPuppets (MOP)
description: What the app is, how to build/test/install it, project conventions, and a routing map into the rest of the wiki.
tags: [quickstart, build, overview, conventions]
verified:
  - by: openwiki/0.11.0
    at: 2026-12-25T22:47:06.678Z
sources:
  - id: openwiki-source-8037e2358a2c4f9b2c722a11
    resource: repo://AGENTS.md
  - id: openwiki-source-a6481d1dc4b52882ebac7796
    resource: repo://app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt
  - id: openwiki-source-803a0ab5816fa6252ada78ae
    resource: repo://README.org
  - id: openwiki-source-c39c5158acd329db8b8d1d4f
    resource: repo://shell.nix
  - id: openwiki-source-e4dc0a585953bcd1b6378724
    resource: repo://TESTS.org
generated: { by: "pi", at: "2026-12-25T22:19:08.755Z" }
---

# Quickstart

**MasterOfPuppets (MOP)** is a lightweight Android messaging hub that integrates
existing messaging platforms. Phase 1 needs no credentials: a
`NotificationListenerService` captures notifications from WhatsApp, Telegram and
Signal, and replies are delivered *by the source app* through the notification's
RemoteInput reply action. State (chats, messages, read state, tombstones) is
persisted to `chats.json`; a foreground `DirectorService` re-surfaces everything
as unified notifications.

## Build & test

```sh
# normal machines (deps via shell.nix)
nix-shell --run "gradle --console=plain assembleDebug"

# sandboxed environments (toolchain in ./tools, see AGENTS.md)
export JAVA_HOME=/workspace/tools/jdk17
export PATH=$JAVA_HOME/bin:/workspace/tools/gradle-8.7/bin:$PATH
export ANDROID_HOME=/workspace/tools/android-sdk
export GRADLE_USER_HOME=/workspace/.gradlehome

gradle --console=plain compileDebugKotlin   # fast compile check
gradle --console=plain testDebugUnitTest    # JVM Robolectric E2E suite
gradle --console=plain assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Preserve incrementality: never run `clean` or delete build caches; run
compile → tests (all green) → assembleDebug after each change.

## Project conventions (AGENTS.md)

- E2E work items live in `ISSUES.org` (backlog) — implement only when asked;
  `TESTS.org` is the manual checklist the user keeps, including the
  "Automated coverage" table mapping each `e2e/` test class to checks.
- Every feature/bugfix adds a Robolectric test under
  `app/src/test/java/dev/pausa/mop/e2e/` (blackbox through the harness).
- Summaries go into `AGENT_CHANGELOG.org` (dated, ISO format).
- Dependency changes to `shell.nix` require user approval.
- Repository memory lives in `openwiki/`: after implementing a feature/bugfix
  (or any architecture/test/build change), run an OpenWiki `update` pass and
  revise the affected pages so claims stay true to the source.

## Where to go next

| Task | Page |
| --- | --- |
| Understand state, plugin contract, send/receive flow | [Core architecture](architecture/core.md) |
| Work on capture, dedup, echo suppression, reply, open-in-app | [Notification bridge](platforms/notification-bridge.md) |
| chats.json, snapshots, tombstones, encrypted prefs | [Persistence](persistence.md) |
| Screens, navigation, deep links, unread badges | [UI layer](ui/ui-layer.md) |
| Director service, manifest permissions, listener binding | [Background services](background-services.md) |
| The Robolectric harness, what each test covers, e2e scripts | [Testing](testing/verification.md) |
