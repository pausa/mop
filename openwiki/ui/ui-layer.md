---
type: ui-layer
title: UI layer — navigation, screens, and view model
description: Compose navigation with mop:// deep links, Conversations/Chat/Settings screens, MessengerViewModel state, one-handed layout, unread derivation, and settings toggles.
tags: [ui, compose, navigation, viewmodel, deep-links]
verified:
  - by: openwiki/0.11.0
    at: 2026-12-25T22:47:06.678Z
sources:
  - id: openwiki-source-23a54eb864058a229ce31eba
    resource: repo://app/src/main/java/dev/pausa/mop/core/AppContainer.kt
  - id: openwiki-source-052b2b0b053a45525eaec435
    resource: repo://app/src/main/java/dev/pausa/mop/MainActivity.kt
  - id: openwiki-source-26437e388a914b993e4ae114
    resource: repo://app/src/main/java/dev/pausa/mop/service/DirectorService.kt
  - id: openwiki-source-e13f8e065bd9d2bdb296950f
    resource: repo://app/src/main/java/dev/pausa/mop/ui/nav/AppNav.kt
  - id: openwiki-source-aa8ea2c8d3370e3795526cbf
    resource: repo://app/src/main/java/dev/pausa/mop/ui/screens/ChatScreen.kt
  - id: openwiki-source-effb22457cffdf30b104df88
    resource: repo://app/src/main/java/dev/pausa/mop/ui/screens/ConversationsScreen.kt
  - id: openwiki-source-98aa283fd825a3384fad9b06
    resource: repo://app/src/main/java/dev/pausa/mop/ui/screens/MessengerViewModel.kt
  - id: openwiki-source-e4dc0a585953bcd1b6378724
    resource: repo://TESTS.org
generated: { by: "pi", at: "2026-12-25T22:47:06.678Z" }
---

# UI layer: navigation, screens, and view model

Single-activity Compose app: `MainActivity` sets the edge-to-edge theme and hosts
`AppNav`; notification permission (API 33+) is requested on launch
([MainActivity.kt#L24-L43](../../app/src/main/java/dev/pausa/mop/MainActivity.kt#L24-L43)).

## Navigation and deep links

`AppNav` defines three routes — `conversations` (start), `settings`, and
`chat/{conversationId}/{title}` — plus an implicit deep link `mop://chat/...`
used by Director notifications
([ui/nav/AppNav.kt#L17-L77](../../app/src/main/java/dev/pausa/mop/ui/nav/AppNav.kt#L17-L77)):

- Route args are encoded with `Uri.encode` (not `URLEncoder`), because pathname
  args with spaces become `+` otherwise — the deep-link regression where
  title-keyed chats opened empty (see
<!-- openwiki: broken internal link [testing/verification.md] file "testing/verification.md" does not exist. Fix the href or restore the target, then delete this comment. -->
  [Testing](testing/verification.md)).
- Taps while the app is open arrive as `onNewIntent`; `MainActivity` forwards
  them into the nav controller through a handler registered by `AppNav`
  ([MainActivity.kt#L18-L21](../../app/src/main/java/dev/pausa/mop/MainActivity.kt#L18-L21)).
- The ViewModel is created through an explicit `viewModelFactory` bound to *this
  activity's* application — the process-cached default factory leaked a
  previous app instance in Robolectric tests.

## MessengerViewModel

`MessengerViewModel` (AndroidViewModel) reaches the container via `ContainerHost`
and exposes ([ui/screens/MessengerViewModel.kt#L23-L58](../../app/src/main/java/dev/pausa/mop/ui/screens/MessengerViewModel.kt#L23-L58)):

- `conversations` / `enabledPlugins` mirrored straight from `Messenger`.
- `unreadCounts` derived by combining conversations, messages and `lastOpened`:
  an unread message is `INCOMING && timestamp > lastOpened[convId]` — opening
  the chat (`markOpened`) both persists the open time **and** clears the shade
  notification via `DirectorService.clear`
  ([ui/screens/MessengerViewModel.kt#L60-L79](../../app/src/main/java/dev/pausa/mop/ui/screens/MessengerViewModel.kt#L60-L79)).
- `send(...)` wraps `Messenger.sendMessage` and reports the failure reason
  through a callback: a `null` id (no owning platform) and a thrown exception
  both surface as failure text, powering the chat's "Reply failed" dialog that
  keeps the draft ([ui/screens/MessengerViewModel.kt#L102-L112](../../app/src/main/java/dev/pausa/mop/ui/screens/MessengerViewModel.kt#L102-L112)).
- Mutators: `deleteConversation` (tombstone + notification clear),
  `setPluginEnabled`, `setHideSourceNotifications` (persisted flag, applied live
  to `NotificationBus.cancelWhenCaptured`), `setBarSettingsLeft`
  ([ui/screens/MessengerViewModel.kt#L84-L100](../../app/src/main/java/dev/pausa/mop/ui/screens/MessengerViewModel.kt#L84-L100),
  [ui/screens/MessengerViewModel.kt#L138-L147](../../app/src/main/java/dev/pausa/mop/ui/screens/MessengerViewModel.kt#L138-L147)).
- Side helpers over `PackageManager`: `sourceApps` (installed messaging apps for
  the launch menu — empty under Robolectric), `launchSourceApp`, `appIcon`,
  `hasNotificationAccess()` + `openNotificationAccessSettings()` for the
  Settings row.

## Screens

**ConversationsScreen** — one-handed list: `LazyColumn(reverseLayout = true)` so
the newest conversation sits at the bottom in thumb zone and stays anchored on
updates; a bottom bar shows Settings and one launch button per installed source
app (order controlled by the `barSettingsLeft` flag); row labels show the real
source-app name when the bridged conversation records a `sourcePackage`
(`MessengerViewModel.sourceAppName`), else the plugin name; rows offer
long-press → Delete with a confirm dialog
([ui/screens/ConversationsScreen.kt#L96-L140](../../app/src/main/java/dev/pausa/mop/ui/screens/ConversationsScreen.kt#L96-L140),
[ui/screens/MessengerViewModel.kt#L176-L178](../../app/src/main/java/dev/pausa/mop/ui/screens/MessengerViewModel.kt#L176-L178)).

**ChatScreen** — also `reverseLayout = true` (newest bubble next to the input
bar, IME keeps it visible natively); bubbles long-press-copy to clipboard; text
runs through `linkified()` (`Linkify.WEB_URLS` → annotated links); the "open in
app" button lives in the input row, and a send failure shows the
"Reply failed" dialog with the draft copied to the clipboard
([ui/screens/ChatScreen.kt#L74-L175](../../app/src/main/java/dev/pausa/mop/ui/screens/ChatScreen.kt#L74-L175)).

**SettingsScreen** — notification-access row (state + jump to system settings),
per-platform enable switches, and the app-level toggles
(`hideSourceNotifications`, `barSettingsLeft`)
([ui/screens/SettingsScreen.kt#L33-L121](../../app/src/main/java/dev/pausa/mop/ui/screens/SettingsScreen.kt#L33-L121)).

## Cross-links

The UI never talks to Android services directly except through
`DirectorService.clear`; all messaging state flows from `Messenger` (see
<!-- openwiki: broken internal link [architecture/core.md] file "architecture/core.md" does not exist. Fix the href or restore the target, then delete this comment. -->
[Core architecture](architecture/core.md)), and the shade-notification
machinery it interacts with lives in
<!-- openwiki: broken internal link [background-services.md] file "background-services.md" does not exist. Fix the href or restore the target, then delete this comment. -->
[Background services](background-services.md).
