package dev.pausa.mop.plugins.notification

import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Parcelable
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.graphics.drawable.toBitmap
import dev.pausa.mop.core.Conversation
import dev.pausa.mop.core.ConversationId
import dev.pausa.mop.core.Message
import dev.pausa.mop.core.MessageDirection
import dev.pausa.mop.core.MessageId
import dev.pausa.mop.core.PlatformId
import dev.pausa.mop.core.PlatformPlugin
import dev.pausa.mop.core.localId
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One message extracted from a source app's notification. */
data class StyleMsg(
    val sender: String?,
    val text: String,
    val timestamp: Long,
    /** Image attachment of the post: [Uri] or [Bitmap] (photo messages). Carried raw to
     *  the plugin, which snapshots it to app storage before emitting the [Message]. */
    val attachment: Any? = null,
)

/** A routed notification: only the messages that were not seen before (dedup deltas). */
data class Routed(
    val pkg: String,
    val convKey: String,
    val title: String,
    val newMessages: List<StyleMsg>,
    /** styleMessages extraction branch that produced these (debug sheet: dup/ghost triage). */
    val via: String,
    /** Call notification (CATEGORY_CALL): never creates a conversation, only
     *  reports into the existing chat of the same title. */
    val isCall: Boolean = false,
    /** Contact/group picture the source app shared (bitmap extract); null = unsupported. */
    val avatar: Bitmap? = null,
)

/**
 * In-process bridge between [NotificationBusService] and [NotificationBusPlugin]:
 * the listener extracts/dedups and caches reply & open PendingIntents; the plugin
 * converts deltas into [Message]s and implements reply-via-RemoteInput.
 */
