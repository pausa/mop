---
type: platform-notification-bridge
title: Notification bridge — the phase-1 platform
description: Capture pipeline from source-app notifications to conversations; dedup, self-echo suppression, calls, reply-via-RemoteInput, open-in-app fallbacks, and reduce-clutter.
tags: [notification-bridge, whatsapp, telegram, signal, remoteinput, dedup]
verified:
  - by: openwiki/0.11.0
    at: 2026-12-25T22:47:06.678Z
sources:
  - id: openwiki-source-a6481d1dc4b52882ebac7796
    resource: repo://app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt
generated: { by: "pi", at: "2026-12-25T22:47:06.678Z" }
---

# Notification bridge (phase 1 platform)

The `notification` platform needs no credentials: it piggybacks on the messaging
notifications the phone already shows. Three pieces collaborate in
[plugins/notification/NotificationBus.kt](../../app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt):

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
([NotificationBus.kt#L55-L57](../../app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L55-L57));
everything else is logged once and ignored.

## Capture pipeline (`onPosted`)

`NotificationBusService.onNotificationPosted` → `NotificationBus.onPosted(sbn)`
runs per system notification
([NotificationBus.kt#L168-L216](../../app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L168-L216)):

1. **Extract** messages: prefer `MessagingStyle` (per-message sender/text/time,
   last 20 kept); fall back to `InboxStyle` text lines (bundled summaries, e.g.
   Telegram groups), then to single big/text extras with `postTime` as timestamp
   ([NotificationBus.kt#L249-L277](../../app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L249-L277)).
2. **Derive the convKey**: per-package namespaced — `"$pkg/" + (shortcutId,
   else title, else first sender, else notification id)` — so the same
   shortcutId/title in two apps can never share one key. PendingIntents are
   cached under this key:
   the reply action (`remoteInputs` non-empty) and the `contentIntent`.
   Replace-on-better only — an *actionless* repost (WhatsApp reactions/read
   receipts, Signal "mark as read") must not evict a still-valid reply action;
   genuinely dead actions are evicted on send failure instead
   ([NotificationBus.kt#L187-L196](../../app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L187-L196)).
3. **Per-notification dedup**: the `seen[convKey]` set keeps the extracted
   style-history; `retainAll(current) + add(new)` yields only never-seen messages
   as the routed delta, so listener reconnects re-posting style history don't
   duplicate ([NotificationBus.kt#L198-L209](../../app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L198-L209)).
4. **Self-echo suppression**: WhatsApp re-posts the conversation notification
   with one's own RemoteInput reply appended. Named senders are authoritative —
   the style's own user name identifies echoes, any other name is a real contact;
   senderless messages are echoes only if the text matches MOP's own send within
   a 120 s window (tracked by `markSent` on every plugin send; markSent also
   prunes entries older than the window, so the map stays bounded)
   ([NotificationBus.kt#L109-L127](../../app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L109-L127)).
   A notification that is *only* echoes is cancelled from the shade.
5. **Emit** a `Routed(pkg, convKey, title, newMessages, isCall)` delta.

**Calls**: `CATEGORY_CALL` notifications never create a conversation; the plugin
routes them into an existing conversation of the same title AND source package,
prefixing text with a phone emoji, or drops them
([NotificationBus.kt#L378-L388](../../app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L378-L388)).

**Cold-start queue**: `SharedFlow(replay=0)` holds nothing for late subscribers,
and the listener can capture notifications before the plugin's collector
attaches. `collectInto` queues up to 128 emitted `Routed`s until attach, then
drains them first ([NotificationBus.kt#L64-L98](../../app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L64-L98)).

## convKey → conversation merging

One chat can surface under *different* convKeys (individual posts vs bundled
summaries). The plugin merges by **(display title, source package)**: the first
routed key fashions the conversation id `"notification:<convKey>"`; later keys of
the same app+title bind into that conversation via `bindConvKey`, so replies and
open-in-app try every key's cached action
([NotificationBus.kt#L378-L384](../../app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L378-L384),
[NotificationBus.kt#L130-L159](../../app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L130-L159)).
Because convKeys are namespaced per package (capture pipeline step 2), WhatsApp
and Telegram chats sharing one title stay separate (fix 2026-12-25,
regression-tested in `CaptureAndDedupE2E`); accepted cost: two same-titled chats
WITHIN one app still merge.

## Repost guard (dedup identity)

Beyond the bus-level `seen` sets, the plugin keeps the last routed *unmarked*
message per conversation as a `(text, timestamp)` pair
([NotificationBus.kt#L325-L329](../../app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L325-L329)).
A routed message is a duplicate of that last message only when its text matches
**and** its timestamp is within `REPOST_GRACE_MS` (5 s) of it
([NotificationBus.kt#L385-L393](../../app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L385-L393),
[NotificationBus.kt#L418-L428](../../app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L418-L428)).
This catches cross-convKey copies and drifted-timestamp re-emits; a genuine
re-send of identical text later than the grace window lands normally (fix
2026-12-25: the guard previously keyed on text alone and silently dropped real
repeated messages; regression-tested in `CaptureAndDedupE2E`).

## Sending

`NotificationBusPlugin.sendMessage` replays the cached reply `PendingIntent`s:
it fetches all actions bound to the conversation, tries them newest-convKey
first, fills every `RemoteInput` result key with the text, marks the text
as just-sent (echo tracking), and evicts + skips actions whose send fails
(e.g. PendingIntent cancelled by the source app). If nothing is cached or
everything fails, it throws `IOException` with a "open it in the source app"
hint ([NotificationBus.kt#L341-L367](../../app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L341-L367)).
`Messenger` then records the outgoing message locally (see
<!-- openwiki: broken internal link [architecture/core.md] file "architecture/core.md" does not exist. Fix the href or restore the target, then delete this comment. -->
[Core architecture](architecture/core.md)).

## Open in app

`NotificationBus.openInApp` fades layered: (1) send the cached `contentIntent`
of any convKey bound to the conversation — opens the *exact chat*; (2) fall back
to the source app's launcher intent (front page); (3) return a failure reason
for a toast; every step logs under tag `NotificationBridge`
([NotificationBus.kt#L219-L245](../../app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L219-L245)).
The `<queries>` manifest block exists so step 2 can see the target packages at
<!-- openwiki: broken internal link [background-services.md] file "background-services.md" does not exist. Fix the href or restore the target, then delete this comment. -->
all (see [Background services](background-services.md)).

## Reduce clutter

Setting `hideSourceNotifications` (Settings screen → `SecureStore` → read live
into `NotificationBus.cancelWhenCaptured`) cancels the source app's notification
as soon as MOP captured it (routed *or* deduped, since PendingIntents are cached
before any cancel). Calls and un-extractable notifications are never cancelled
([NotificationBus.kt#L60-L65](../../app/src/main/java/dev/pausa/mop/plugins/notification/NotificationBus.kt#L60-L65)).

## Known limits (phase 1, per README)

No history/contacts beyond notification content, no chat initiation from MOP,
capture only while source apps may notify, and title-based merging can
over-merge same-titled chats.
