---
type: core-architecture
title: Core architecture — Messenger, plugins, and DI
description: Manual dependency root (AppContainer), the PlatformPlugin contract and PluginRegistry, the Messenger state machine, and the serializable data model.
tags: [architecture, di, plugin-system, messenger, state]
verified:
  - by: openwiki/0.11.0
    at: 2026-12-25T22:19:08.755Z
sources:
  - id: openwiki-source-23a54eb864058a229ce31eba
    resource: repo://app/src/main/java/dev/pausa/mop/core/AppContainer.kt
  - id: openwiki-source-8ef6397cc387c3a891f27f98
    resource: repo://app/src/main/java/dev/pausa/mop/core/Model.kt
  - id: openwiki-source-f00e5884e894f29e8d775846
    resource: repo://app/src/main/java/dev/pausa/mop/core/PlatformPlugin.kt
  - id: openwiki-source-95770e3bd54a6870acf6f0e1
    resource: repo://app/src/main/java/dev/pausa/mop/MasterApp.kt
  - id: openwiki-source-899f0ff7310a37ed1be59a5f
    resource: repo://app/src/main/java/dev/pausa/mop/plugins/PluginRegistry.kt
  - id: openwiki-source-671129ee48827bf6ea49e441
    resource: repo://app/src/main/java/dev/pausa/mop/plugins/stub/StubPlugin.kt
generated: { by: "pi", at: "2026-12-25T22:19:08.755Z" }
---

# Core architecture: Messenger, plugins, and DI

MOP has no DI framework. One manual container wires the whole app, one interface
abstracts every messaging platform, and one class (`Messenger`) owns all
app-level messaging state.

## Dependency root