object NotificationBus {
    val SUPPORTED_PACKAGES =
        setOf("com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "org.thoughtcrime.securesms")

    internal val routed = MutableSharedFlow<Routed>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** "Reduce clutter" setting: cancel the source app's notification once MOP captured
     *  it (routed or deduped). Persisted via SecureStore, set from Settings; calls and
     *  un-extractable notifications are never cancelled. doc: PendingIntents are still
     *  cached before the cancel, so replies keep working after a capture. */
    @Volatile internal var cancelWhenCaptured = false

    // Cold-start race: the listener (re)captures notifications before a plugin has
    // attach()ed a collector, and SharedFlow(replay=0) holds nothing for late
    // subscribers. Queue emissions until attach, then drain inline.
    private val pending = ArrayDeque<Routed>()
    private val pendingLock = Any()
    @Volatile private var attached = false

    private const val MAX_PENDING = 128

    /** Attach the single plugin collector; drains queued emissions first. */
    suspend fun collectInto(block: suspend (Routed) -> Unit) {
        val backlog: List<Routed>
        synchronized(pendingLock) {
            backlog = ArrayList(pending)
            pending.clear()
            attached = true
        }
        backlog.forEach { block(it) }
        routed.collect { block(it) }
    }

    private fun emit(r: Routed) {
        if (attached) {
            routed.tryEmit(r)
            return
        }
        synchronized(pendingLock) {
            if (!attached) {
                if (pending.size >= MAX_PENDING) pending.removeFirst()
                pending.addLast(r)
            } else routed.tryEmit(r)
        }
    }

    // PendingIntents live in the system server: reusable across our restarts,
    // but may go stale after source app updates/reboots (hence the fallbacks).
    private val replyActions = ConcurrentHashMap<String, Notification.Action>()
    private val contentIntents = ConcurrentHashMap<String, PendingIntent>()
    /** Per-convKey dedup: (sender, text) → last REAL message ts of the pair
     *  (0 = seen only as a post-timed summary copy). Replaced a Set<StyleMsg> that
     *  retained only the current post's content: alternating WhatsApp shapes —
     *  individual style post (stable real ts) vs summary copy ("Sender: text",
     *  ts = postTime, drifting every repost) — each erased the other's entries, so
     *  every repost re-routed the whole chat history. Pairs are shape-independent:
     *  summary lines parse to their style sibling's (sender, text) pair. */
    private val seen = ConcurrentHashMap<String, LinkedHashMap<DedupKey, Long>>()
    private val loggedUnsupported = ConcurrentHashMap.newKeySet<String>()

    // WhatsApp (only) re-posts the conversation notification with the just-sent
    // RemoteInput text appended (a "self-echo", even for native shade replies).
    // Texts MOP itself sent recently → used to recognise+suppress those echoes.
    private val sentByMe = ConcurrentHashMap<String, Long>()

    /** Called when MOP itself sends a reply via RemoteInput. */
    fun markSent(text: String) {
        val now = System.currentTimeMillis()
        // Sweep dead entries so the map can't grow without bound; lookups only
        // match within ECHO_WINDOW_MS, so pruning older ones changes nothing.
        sentByMe.entries.removeIf { now - it.value > ECHO_WINDOW_MS }
        sentByMe[text] = now
    }

    private fun isOwnEcho(msg: StyleMsg, styleUser: String?): Boolean {
        // Named senders are authoritative: the style user name ("You"/own profile) is us,
        // any other name is a real contact even if the text matches a recent own send.
        if (styleUser != null && msg.sender == styleUser) return true
        if (!msg.sender.isNullOrBlank()) return false
        // Unnamed (WhatsApp echo reposts leave the sender null): match by recent own send.
        val sentAt = sentByMe[msg.text] ?: return false
        return System.currentTimeMillis() - sentAt <= ECHO_WINDOW_MS
    }

    const val ECHO_WINDOW_MS = 120_000L

    /** Messages from one chat can arrive under different convKeys (individual post vs
     *  bundled summary) but merge into one convId; reply sends try every key's cached
     *  action, newest convKey first. */
    private val keysByConvId = ConcurrentHashMap<String, MutableSet<String>>()

    internal fun bindConvKey(convId: String, convKey: String) {
        keysByConvId.getOrPut(convId) { ConcurrentHashMap.newKeySet() }.add(convKey)
    }

    /** All cached reply actions of a conversation (across its convKeys). [convId] is the
     *  FULL conversation id ("notification:<key>"): binds are stored under full ids, while
     *  the local part covers cold caches that have not routed anything since (re)start. */
    fun replyActions(convId: String): List<Notification.Action> {
        val keys = LinkedHashSet<String>().apply {
            add(convId.localId())
            keysByConvId[convId]?.let { addAll(it) }
        }
        return keys.mapNotNull { replyActions[it] }.also {
            if (it.isEmpty()) Log.w(TAG, "replyActions: none cached for conv=$convId keys=$keys cachedKeys=${replyActions.keys}")
        }
    }

    /** Conv surface of a conversation: local part + all keys bound to its full id. */
    private fun convKeys(convId: String): Collection<String> {
        val keys = LinkedHashSet<String>().apply {
            add(convId.localId())
            keysByConvId[convId]?.let { addAll(it) }
        }
        return keys
    }

    /** Drop an action that failed to send (PendingIntent cancelled by the source app). */
    fun evictReplyAction(action: Notification.Action) {
        replyActions.values.remove(action)
    }

    /** Debug facts of a conversation, surfaced in the in-chat debug sheet (memory only). */
    data class BusDebug(
        val bootedAtMs: Long,
        /** All convKeys merged into this conversation — new key of an existing chat is
         *  the single→inbox duplication suspect. */
        val boundKeys: List<String>,
        /** seen-set size per bound convKey: a re-scan turning "fresh" happened here. */
        val seenCounts: Map<String, Int>,
        val sentByMeCount: Int,
    )

    /** Process-relative context for the debug sheet (meta captured before this is stale). */
    val bootedAtMs: Long = System.currentTimeMillis()

    fun debug(convId: String): BusDebug {
        val keys = convKeys(convId).toList()
        return BusDebug(bootedAtMs, keys, keys.associateWith { seen[it]?.size ?: 0 }, sentByMe.size)
    }

    /** Listener-side extraction + dedup + action caching, invoked per posted notification.
     *  [context] is the listener's (null in the JVM harness) — picture decoding needs it.
     *  Returns true when the notification carries only own-echo content and should
     *  be cancelled from the shade (WhatsApp self-echo after RemoteInput replies). */
    internal fun onPosted(context: Context?, sbn: StatusBarNotification): Boolean {
        val pkg = sbn.packageName
        if (pkg !in SUPPORTED_PACKAGES) {
            if (loggedUnsupported.add(pkg)) Log.d(TAG, "unsupported pkg=$pkg (not intercepted)")
            return false
        }
        val n = sbn.notification
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)
        val title = style?.conversationTitle?.toString()
            ?: n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val (via, all) = styleMessages(style, sbn)
        val firstSender = all.firstNotNullOfOrNull { it.sender }?.takeIf { it.isNotBlank() }
        // Namespace keys per package: the same shortcutId/title in two apps must stay
        // two chats (same-name reports come out of the SAME key before this point).
        val baseKey = sbn.notification.shortcutId
            ?: title.ifBlank { firstSender ?: sbn.id.toString() }
        val convKey = "$pkg/$baseKey"

        // Null-safe: Signal posts actions without RemoteInputs (e.g. "mark as read").
        // Replace-on-better only: an actionless repost must NOT evict the previous action —
        // a PendingIntent outlives its notification, and WhatsApp (unlike Telegram/Signal)
        // re-posts actionless updates under the same convKey (reactions, read-state).
        // Genuinely dead actions are evicted at send time (PendingIntent send failure).
        val replyCandidate = n.actions?.firstOrNull { it.remoteInputs?.isNotEmpty() == true }
        if (replyCandidate != null) replyActions[convKey] = replyCandidate
        n.contentIntent?.let { contentIntents[convKey] = it }

        if (all.isEmpty()) {
            Log.w(TAG, "no messages extracted pkg=$pkg conv=$convKey extras=${n.extras.keySet().joinToString()}")
            return false
        }
        val fresh = all.filter { recordSeen(convKey, it, sbn.postTime) }
        val isCall = sbn.notification.category == Notification.CATEGORY_CALL
        if (fresh.isEmpty()) {
            Log.d(TAG, "nothing fresh pkg=$pkg conv=$convKey")
            return cancelWhenCaptured && !isCall
        }
        // Drop self-echoes (sent-by-me) so they don't land as incoming duplicates.
        val styleUser = style?.user?.name?.toString()
        Log.i(TAG, "post pkg=$pkg conv=$convKey title='$title' msgs=${all.size} actions=${n.actions?.size} call=$isCall")
        val real = fresh.filterNot { isOwnEcho(it, styleUser) }
        if (real.isEmpty()) {
            Log.d(TAG, "self-echo suppressed pkg=$pkg conv=$convKey (${fresh.size} msgs)")
            return true
        }
        emit(Routed(pkg, convKey, title, real, via, isCall, avatarOf(context, sbn)))
        return cancelWhenCaptured && !isCall
    }

