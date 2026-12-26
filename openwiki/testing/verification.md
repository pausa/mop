---
type: testing-verification
title: Testing and verification
description: JVM Robolectric E2E suite driving the real pipeline, the blackbox harness design, real-platform e2e publish scripts, and build/check commands.
tags: [testing, robolectric, e2e, gradle, verification]
verified:
  - by: openwiki/0.11.0
    at: 2026-12-26T10:06:18.455Z
sources:
  - id: openwiki-source-8037e2358a2c4f9b2c722a11
    resource: repo://AGENTS.md
  - id: openwiki-source-95770e3bd54a6870acf6f0e1
    resource: repo://app/src/main/java/dev/pausa/mop/MasterApp.kt
  - id: openwiki-source-1d37523ebdba3ad5999ed656
    resource: repo://app/src/test/java/dev/pausa/mop/e2e/CaptureAndDedupE2E.kt
  - id: openwiki-source-45562935932bdf139f140907
    resource: repo://app/src/test/java/dev/pausa/mop/e2e/MopE2E.kt
  - id: openwiki-source-1fcab528f576f68e8ac5a7ca
    resource: repo://app/src/test/java/dev/pausa/mop/e2e/TestApp.kt
  - id: openwiki-source-aae7631e9e02100ffe8e1170
    resource: repo://app/src/test/java/dev/pausa/mop/e2e/UiE2E.kt
  - id: openwiki-source-6af41684a503105132fe3d50
    resource: repo://app/src/test/java/dev/pausa/mop/service/DirectorIdsTest.kt
  - id: openwiki-source-803a0ab5816fa6252ada78ae
    resource: repo://README.org
  - id: openwiki-source-e4dc0a585953bcd1b6378724
    resource: repo://TESTS.org
generated: { by: "pi", at: "2026-12-26T10:06:18.455Z" }
---

# Testing and verification

Every feature/bugfix ships with a test in the blackbox suite
`app/src/test/java/dev/pausa/mop/e2e/`; the manual checklist in `TESTS.org` and
this suite's "Automated coverage" table must stay in sync (per `AGENTS.md`).

## Harness design (MopE2E + TestApp)

The suite is *blackbox against the real app*, not unit tests of internals:

- **`TestApp`** reproduces production startup exactly — `AppContainer.create` +
  `collectIncoming` + `DirectorService.start` — except that `SecureStore` gets a
  plain `SharedPreferences` and the notification platform is pre-enabled
  ([test/TestApp.kt#L23-L41](../../app/src/test/java/dev/pausa/mop/e2e/TestApp.kt#L23-L41)).
  Preferences and `filesDir` are namespaced per test instance so Robolectric's
  reused app directory and the debounced `ChatStore` writer can't leak state
  between tests.
- **`MopE2E`** (abstract base, `@Config(application = TestApp, sdk = [34])`)
  provides the "phone": `post()` builds a real `Notification` and calls
  `NotificationBusService.onNotificationPosted` exactly like the system, using
  reflection to construct `StatusBarNotification`s shorter than any public
  constructor allows
  ([test/MopE2E.kt#L45-L160](../../app/src/test/java/dev/pausa/mop/e2e/MopE2E.kt#L45-L160)).
- **Namespacing & zombies**: `NotificationBus` is a process-wide object shared
  by all test methods (Robolectric recreates the Application but **not**
  statics), so tests embed a unique `ns` in titles/texts/convKeys to avoid
  cache/dedup collisions; `@After` cancels leftover container scopes so tests
  whose registrations outlive them stop consuming events
  ([test/MopE2E.kt#L53-L75](../../app/src/test/java/dev/pausa/mop/e2e/MopE2E.kt#L53-L75)).

## What the classes cover

| Class | Scope (mirror of `TESTS.org` "Automated coverage") |
| --- | --- |
| `CaptureAndDedupE2E` | capture/dedupe of individual + group (InboxStyle) posts, merging by title+package (same name across apps stays separate; same name within one app merges), echo suppression incl. the contact-repeats-my-text guard, convKey candidates + action eviction, actionless reposts, calls, tombstone ghosts/resurrection, **identical consecutive texts both landing** (the repost guard keys on text+timestamp, fix 2026-12-25), and **Telegram channel posts captured via plain EXTRA_TITLE/EXTRA_TEXT** (no MessagingStyle/InboxStyle; extrasText fallback; reg 2026-12-26) |
| `PersistenceE2E` | simulated restart (same prefs/files dir): chats, messages, read state, deletions survive |
| `UiE2E` | real Compose UI: delete dialog flow, unread badge lifecycle, reply success/failure dialogs with draft preserved, bar/navigation, deep links with **spaces in ids**, and **send in a chat with no owning plugin shows the failure dialog** (no silent success) |
| `OneHandedUiE2E` | newest-at-bottom list/chat ordering, open-in-app in input row, IME send action, bar-order setting |
| `ReadStateUiE2E` | message landing in an open chat counts as read |
| `ChatBubbleUiE2E` | long-press copies bubble text; URL detection + link annotation |
| `ClutterToggleE2E` | hide-captured toggle persists and reaches `NotificationBus.cancelWhenCaptured` |

| `DirectorIdsTest` (JVM unit) | allocator contract: per-conversation shade ids are stable, distinct, and never 1/2 (persistent/summary reserved) |

Still device-manual only (real apps; see `TESTS.org`): notification-access
grant, real WhatsApp/Telegram/Signal shade behavior, call parity details,
deep-link taps from the actual shade, `e2e/` publishes, repeated identical
texts from a real app (`TESTS.org` Capture 8), and per-conversation shade
independence (`TESTS.org` Notifications 5).

## Real-platform publishing (e2e/)

Shell scripts publish a real message from a source bot account so a phone check
is end-to-end (notification → capture → reply):
`e2e/send-telegram.sh "e2e ping"` (Bot API; arg 2 = group chat id),
`e2e/send-whatsapp.sh` (Meta Cloud API test number),
`e2e/send-signal.sh` (signal-cli), `e2e/send-all.sh` (all configured).
Secrets live in gitignored `e2e/secrets.env` (template:
`e2e/secrets.env.example`). See `TESTS.org` Capture checks 2–6 and 8.

## Running

In this sandbox (see `AGENTS.md`; normal machines wrap in `nix-shell`):

```sh
export JAVA_HOME=/workspace/tools/jdk17
export PATH=$JAVA_HOME/bin:/workspace/tools/gradle-8.7/bin:$PATH
export ANDROID_HOME=/workspace/tools/android-sdk
export GRADLE_USER_HOME=/workspace/.gradlehome

gradle --console=plain compileDebugKotlin   # fast compile check
gradle --console=plain testDebugUnitTest    # full JVM E2E regression suite
gradle --console=plain assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
```

Rules: builds must stay incremental (never `clean` / delete build dirs), the
daemon persists via `GRADLE_USER_HOME`, and after each implemented request the
sequence is compile → tests (all green) → assembleDebug.

## Keeping the wiki honest

`AGENTS.md` also requires an OpenWiki `update` pass after code/architecture/test
changes so the pages here stay claim-true (the 2026-12-25 audit-fix update was
the first exercise of that rule).
