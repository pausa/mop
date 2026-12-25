---
type: background-services
title: Background services — Director and system contracts
description: DirectorService foreground service for unified message notifications, the NotificationListenerService system binding, and the manifest permissions both require.
tags: [services, foreground-service, notifications, manifest, lifecycle]
verified:
  - by: openwiki/0.11.0
    at: 2026-12-25T21:54:20.691Z
sources:
  - id: openwiki-source-186e96b8d6739f3745947903
    resource: repo://app/src/main/AndroidManifest.xml
  - id: openwiki-source-23a54eb864058a229ce31eba
    resource: repo://app/src/main/java/dev/pausa/mop/core/AppContainer.kt
  - id: openwiki-source-052b2b0b053a45525eaec435
    resource: repo://app/src/main/java/dev/pausa/mop/MainActivity.kt
  - id: openwiki-source-95770e3bd54a6870acf6f0e1
    resource: repo://app/src/main/java/dev/pausa/mop/MasterApp.kt
  - id: openwiki-source-26437e388a914b993e4ae114
    resource: repo://app/src/main/java/dev/pausa/mop/service/DirectorService.kt
generated: { by: "pi", at: "2026-12-25T21:54:20.691Z" }
---

# Background services: Director and system contracts

Two Android services run in the background; both are wired in the manifest and
started from app startup (see [Core architecture](architecture/core.md)).

## DirectorService (foreground)

`DirectorService` is the runtime embodiment of the README's "Director" role: it
collects every registered plugin's `incoming` flow and re-surface each message as
a *unified* MOP notification
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/service/DirectorService.kt#L29-L69] file "app/src/main/java/dev/pausa/mop/service/DirectorService.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
([service/DirectorService.kt#L29-L69](app/src/main/java/dev/pausa/mop/service/DirectorService.kt#L29-L69)).

- **Startup/lifecycle**: `MasterApp` calls `DirectorService.start(this)`, which
  uses `startForegroundService` on API 26+. `onCreate` promotes it to foreground
  with a low-importance "Listening for messages" notification and the
  `dataSync` foreground-service type; `onStartCommand` returns `START_STICKY`
  and re-collects (cancelling previous jobs) on every start
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/service/DirectorService.kt#L39-L59] file "app/src/main/java/dev/pausa/mop/service/DirectorService.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
  ([service/DirectorService.kt#L39-L59](app/src/main/java/dev/pausa/mop/service/DirectorService.kt#L39-L59)).
  The persistent notification keeps the collection alive beyond
  background-execution limits.
- **Per-message notification**: `notifyMessage` builds a
  `MessagingStyle` notification keyed by `convId.hashCode()`, keeping the last 20
  messages per conversation in memory so the shade shows history. The tap
  PendingIntent opens the implicit deep link `mop://chat/{id}/{title}`
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/service/DirectorService.kt#L72-L105] file "app/src/main/java/dev/pausa/mop/service/DirectorService.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
  ([service/DirectorService.kt#L72-L105](app/src/main/java/dev/pausa/mop/service/DirectorService.kt#L72-L105)).
- **Grouping**: when 2+ conversations have live notifications, an `InboxStyle`
  group summary (id `SUMMARY_ID`) is maintained under `GROUP_KEY`. All grouping
  state (`histories`, `titles`, `notified`) lives on the *companion object*
  because the service is single-instance per process — that's how the ViewModel
  can clear notifications without binding
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/service/DirectorService.kt#L152-L190] file "app/src/main/java/dev/pausa/mop/service/DirectorService.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
  ([service/DirectorService.kt#L152-L190](app/src/main/java/dev/pausa/mop/service/DirectorService.kt#L152-L190)).
- **Channels**: `ensureChannel` creates "Incoming messages" (default importance)
  and "Background service" (low, no badge), and deletes the obsolete pre-split
  `mop.director` channel so settings don't show a stale entry
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/service/DirectorService.kt#L107-L126] file "app/src/main/java/dev/pausa/mop/service/DirectorService.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
  ([service/DirectorService.kt#L107-L126](app/src/main/java/dev/pausa/mop/service/DirectorService.kt#L107-L126)).
- **Clearing**: `DirectorService.clear(context, convId)` cancels the conversation
  notification and refreshes the summary. The ViewModel calls it when a chat is
  opened or deleted, so opening a chat in-app also clears its shade notification
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/service/DirectorService.kt#L192-L195] file "app/src/main/java/dev/pausa/mop/service/DirectorService.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
  ([service/DirectorService.kt#L192-L195](app/src/main/java/dev/pausa/mop/service/DirectorService.kt#L192-L195)).

Note: the Director surfaces *everything* it collects; whether a plugin is enabled
is enforced at the plugin's `start()`/emission level, not here.

## NotificationBusService (system-bound listener)

`NotificationBusService` extends `NotificationListenerService` — the OS binds it
when the user grants "notification access". It forwards every posted
notification into the static `NotificationBus.onPosted` pipeline and cancels
echo-only reposts when told to. Its permissions, extraction, and dedup behavior
are covered in [Notification bridge](platforms/notification-bridge.md).
Manifest declaration: exported, with the
`BIND_NOTIFICATION_LISTENER_SERVICE` permission and the standard
`NotificationListenerService` intent filter
<!-- openwiki: broken internal link [app/src/main/AndroidManifest.xml#L52-L61] file "app/src/main/AndroidManifest.xml" does not exist. Fix the href or restore the target, then delete this comment. -->
([AndroidManifest.xml#L52-L61](app/src/main/AndroidManifest.xml#L52-L61)).

## Manifest contracts

| Requirement | Where | Why |
| --- | --- | --- |
<!-- openwiki: broken internal link [app/src/main/AndroidManifest.xml#L4-L8] file "app/src/main/AndroidManifest.xml" does not exist. Fix the href or restore the target, then delete this comment. -->
| `INTERNET`, `POST_NOTIFICATIONS` (runtime-requested on 33+), `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC` | [AndroidManifest.xml#L4-L8](app/src/main/AndroidManifest.xml#L4-L8) | sending/receiving, posting shade notifications, keeping Director alive |
<!-- openwiki: broken internal link [app/src/main/AndroidManifest.xml#L10-L15] file "app/src/main/AndroidManifest.xml" does not exist. Fix the href or restore the target, then delete this comment. -->
| `<queries>` for launcher intents | [AndroidManifest.xml#L10-L15](app/src/main/AndroidManifest.xml#L10-L15) | package visibility (API 30+): "open in app" must be able to resolve installed messaging apps' launch intents |
<!-- openwiki: broken internal link [app/src/main/AndroidManifest.xml#L21-L41] file "app/src/main/AndroidManifest.xml" does not exist. Fix the href or restore the target, then delete this comment. -->
| `MainActivity` `singleTop` + `mop://` VIEW intent filter | [AndroidManifest.xml#L21-L41](app/src/main/AndroidManifest.xml#L21-L41) | notification taps route into `Routes.chat` via deep links, handled even when the app is already open (`onNewIntent`) |
<!-- openwiki: broken internal link [app/src/main/AndroidManifest.xml#L18] file "app/src/main/AndroidManifest.xml" does not exist. Fix the href or restore the target, then delete this comment. -->
| `allowBackup=false` | [AndroidManifest.xml#L18](app/src/main/AndroidManifest.xml#L18) | chat/config data never leaves the device |