    /** Conversation picture, where the app shares one: largeIcon extra (Bitmap or
     *  framework Icon) first, else the newest style message's sender Person icon —
     *  what the shade paints top-left (Telegram posts pictures there, WhatsApp 1:1s).
     *  Read from the FRAMEWORK android.messages array directly: the compat extractor
     *  re-wraps persons and loses nested bitmaps. Other shapes/absent → null = letter.
     *  Deduped re-posts carry no avatar ride at all: picture-less chats only update
     *  once a NEW message routes (no churn from re-posts). */
    @Suppress("DEPRECATION") // getParcelable getters are the stable platform API
    private fun avatarOf(context: Context?, sbn: StatusBarNotification): Bitmap? {
        val li = sbn.notification.extras.getParcelable<Parcelable>(Notification.EXTRA_LARGE_ICON)
        val bmp = li?.let { decodeIcon(context, it) }
            ?: senderIconOf(sbn)?.let { decodeIcon(context, it) }
        Log.d(TAG, "avatar: extra=${li?.javaClass?.simpleName ?: "<none>"} → ${bmp?.let { "${it.width}x${it.height}px" } ?: "null"} pkg=${sbn.packageName} ctx=${context != null}")
        return bmp
    }

    private fun decodeIcon(context: Context?, icon: Any): Bitmap? = when (icon) {
        is Bitmap -> icon
        is Icon -> runCatching { icon.loadDrawable(context)?.toBitmap() }
            .onFailure { Log.w(TAG, "avatar: icon decode failed", it) }
            .getOrNull()
        else -> null
    }