`AppContainer` is the manual DI root: it owns the `PluginRegistry`, the
`SecureStore`, and the single `Messenger` instance
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/core/AppContainer.kt#L26-L40] file "app/src/main/java/dev/pausa/mop/core/AppContainer.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
([core/AppContainer.kt#L26-L40](app/src/main/java/dev/pausa/mop/core/AppContainer.kt#L26-L40)).

- `AppContainer.create()` builds `ChatStore` → registers plugins → wraps them with
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/core/AppContainer.kt#L32-L40] file "app/src/main/java/dev/pausa/mop/core/AppContainer.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
  `SecureStore` into `Messenger` ([core/AppContainer.kt#L32-L40](app/src/main/java/dev/pausa/mop/core/AppContainer.kt#L32-L40)).
- `MasterApp.onCreate()` creates the container, calls `messenger.collectIncoming()`
  (restore persisted state + start plugin collection), and starts `DirectorService`
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/MasterApp.kt#L42-L47] file "app/src/main/java/dev/pausa/mop/MasterApp.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
  ([MasterApp.kt#L42-L47](app/src/main/java/dev/pausa/mop/MasterApp.kt#L42-L47)).
- Services and the ViewModel reach the container through the `ContainerHost`
  interface implemented by the Application
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/core/AppContainer.kt#L18-L19] file "app/src/main/java/dev/pausa/mop/core/AppContainer.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
  ([core/AppContainer.kt#L18-L19](app/src/main/java/dev/pausa/mop/core/AppContainer.kt#L18-L19)).
  The test harness `TestApp` implements the same interface, which is why the whole
  app is blackbox-testable on the JVM (see [Testing](../testing/verification.md)).

## Plugin contract

`PlatformPlugin` merges the README's two roles — *Puppet* (user-initiated sends,
conversation listing) and *Director* (background receive) — into one interface
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/core/PlatformPlugin.kt#L13-L29] file "app/src/main/java/dev/pausa/mop/core/PlatformPlugin.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
([core/PlatformPlugin.kt#L13-L29](app/src/main/java/dev/pausa/mop/core/PlatformPlugin.kt#L13-L29)):

```pseudo
interface PlatformPlugin {
    id: PlatformId; displayName: String
    incoming: Flow<Message>          // collected by Messenger + DirectorService
    suspend start()                  // idempotent background work
    suspend stop()                   // idempotent
    suspend sendMessage(convId, text): MessageId
    suspend listConversations(): List<Conversation>
}
```

`PluginRegistry` is a process-wide id→plugin map, populated once at startup; being
*registered* is not being *active* — `SecureStore.isEnabled` gates starting and
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/plugins/PluginRegistry.kt#L15-L27] file "app/src/main/java/dev/pausa/mop/plugins/PluginRegistry.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
listing ([plugins/PluginRegistry.kt#L15-L27](app/src/main/java/dev/pausa/mop/plugins/PluginRegistry.kt#L15-L27)).
Two plugins are registered today: the `NotificationBusPlugin` (the real phase-1
platform) and the `StubPlugin`, an echo-only stand-in that bounces sends back as
incoming messages after 400 ms so the app is usable with nothing configured
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/plugins/stub/StubPlugin.kt#L20-L62] file "app/src/main/java/dev/pausa/mop/plugins/stub/StubPlugin.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
([plugins/stub/StubPlugin.kt#L20-L62](app/src/main/java/dev/pausa/mop/plugins/stub/StubPlugin.kt#L20-L62)).

## Conversation id encoding

A `ConversationId` is the string `"platformId:localId"`. The part before the first
`:` routes sends back to the owning plugin; `localId()` extracts the rest
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/core/Model.kt#L6-L13] file "app/src/main/java/dev/pausa/mop/core/Model.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
([core/Model.kt#L6-L13](app/src/main/java/dev/pausa/mop/core/Model.kt#L6-L13)).
`Messenger.sendMessage` looks up `registry.get(id.substringBefore(':'))` and
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/core/AppContainer.kt#L210] file "app/src/main/java/dev/pausa/mop/core/AppContainer.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
delegates ([core/AppContainer.kt#L210](app/src/main/java/dev/pausa/mop/core/AppContainer.kt#L210)).
If no plugin owns the id, `sendMessage` returns `null` — and the ViewModel
surfaces that as a send failure (see [UI layer](../ui/ui-layer.md)).
The model types (`Conversation`, `Message`, `MessageDirection`) are all
`@Serializable` because they are persisted verbatim to `chats.json`
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/core/Model.kt#L15-L37] file "app/src/main/java/dev/pausa/mop/core/Model.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
([core/Model.kt#L15-L37](app/src/main/java/dev/pausa/mop/core/Model.kt#L15-L37)).
`Conversation.sourcePackage` records which app a bridged conversation came from;
it powers "open in app".

## Messenger state machine

`Messenger` holds four `StateFlow`s (conversations, messages-by-conversation,
lastOpened, enabledPlugins) plus an in-memory tombstone map, and runs its work on
`SupervisorJob() + Dispatchers.Default`
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/core/AppContainer.kt#L53-L76] file "app/src/main/java/dev/pausa/mop/core/AppContainer.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
([core/AppContainer.kt#L53-L76](app/src/main/java/dev/pausa/mop/core/AppContainer.kt#L53-L76)).

Startup (`collectIncoming`, called once):

1. Copy the persisted `ChatSnapshot` from `ChatStore` into the flows and rebuild
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/core/AppContainer.kt#L94-L113] file "app/src/main/java/dev/pausa/mop/core/AppContainer.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
   conversations ([core/AppContainer.kt#L94-L113](app/src/main/java/dev/pausa/mop/core/AppContainer.kt#L94-L113)).
2. Start every *enabled* plugin, then collect every registered plugin's
   `incoming` flow regardless of state (disabled platforms emit nothing while
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/core/AppContainer.kt#L103-L113] file "app/src/main/java/dev/pausa/mop/core/AppContainer.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
   stopped) ([core/AppContainer.kt#L103-L113](app/src/main/java/dev/pausa/mop/core/AppContainer.kt#L103-L113)).

Incoming message lifecycle (`recordMessage`):

- **Tombstone check**: if the conversation was user-deleted and
  `msg.timestamp <= deletedAt`, the "ghost" from notification re-captures is
  dropped; a strictly newer message removes the tombstone and recreates the
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/core/AppContainer.kt#L114-L121] file "app/src/main/java/dev/pausa/mop/core/AppContainer.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
  conversation ([core/AppContainer.kt#L114-L121](app/src/main/java/dev/pausa/mop/core/AppContainer.kt#L114-L121)).
- **Dedup**: a message equal to any of the last 5 (text + timestamp + direction)
  is skipped — covers listener reconnects re-emitting style history
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/core/AppContainer.kt#L122-L129] file "app/src/main/java/dev/pausa/mop/core/AppContainer.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
  ([core/AppContainer.kt#L122-L129](app/src/main/java/dev/pausa/mop/core/AppContainer.kt#L122-L129)).
  The notification plugin runs a *second*, earlier repost guard before this (see
  [Notification bridge](../platforms/notification-bridge.md)).
- **Preview update + persist**: `touchConversation` only advances a conversation's
  `lastMessage/lastTimestamp` when the new message is actually newer, so
  out-of-order re-emits don't clobber a newer preview
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/core/AppContainer.kt#L140-L147] file "app/src/main/java/dev/pausa/mop/core/AppContainer.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
  ([core/AppContainer.kt#L140-L147](app/src/main/java/dev/pausa/mop/core/AppContainer.kt#L140-L147)).
  Every mutation funnels into `persist()` → `ChatStore.replace`
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/core/AppContainer.kt#L149-L150] file "app/src/main/java/dev/pausa/mop/core/AppContainer.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
  ([core/AppContainer.kt#L149-L150](app/src/main/java/dev/pausa/mop/core/AppContainer.kt#L149-L150)).

Other operations:

- `sendMessage` delegates to the plugin, then *optimistically appends the outgoing
  message locally*; a failed send or missing plugin returns before any local copy
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/core/AppContainer.kt#L191-L207] file "app/src/main/java/dev/pausa/mop/core/AppContainer.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
  exists ([core/AppContainer.kt#L191-L207](app/src/main/java/dev/pausa/mop/core/AppContainer.kt#L191-L207)).
- `deleteConversation` records a tombstone and removes conversation, history and
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/core/AppContainer.kt#L155-L163] file "app/src/main/java/dev/pausa/mop/core/AppContainer.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
  lastOpened ([core/AppContainer.kt#L155-L163](app/src/main/java/dev/pausa/mop/core/AppContainer.kt#L155-L163)).
- `markOpened` stores the open time; unread counts are *derived* in the ViewModel
  from `incoming.timestamp > lastOpened[convId]` (see
  [UI layer](../ui/ui-layer.md)), not stored as counters.
- `rebuildConversations` merges plugin-listed conversations over persisted ones
  (listed win), then filters those dead-as-of their tombstone
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/core/AppContainer.kt#L169-L189] file "app/src/main/java/dev/pausa/mop/core/AppContainer.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
  ([core/AppContainer.kt#L169-L189](app/src/main/java/dev/pausa/mop/core/AppContainer.kt#L169-L189)).
- Enable/disable: `setPluginEnabled` persists the flag, starts/stops the plugin,
  and rebuilds conversations
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/core/AppContainer.kt#L78-L87] file "app/src/main/java/dev/pausa/mop/core/AppContainer.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
  ([core/AppContainer.kt#L78-L87](app/src/main/java/dev/pausa/mop/core/AppContainer.kt#L78-L87)).

## Where to cut in

- New platform → implement `PlatformPlugin`, register in `AppContainer.create`
  (the README's *Adding a new platform* recipe); see
  [Plugin systems & the notification bridge](../platforms/notification-bridge.md).
- New persisted state → extend `ChatSnapshot` in
  [Persistence](../persistence.md), then wire it through `Messenger`'s flows.
