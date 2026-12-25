---
type: platform-notification-bridge
title: Notification bridge — the phase-1 platform
description: Capture pipeline from source-app notifications to conversations; dedup, self-echo suppression, calls, reply-via-RemoteInput, open-in-app fallbacks, and reduce-clutter.
tags: [notification-bridge, whatsapp, telegram, signal, remoteinput, dedup]
verified:
  - by: openwiki/0.11.0
    at: 2026-12-25T21:54:20.691Z
sources:
  - id: openwiki-source-a6481d1dc4b52882ebac7796
    resource: repo://app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt
generated: { by: "pi", at: "2026-12-25T21:54:20.691Z" }
---

# Notification bridge (phase 1 platform)

The `notification` platform needs no credentials: it piggybacks on the messaging
notifications the phone already shows. Three pieces collaborate in
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt] file "app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
[plugins/notification/NotificationBus.kt](app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt):

```
NotificationBusService (system-bound listener)
        │ sbn → onPosted(): extract, dedup, cache PendingIntents
        ▼
NotificationBus (static in-process bus: Routed flow + caches)
        │ collectInto() … cold-start queue
        ▼
NotificationBusPlugin (PlatformPlugin)
        │ route(): convKey → conversation id, Messages → Messenger
        └ sendMessage(): replay cached RemoteInput actions
```

## Supported packages

Interception is limited to WhatsApp, WhatsApp Business, Telegram and Signal
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L55-L57] file "app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
([NotificationBus.kt#L55-L57](app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L55-L57));
everything else is logged once and ignored.

## Capture pipeline (`onPosted`)

`NotificationBusService.onNotificationPosted` → `NotificationBus.onPosted(sbn)`
runs per system notification
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L168-L216] file "app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
([NotificationBus.kt#L168-L216](app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L168-L216)):

1. **Extract** messages: prefer `MessagingStyle` (per-message sender/text/time,
   last 20 kept); fall back to `InboxStyle` text lines (bundled summaries, e.g.
   Telegram groups), then to single big/text extras with `postTime` as timestamp
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L249-L277] file "app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
   ([NotificationBus.kt#L249-L277](app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L249-L277)).
2. **Derive the convKey**: notification `shortcutId`, else title, else first
   sender, else `pkg/notificationId`. PendingIntents are cached under this key:
   the reply action (`remoteInputs` non-empty) and the `contentIntent`.
   Replace-on-better only — an *actionless* repost (WhatsApp reactions/read
   receipts, Signal "mark as read") must not evict a still-valid reply action;
   genuinely dead actions are evicted on send failure instead
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L187-L196] file "app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
   ([NotificationBus.kt#L187-L196](app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L187-L196)).
3. **Per-notification dedup**: the `seen[convKey]` set keeps the extracted
   style-history; `retainAll(current) + add(new)` yields only never-seen messages
   as the routed delta, so listener reconnects re-posting style history don't
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L198-L209] file "app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
   duplicate ([NotificationBus.kt#L198-L209](app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L198-L209)).
4. **Self-echo suppression**: WhatsApp re-posts the conversation notification
   with one's own RemoteInput reply appended. Named senders are authoritative —
   the style's own user name identifies echoes, any other name is a real contact;
   senderless messages are echoes only if the text matches MOP's own send within
   a 120 s window (tracked by `markSent` on every plugin send)
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L113-L127] file "app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
   ([NotificationBus.kt#L113-L127](app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L113-L127)).
   A notification that is *only* echoes is cancelled from the shade.
5. **Emit** a `Routed(pkg, convKey, title, newMessages, isCall)` delta.

**Calls**: `CATEGORY_CALL` notifications never create a conversation; the plugin
routes them into an existing conversation of the same title, prefixing text with
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L375-L392] file "app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
a phone emoji, or drops them ([NotificationBus.kt#L375-L392](app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L375-L392)).

**Cold-start queue**: `SharedFlow(replay=0)` holds nothing for late subscribers,
and the listener can capture notifications before the plugin's collector
attaches. `collectInto` queues up to 128 emitted `Routed`s until attach, then
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L64-L98] file "app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
drains them first ([NotificationBus.kt#L64-L98](app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L64-L98)).

## convKey → conversation merging

One chat can surface under *different* convKeys (individual posts vs bundled
summaries). The plugin merges by display title: the first routed key fashions the
conversation id `"notification:<convKey>"`; later keys with the same title bind
into that conversation via `bindConvKey`, so replies and open-in-app try every
key's cached action. Cost accepted for phase 1: two different chats sharing one
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L374-L401] file "app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
title also merge ([NotificationBus.kt#L374-L401](app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L374-L401)).
Additionally the plugin drops reposts whose *last* message text equals the last
already-routed one (drifted-timestamp re-emits).

## Sending

`NotificationBusPlugin.sendMessage` replays the cached reply `PendingIntent`s:
it fetches all actions bound to the conversation, tries them newest-convKey
first, fills every `RemoteInput` result key with the text, marks the text
as just-sent (echo tracking), and evicts + skips actions whose send fails
(e.g. PendingIntent cancelled by the source app). If nothing is cached or
everything fails, it throws `IOException` with a "open it in the source app"
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L340-L373] file "app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
hint ([NotificationBus.kt#L340-L373](app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L340-L373)).
`Messenger` then records the outgoing message locally (see
[Core architecture](../architecture/core.md)).

## Open in app

`NotificationBus.openInApp` fades layered: (1) send the cached `contentIntent`
of any convKey bound to the conversation — opens the *exact chat*; (2) fall back
to the source app's launcher intent (front page); (3) return a failure reason
for a toast; every step logs under tag `NotificationBridge`
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L219-L245] file "app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
([NotificationBus.kt#L219-L245](app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L219-L245)).
The `<queries>` manifest block exists so step 2 can see the target packages at
all (see [Background services](../background-services.md)).

## Reduce clutter

Setting `hideSourceNotifications` (Settings screen → `SecureStore` → read live
into `NotificationBus.cancelWhenCaptured`) cancels the source app's notification
as soon as MOP captured it (routed *or* deduped, since PendingIntents are cached
before any cancel). Calls and un-extractable notifications are never cancelled
<!-- openwiki: broken internal link [app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L60-L65] file "app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt" does not exist. Fix the href or restore the target, then delete this comment. -->
([NotificationBus.kt#L60-L65](app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L60-L65)).

## Known limits (phase 1, per README)

No history/contacts beyond notification content, no chat initiation from MOP,
capture only while source apps may notify, and title-based merging can
over-merge same-titled chats.