    /** Newest style message's sender person icon: reads the FRAMEWORK android.messages
     *  array directly (the shade's own source). Two live shapes: framework Message
     *  objects (framework-posted style), Bundle envelope with the framework Person
     *  object under "sender_person" (compat-posted style — real apps). The compat
     *  extractor's person re-wrap loses nested bitmaps — do NOT route through it.
     *  No Person in pre-28 messages → null. */
    @Suppress("DEPRECATION")
    private fun senderIconOf(sbn: StatusBarNotification): Any? {
        val msgs = sbn.notification.extras.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return null
        for (i in msgs.indices.reversed()) {
            val icon = when (val m = msgs[i]) {
                is Notification.MessagingStyle.Message ->
                    if (Build.VERSION.SDK_INT >= 28) m.senderPerson?.icon else null
                is Bundle -> (m.get("sender_person") as? Person)?.icon
                else -> null
            }
            if (icon != null) return icon
        }
        return null
    }

    /** Open the source chat for a conversation; layered fallbacks. Returns null on success,
     *  otherwise a short failure reason also logged under "NotificationBridge". */
    fun openInApp(context: Context, convKey: String, sourcePackage: String?): String? {
        // 1. Exact chat via the cached notification contentIntent (may be stale/cancelled);
        //    try every convKey of the conversation (titles merge conversations). For plain
        //    convKey callers the bound-key lookup just misses and localId is key itself.
        for (key in convKeys(convKey)) contentIntents[key]?.let { intent ->
            runCatching { intent.send(context, 0, null) }
                .onSuccess { return null }
                .onFailure {
                    Log.w(TAG, "contentIntent[$key] send failed", it)
                    contentIntents.remove(key, intent)
                }
        }
        // 2. Source app launcher (front page, not the chat).
        sourcePackage?.let { pkg ->
            val launch = runCatching { context.packageManager.getLaunchIntentForPackage(pkg) }.getOrNull()
            if (launch == null) {
                Log.w(TAG, "no launch intent for $pkg (invisible via package-visibility filtering [<queries>?) or not installed)")
            } else {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(launch) }
                    .onSuccess { return null }
                    .onFailure { Log.w(TAG, "launcher start for $pkg failed", it) }
            }
        }
        return "could not open $sourcePackage (see logcat: NotificationBridge)"
    }

    internal const val TAG = "NotificationBridge"

    @Suppress("DEPRECATION") // getSender()/getParcelable getters are the stable platform API
    /** Returns the extraction branch label ("messaging-style" / "inbox-lines" /
     *  "extras-text", also recorded per message for the debug sheet) with the messages. */
    private fun styleMessages(style: NotificationCompat.MessagingStyle?, sbn: StatusBarNotification): Pair<String, List<StyleMsg>> {
        val post = sbn.postTime
        // Preferred: MessagingStyle (individual notifications, WhatsApp/Signal/Telegram chats).
        val fromStyle = style?.messages
            ?.map { m ->
                StyleMsg(
                    sender = m.person?.name?.toString() ?: m.sender?.toString(),
                    text = m.text?.toString().orEmpty(),
                    timestamp = m.timestamp.takeIf { it > 0 } ?: post,
                    attachment = m.dataUri, // photo messages (Telegram) ride per-message
                )
            }
            ?.filter { it.text.isNotEmpty() }
            .orEmpty()
        if (fromStyle.isNotEmpty()) return "messaging-style" to withPicture(sbn, fromStyle.takeLast(MAX_STYLE_HISTORY))

        // Bundled summaries (e.g. Telegram group/multi-group posts) use InboxStyle lines.
        val lines = sbn.notification.extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.filterNotNull()
            ?.map { it.toString() }
            ?.filter { it.isNotBlank() }
            .orEmpty()
        if (lines.isNotEmpty()) return "inbox-lines" to withPicture(sbn, lines.takeLast(MAX_STYLE_HISTORY).map { StyleMsg(null, it, post) })

        // Last resort: single big/text content.
        val text = extrasText(sbn) ?: return "extras-text" to emptyList()
        return "extras-text" to withPicture(sbn, listOf(StyleMsg(null, text, post)))
    }

    /** The shade renders the big picture for the notification's newest message; attach
     *  it there (messaging-style already carries per-message dataUri — only fill gaps). */
    private fun withPicture(sbn: StatusBarNotification, msgs: List<StyleMsg>): List<StyleMsg> {
        val pic = sbn.notification.extras.getParcelable<Parcelable>(Notification.EXTRA_PICTURE) // Bitmap or Uri
            ?.takeIf { it is Bitmap || it is Uri }
        if (pic == null || msgs.isEmpty()) return msgs
        val last = msgs.last()
        return if (last.attachment == null) msgs.dropLast(1) + last.copy(attachment = pic) else msgs
    }

    private fun extrasText(sbn: StatusBarNotification): String? =
        sbn.notification.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
            ?: sbn.notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()

    /** One message: false (deduped) when it was seen and, for entries with a
     *  real send ts, not newer than [RESEND_WINDOW_MS] past the stored ts
     *  (genuine same-text re-sends must pass). Summary copies have no real time
     *  (message ts == sbn.postTime): they only dedup and never extend the stored ts,
     *  so their real style sibling always stays fresh. Cap guards memory. */
    private fun recordSeen(convKey: String, m: StyleMsg, postTime: Long): Boolean {
        val realTs = m.timestamp.takeIf { it != postTime } ?: 0L
        if (m.sender.isNullOrBlank()) splitSender(m.text).let { (s, t) ->
            // Prefixed summaries dedup on their parsed (sender, text) pair (below).
            // UNPREFIXED copies (WhatsApp re-posts a just-routed style message as plain
            // extras text, sender null, ts = postTime, often >5s later) carry no author
            // info, so they key on TEXT alone: any same-text entry in the map is a copy
            // of it. A copy always has realTs == 0, so text-matching cannot make a named
            // sibling fresh — it only ever swallows more copies. shortcut: copy-before-
            // style ordering and cross-convKey copies still duplicate; revisit only if
            // dups resurface in another shape (ISSUES.org "duplication").
            if (s != null) return recordPair(convKey, DedupKey(s, t), realTs)
            val map = seenFor(convKey)
            return synchronized(map) {
                val hit = map.keys.any { it.text == m.text }
                if (!hit) {
                    map[DedupKey(null, m.text)] = realTs
                    if (map.size > MAX_SEEN) map.remove(map.keys.first())
                }
                !hit
            }
        }
        return recordPair(convKey, DedupKey(m.sender, m.text), realTs)
    }

    private fun recordPair(convKey: String, key: DedupKey, realTs: Long): Boolean {
        val map = seenFor(convKey)
        return synchronized(map) {
            val stored = map[key]
            val fresh = stored == null || (realTs > 0 && realTs > stored + RESEND_WINDOW_MS)
            when {
                stored == null -> {
                    map[key] = realTs
                    if (map.size > MAX_SEEN) map.remove(map.keys.first())
                }
                realTs > stored -> map[key] = realTs
            }
            fresh
        }
    }

    /** "Sender: text" summary lines parse to (sender, rest) so they dedup against
     *  the style sibling of the same message; anything else stays (null, text). */
    private fun splitSender(text: String): Pair<String?, String> =
        SENDER_LINE.matchEntire(text)?.let { it.groupValues[1] to it.groupValues[2] } ?: (null to text)

    private val SENDER_LINE = Regex("(?s)^([^:\\n]{1,50}): (.+)$")

    private data class DedupKey(val sender: String?, val text: String)

    private fun seenFor(convKey: String): LinkedHashMap<DedupKey, Long> =
        seen.computeIfAbsent(convKey) { LinkedHashMap() }

    /** Genuine re-send grace: an identical (sender, text) newer than this past the
     *  pair's last real ts counts as new; reposts carry the original ts → deduped. */
    private const val RESEND_WINDOW_MS = 5_000L

    private const val MAX_SEEN = 64

    private const val MAX_STYLE_HISTORY = 20
}

