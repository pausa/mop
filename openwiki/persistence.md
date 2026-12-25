---
type: persistence
title: Persistence — ChatStore, chats.json, and SecureStore
description: JSON snapshot persistence of conversations, messages, unread state and tombstones; debounced writes and message capping; Keystore-backed preference store.
tags: [persistence, json, chatstore, securestore, settings]
verified:
  - by: openwiki/0.11.0
    at: 2026-12-25T22:19:08.755Z
sources:
  - id: openwiki-source-23a54eb864058a229ce31eba
    resource: repo://app/src/main/java/dev/pausa/mop/core/AppContainer.kt
  - id: openwiki-source-4f31901fbacefef67a5ebf85
    resource: repo://app/src/main/java/dev/pausa/mop/core/ChatStore.kt
  - id: openwiki-source-58b2052d520ce9df73b8dadd
    resource: repo://app/src/main/java/dev/pausa/mop/core/SecureStore.kt
  - id: openwiki-source-1fcab528f576f68e8ac5a7ca
    resource: repo://app/src/test/java/dev/pausa/mop/e2e/TestApp.kt
generated: { by: "pi", at: "2026-12-25T22:19:08.755Z" }
---

# Persistence: ChatStore, chats.json, and SecureStore

## ChatSnapshot and chats.json

Everything MOP needs across restarts lives in one serializable snapshot written
to `filesDir/chats.json`
([core/ChatStore.kt#L14-L29](../app/src/main/java/dev/pausa/mop/core/ChatStore.kt#L14-L29)):

| Field | Meaning |
| --- | --- |
| `conversations` | chat list with previews (`lastMessage`, `lastTimestamp`) and `sourcePackage` |
| `messages` | map `conversationId → List<Message>` (full history as far as kept) |
| `lastOpened` | `conversationId → last-open epoch millis`; powers derived unread counts |
| `deleted` | tombstones `conversationId → deletion time`; blocks notification re-capture resurrection |

## Write path and capping

`ChatStore` is a dumb durability layer: the in-memory snapshot held by
`Messenger` is the source of truth
([core/ChatStore.kt#L31-L35](../app/src/main/java/dev/pausa/mop/core/ChatStore.kt#L31-L35)).

```pseudo
replace(snapshot):
    _snapshot = snapshot.capped()          # last 500 messages per conversation
    (cancel pending save;) after 1.5s: write JSON to chats.json
```

- Writes are **debounced by 1.5 s** — a burst of messages/updates collapses into
  one disk write ([core/ChatStore.kt#L37-L47](../app/src/main/java/dev/pausa/mop/core/ChatStore.kt#L37-L47)).
- Per conversation only the **last 500 messages** are kept (`capped()`); old
  history is silently truncated at persistence time
  ([core/ChatStore.kt#L55-L57](../app/src/main/java/dev/pausa/mop/core/ChatStore.kt#L55-L57)).
- Loading is failure-tolerant: unparsable/missing file → empty `ChatSnapshot()`
  ([core/ChatStore.kt#L49-L53](../app/src/main/java/dev/pausa/mop/core/ChatStore.kt#L49-L53)).
  The JSON is written with `ignoreUnknownKeys` so older snapshots load after the
  schema gains fields ([core/ChatStore.kt#L38](../app/src/main/java/dev/pausa/mop/core/ChatStore.kt#L38)).

## Restore path

On the one startup call `Messenger.collectIncoming()`, the persisted snapshot is
copied into the live flows *before* any plugin starts, so conversations, history,
unread state and tombstones all survive restarts; later mutations persist again
via `Messenger.persist()` (see [Core architecture](architecture/core.md)).
Tombstones and `lastOpened` are ordinary snapshot fields — the same tombstone rule
(ghost older than deletion time is dropped, newer message resurrects) applies
after a restart exactly as within a session.

## SecureStore (encrypted settings)

Plugin enable flags and app-level boolean flags (UI toggles such as
`hideSourceNotifications`, `barSettingsLeft`) live in an
`EncryptedSharedPreferences` file `mop-secrets`, encrypted with an Android
Keystore master key
([core/SecureStore.kt#L14-L31](../app/src/main/java/dev/pausa/mop/core/SecureStore.kt#L14-L31)).

Key layout: `<pluginId>.enabled` for the enable flag, `app.<key>` for app flags
([core/SecureStore.kt#L34-L47](../app/src/main/java/dev/pausa/mop/core/SecureStore.kt#L34-L47)).
Per-plugin credentials and contacts were removed as dead API in the 2026-12-25
audit; reintroduce them at the `PlatformPlugin` level when a protocol plugin
(e.g. Telegram TDLib) actually needs them.

The class is `open` with an injectable `SharedPreferences` so JVM tests can pass
a plain unencrypted prefs file (no Keystore on the JVM) — this is how `TestApp`
and `PersistenceE2E.restart()` re-open identical stores across simulated
restarts (see [Testing](testing/verification.md)).