/**
 * Drain of the system [NotificationListenerService]. Requires the special access to be
 * granted from system settings (offered by the Settings screen). Routes messaging
 * notifications from [NotificationBus.SUPPORTED_PACKAGES] in as one fake platform.
 */
class NotificationBusService : NotificationListenerService() {
    override fun onListenerConnected() {
        // Re-capture reply/open PendingIntents from currently active notifications;
        // our in-memory caches start empty after (re)bind / process restart.
        activeNotifications.forEach { sbn -> runCatching { NotificationBus.onPosted(busContext(), sbn) } }
    }

    /** null-safe app context: JVM tests fire the entry point without attach(). */
    private fun busContext(): Context? = runCatching { applicationContext }.getOrNull()

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val cancelEchoOnly = runCatching { NotificationBus.onPosted(busContext(), sbn) }
            .onFailure { Log.w(TAG, "extraction failed", it) }
            .getOrDefault(false)
        if (cancelEchoOnly) runCatching { cancelNotification(sbn.key) }
    }

    private companion object {
        const val TAG = "NotificationBus"
    }
}

/**
 * A [PlatformPlugin] backed entirely by other apps' notifications: conversations
 * appear when messages arrive and replies are performed via the notification
 * RemoteInput action of the source app (see [NotificationBusService]).
 */
class NotificationBusPlugin(private val context: Context) : PlatformPlugin {
    override val id: PlatformId = ID
    override val displayName: String = "Notification bridge"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val flow = MutableSharedFlow<Message>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val incoming: Flow<Message> = flow

    private val conversations = MutableStateFlow<List<Conversation>>(emptyList())
    private var collectJob: Job? = null

    /** Per-message capture metadata for the debug sheet (memory only, newest last, capped):
    *  which convKey it arrived under, how text was extracted, raw style sender (null ⇒
    *  title merges as "You" — the WhatsApp ghost-chat suspect). */
    private data class MsgMeta(val text: String, val timestamp: Long, val sender: String?, val via: String, val convKey: String)

    private val msgMeta = ConcurrentHashMap<String, ArrayDeque<MsgMeta>>()

    private fun rememberMeta(convId: String, m: MsgMeta) {
        msgMeta.compute(convId) { _, q ->
            (q ?: ArrayDeque()).apply { addLast(m); while (size > 50) removeFirst() }
        }
    }

    /** Last routed (unmarked) message (text, timestamp) per conversation: guards against
     * re-posts/re-emits of the LAST message (cross-convKey copies, drifted timestamps).
     * A genuine re-send of the same text arrives with a NEWER timestamp; anything
     * timestamped within REPOST_GRACE_MS of the last routed message is a repost. */
    private val lastRouted = ConcurrentHashMap<String, Pair<String, Long>>()

    override suspend fun start() {
        if (collectJob != null) return
        collectJob = scope.launch { NotificationBus.collectInto { route(it) } }
    }

    override suspend fun stop() {
        collectJob?.cancel()
        collectJob = null
    }

    override suspend fun sendMessage(conversationId: ConversationId, text: String): MessageId {
        val candidates = NotificationBus.replyActions(conversationId)
        if (candidates.isEmpty()) {
            Log.w(NotificationBus.TAG, "reply send: no cached action conv=$conversationId")
            throw IOException("No reply action cached for this conversation; open it in the source app and reply from there.")
        }
        // Try newest convKey first; a failed send (PendingIntent cancelled by the source
        // app) evicts that action, so later notifications repopulate the cache.
        val failures = mutableListOf<Exception>()
        for (action in candidates.asReversed()) {
            val inputs = action.remoteInputs ?: continue
            val results = Bundle().apply { inputs.forEach { putCharSequence(it.resultKey, text) } }
            val fillIn = Intent()
            android.app.RemoteInput.addResultsToIntent(inputs, fillIn, results)
            NotificationBus.markSent(text)
            try {
                action.actionIntent.send(context, 0, fillIn)
                Log.i(NotificationBus.TAG, "reply send: delivered via cached action conv=$conversationId")
                return genId()
            } catch (e: Exception) {
                Log.w(NotificationBus.TAG, "reply send failed (action evicted) conv=$conversationId", e)
                failures += e
                NotificationBus.evictReplyAction(action)
            }
        }
        throw IOException("could not deliver reply: ${failures.firstOrNull()}", failures.firstOrNull())
    }

    override suspend fun listConversations(): List<Conversation> = conversations.value

    private suspend fun route(r: Routed) {
        // The same chat can arrive under different convKeys (individual notification vs
        // bundled summary). Merge by (title, source package) so WhatsApp "Alice" and
        // Telegram "Alice" stay SEPARATE chats; same-name chats within ONE app still
        // merge (accepted for phase 1).
        val displayTitle = r.title.ifBlank { r.convKey }
        val existing = conversations.value.firstOrNull { it.title == displayTitle && it.sourcePackage == r.pkg }
        // Call notifications must never carve out a new (unusable) conversation:
        // only report into an existing chat of the same app+title, else drop.
        if (r.isCall && existing == null) {
            Log.d("NotificationBus", "call dropped (no chat '$displayTitle' from ${r.pkg})")
            return
        }
        val convId = existing?.id ?: "$id:${r.convKey}"
        NotificationBus.bindConvKey(convId, r.convKey)
        // Avatar: snapshot this batch's picture (stable per-conversation name, overwritten
        // on updates); a picture-less batch keeps the previous one. Write failures keep
        // the old avatar too — the letter fallback only ever shows for never-imaged chats.
        val avatarPath = r.avatar?.let { path ->
            avatarFile(convId, path).also {
                Log.d(NotificationBus.TAG, "avatar: route conv=$convId → path=${it ?: "<write failed>"}")
            }
        } ?: existing?.avatarPath
        val lastSeen = lastRouted[convId]
        val fresh = r.newMessages.filter { m ->
            !(lastSeen != null && m.text == lastSeen.first && m.timestamp <= lastSeen.second + REPOST_GRACE_MS)
        }
        if (fresh.isEmpty()) return
        val marked = fresh.map { m -> if (r.isCall) m.copy(text = "\uD83D\uDCDE ${m.text}") else m }
        // Track the UNMARKED last routed message (call re-posts keep deduping).
        lastRouted[convId] = fresh.last().let { it.text to it.timestamp }
        conversations.update { list ->
            (list.filterNot { it.id == convId } + Conversation(
                id = convId,
                platformId = id,
                title = displayTitle,
                lastMessage = marked.last().text,
                lastTimestamp = marked.last().timestamp,
                sourcePackage = r.pkg,
                avatarPath = avatarPath,
            )).sortedByDescending { it.lastTimestamp ?: 0L }
        }
        marked.forEachIndexed { i, m ->
            val s = fresh[i]
            rememberMeta(convId, MsgMeta(m.text, s.timestamp, s.sender, r.via, r.convKey))
            flow.emit(
                Message(
                    id = genId(),
                    conversationId = convId,
                    platformId = id,
                    text = m.text,
                    direction = MessageDirection.INCOMING,
                    timestamp = s.timestamp,
                    attachment = attachmentPath(s.attachment),
                ),
            )
        }
    }

    /** Snapshot a raw notification attachment ([Uri] or [Bitmap]) into filesDir: the
     *  source app's content:// uri loses read permission when the shade clears, and
     *  chats.json must survive restarts. On failure (or unknown type) fall back to the
     *  original as a string; the bubble just renders nothing for unresolvable models.
     *  shortcut: attachments have no disk GC — bounded only by the 500-msg/chat cap;
     *  sweep the dir when storage ever becomes an issue (ISSUES.org "file attachments"). */
    private suspend fun attachmentPath(att: Any?): String? {
        if (att == null) return null
        val snap: File? = withContext(Dispatchers.IO) {
            runCatching {
                val dir = File(context.filesDir, ATTACHMENT_DIR).apply { mkdirs() }
                when (att) {
                    is Uri -> {
                        val f = File(dir, "att-${UUID.randomUUID()}")
                        val copied = context.contentResolver.openInputStream(att)?.use { ins ->
                            f.outputStream().use { ins.copyTo(it) }
                        } != null
                        if (copied) f else f.delete().let { null }
                    }
                    is Bitmap -> File(dir, "att-${UUID.randomUUID()}.jpg").apply {
                        outputStream().use { att.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                    }
                    else -> null
                }
            }.getOrNull()
        }
        return snap?.absolutePath ?: att.toString()
    }

    /** Conversation avatar: stable per-conversation file (filesDir/avatars), overwritten
     *  when the app reposts an updated picture; scaled small (list shows ~40dp) + JPEG-85.
     *  On failure null → the UI falls back to the initial letter. */
    private suspend fun avatarFile(convId: String, bmp: Bitmap): String? = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.filesDir, AVATAR_DIR).apply { mkdirs() }
            val s = 120f / maxOf(bmp.width, bmp.height)
            val scaled = if (s < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * s).toInt(), (bmp.height * s).toInt(), true) else bmp
            File(dir, "${convId.replace(Regex("[^A-Za-z0-9._-]"), "_")}.jpg").apply {
                outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            }.absolutePath
        }.getOrNull()
    }

    /** Plain-text debug snapshot for the in-chat sheet (bug reports straight from the
    *  phone; duplication = two bound keys / ghost "You" chat = sender=<null> lines). */
    fun debug(convId: String): String {
        val b = NotificationBus.debug(convId)
        val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
        fun ts(ms: Long) = fmt.format(Date(ms))
        return buildString {
            appendLine("now=${ts(System.currentTimeMillis())} processStart=${ts(b.bootedAtMs)}")
            appendLine("conv=$convId")
            appendLine("bound convKeys (seen-count):")
            if (b.boundKeys.isEmpty()) appendLine("  (none bound this session)")
            b.seenCounts.forEach { (key, n) -> appendLine("  $key seen=$n") }
            val lr = lastRouted[convId]
            appendLine("lastRouted: " + (lr?.let { "\"${it.first.take(60)}\" @ ${ts(it.second)}" } ?: "-") + " (repost grace ${REPOST_GRACE_MS}ms)")
            appendLine("sentByMe=${b.sentByMeCount} (echo window ${NotificationBus.ECHO_WINDOW_MS}ms)")
            appendLine("routed since process start (sender=<null> merges under the title as You):")
            msgMeta[convId]?.forEach { m ->
                appendLine("  via=${m.via} key=${m.convKey} sender=${m.sender ?: "<null>"} ts=${ts(m.timestamp)} \"${m.text.take(60)}\"")
            }
        }
    }

    private fun genId(): MessageId = "$id-${UUID.randomUUID()}"

    companion object {
        const val ID = "notification"

        private const val ATTACHMENT_DIR = "attachments"

        private const val AVATAR_DIR = "avatars"

        /** Reposts carrying timestamps up to this much after the last routed message are
         * duplicates of it (cross-convKey copies, drifted re-emits); genuine re-sends of
         * the same text later than this land normally. */
        private const val REPOST_GRACE_MS = 5_000L
    }
}
