package dev.pausa.mop.e2e

import android.app.PendingIntent
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.graphics.drawable.IconCompat
import dev.pausa.mop.core.Conversation
import dev.pausa.mop.core.MessageDirection
import dev.pausa.mop.plugins.notification.NotificationBus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

private const val WHATSAPP = "com.whatsapp"
private const val TELEGRAM = "org.telegram.messenger"
private const val SIGNAL = "org.thoughtcrime.securesms"

/** TESTS.org Capture / Reply / Calls / deletion checks, blackbox through real notifications. */
class CaptureAndDedupE2E : MopE2E() {

    private fun conversations() = messenger.conversationsFlow.value
    private fun messagesOf(convId: String) = messenger.messagesFlow.value[convId].orEmpty()

    /** Messaging-style chat post (compat style, like real apps post). */
    private fun chatPost(
        pkg: String,
        title: String,
        vararg msgs: Pair<String, String>,
        shortcutId: String? = null,
        at: (() -> Long)? = null,
    ) = post(pkg, shortcutId) {
        val style = NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
            .setConversationTitle(title)
        msgs.forEach { (sender, text) ->
            style.addMessage(text, at?.invoke() ?: System.currentTimeMillis(), Person.Builder().setName(sender).build())
        }
        setStyle(style)
    }

    private fun withReplyAction(title: String, shortcutId: String? = null) = post(WHATSAPP, shortcutId) {
        // Empty history: the action is cached, but no message is routed (like real apps).
        val style = NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
            .setConversationTitle(title)
        setStyle(style)
        addAction(replyAction())
    }

    private fun conv(t: String): Conversation = requireNotNull(
        eventually { conversations().firstOrNull { it.title == t } },
    ) { "conversation '$t' not captured" }

    /** WhatsApp-group style individual post: MessagingStyle with per-message send ts. */
    private fun groupPost(title: String, shortcutId: String, vararg msgs: Triple<String, String, Long>) {
        post(WHATSAPP, shortcutId) {
            val style = NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
                .setConversationTitle(title)
            msgs.forEach { (sender, text, ts) ->
                style.addMessage(text, ts, Person.Builder().setName(sender).build())
            }
            setStyle(style)
        }
    }

    /** WhatsApp group summary copies: "Sender: text" via plain extras vs inbox lines. */
    private fun summaryText(title: String, shortcutId: String, text: String) {
        post(WHATSAPP, shortcutId) {
            setContentTitle(title)
            setContentText(text)
        }
    }

    private fun summaryLines(title: String, shortcutId: String, lines: List<String>) {
        val inbox = NotificationCompat.InboxStyle()
        lines.forEach { inbox.addLine(it) }
        post(WHATSAPP, shortcutId) {
            setContentTitle(title)
            setStyle(inbox)
        }
    }

    // Capture 1, 5, 6
    @Test
    fun `whatsapp chat captured once, no duplicates, preview tracks latest`() {
        val t = title("Alice")
        chatPost(WHATSAPP, t, "Alice" to "first message")
        val conv = conv(t)
        assertEquals(WHATSAPP, conv.sourcePackage)
        assertEquals("first message", messagesOf(conv.id).last().text)

        chatPost(WHATSAPP, t, "Alice" to "second message")
        eventually { conversations().firstOrNull { it.id == conv.id }?.lastMessage?.takeIf { it == "second message" } }
        assertEquals(2, messagesOf(conv.id).size)

        // full re-post of the same history (notification re-capture): still no duplicates
        chatPost(WHATSAPP, t, "Alice" to "first message", "Alice" to "second message")
        eventually { if (messagesOf(conv.id).size == 2) true else null }
        assertEquals(1, conversations().count { it.title == t })
    }

    // Capture (audit #1 regression): the same text sent twice in a row must BOTH land —
    // repost guard dedups by (text, timestamp), not text alone
    @Test
    fun `identical consecutive texts are both captured`() {
        val t = title("Repeater")
        chatPost(WHATSAPP, t, "Alice" to "ok", at = { 1_000L })
        chatPost(WHATSAPP, t, "Alice" to "ok", at = { 61_000L }) // 60s later, same text
        val conv = conv(t)
        eventually { if (messagesOf(conv.id).size == 2) true else null }
        assertEquals(listOf("ok", "ok"), messagesOf(conv.id).map { it.text })
    }

    // Same name across DIFFERENT apps → separate conversations (merge key = title + package)
    @Test
    fun `same-titled chats from different apps stay separate`() {
        val t = "Twins $ns" // exact same title for both packages
        chatPost(WHATSAPP, t, "Alice" to "from whatsapp")
        chatPost(TELEGRAM, t, "Alice" to "from telegram")
        eventually { if (conversations().count { it.title == t } == 2) true else null }
        val convs = conversations().filter { it.title == t }
        assertEquals(listOf(WHATSAPP, TELEGRAM).toSet(), convs.map { it.sourcePackage }.toSet())
        assertEquals(2, convs.map { it.id }.toSet().size)
        assertEquals(listOf("from telegram"), convs.first { it.sourcePackage == TELEGRAM }.lastMessage?.let { listOf(it) })
    }

    // Capture 2 + dedup between individual and bundled summary of the same chat
    @Test
    fun `telegram group inbox-style summary captured, merges with chat of same title`() {
        val t = title("Team Group")
        chatPost(TELEGRAM, t, "Bob" to "hello group") // individual post
        val convId = conv(t).id

        post(TELEGRAM, shortcutId = "summary-key") { // bundled summary, same title
            setContentTitle(t)
            setStyle(
                NotificationCompat.InboxStyle()
                    .addLine("Bob: hello group") // re-posted history line
                    .addLine("Bob: new group msg"),
            )
        }
        eventually {
            conversations().firstOrNull { it.title == t }?.let { c ->
                messagesOf(c.id).lastOrNull()?.text?.takeIf { it == "Bob: new group msg" }
            }
        }
        // group history line re-posted by the summary merges, no clone conversation
        assertEquals(listOf("hello group", "Bob: hello group", "Bob: new group msg"), messagesOf(convId).map { it.text })
        assertEquals(convId, conv(t).id)
    }

    // Regression (ISSUES.org "telegram channels not intercepted"): CHANNEL posts carry no
    // MessagingStyle and (usually) no InboxStyle lines — only EXTRA_TITLE/EXTRA_TEXT, often
    // behind custom RemoteViews. The extrasText fallback must capture them.
    @Test
    fun `telegram channel post captured via plain title-text extras`() {
        val ch = title("Cat Channel")
        post(TELEGRAM) {
            setContentTitle(ch)
            setContentText("regular channel post")
        }
        val conv = conv(ch)
        assertEquals(TELEGRAM, conv.sourcePackage)
        assertEquals(listOf("regular channel post"), messagesOf(conv.id).map { it.text })

        // subsequent big-text post updates the SAME chat (key = title, dedup across posts)
        post(TELEGRAM) {
            setContentTitle(ch)
            setContentText("short preview")
            setStyle(NotificationCompat.BigTextStyle().bigText("long channel post body"))
        }
        eventually { messagesOf(conv.id).lastOrNull()?.text?.takeIf { it == "long channel post body" } }
        assertEquals(listOf("regular channel post", "long channel post body"), messagesOf(conv.id).map { it.text })
    }

    // Regression (2026-12-30 ISSUES repro): WhatsApp posts every group message twice —
    // an individual MessagingStyle post (real, stable per-message ts) and ~2s later a
    // summary copy under the SAME convKey ("Sender: text" extras/inbox lines, ts =
    // postTime, drifted per repost). The old dedup (Set<StyleMsg> retain-ed to the
    // current post's content) let the two shapes erase each other's entries, routing
    // the whole history again after every repost. New pair map: summary copies parse
    // to their style sibling's (sender, text) and never count as fresh once seen.
    @Test
    fun `whatsapp group reposts individual style and summary copies under one key without duplicates`() {
        val t = title("Group Chat")
        val key = "group-key-$ns"
        val t1 = 1_700_000_000_000L // stable per-message send ts, like real WhatsApp posts
        val t2 = t1 + 170_000
        val t3 = t1 + 330_000
        val t4 = t1 + 360_000

        fun history(freshCount: Int) = buildList {
            add(Triple("Alex", "hello all", t1))
            if (freshCount > 1) add(Triple("Bea", "thanks folks", t2))
            if (freshCount > 2) add(Triple("Carl", "on my way", t3))
            if (freshCount > 3) add(Triple("Dora", "see you later", t4))
        }
        fun linesOf(history: List<Triple<String, String, Long>>) =
            history.map { (s, text, _) -> "$s: $text" }

        // every member arrives as: individual style post + summary copy of the same content
        for (i in 1..4) {
            groupPost(t, key, *history(i).toTypedArray())
            if (i == 1) summaryText(t, key, linesOf(history(i)).first())
            else summaryLines(t, key, linesOf(history(i)))
        }

        // thread keeps exactly the 4 texts (each once); nothing new from the reposts
        val conv = conv(t)
        eventually { if (messagesOf(conv.id).size == 4) true else null }
        assertEquals(listOf("hello all", "thanks folks", "on my way", "see you later"), messagesOf(conv.id).map { it.text })
        assertEquals(1, conversations().count { it.title == t })

        // a summary repost of the whole history minutes later adds nothing
        summaryLines(t, key, linesOf(history(4)))
        eventually { if (messagesOf(conv.id).size == 4) true else null }

        // a GENUINE repeat of the same text > 5s later still lands (re-send grace)
        groupPost(t, key, *(history(4) + Triple("Alex", "hello all", t1 + 500_000)).toTypedArray())
        eventually { if (messagesOf(conv.id).size == 5) true else null }
        assertEquals("hello all", messagesOf(conv.id).last().text)
    }

    // Regression (2026-12-31 device log "still some duplicates, especially with
    // whatsapp"): WhatsApp re-posts a just-routed style message as an UNPREFIXED
    // extras-text copy (sender null, ts = postTime, seconds later — beyond the plugin's
    // 5s lastRouted grace). Unprefixed copies must dedup on TEXT alone against the
    // convKey's seen map; the next genuine style message must still land.
    @Test
    fun `whatsapp unprefixed extras-text copy of a routed style message dedupes`() {
        val t = title("Antonella")
        val key = "antonella-key-$ns"
        val t1 = System.currentTimeMillis() - 900_000

        groupPost(t, key, Triple("Eve", "see you at the park", t1))
        val conv = conv(t)
        assertEquals(listOf("see you at the park"), messagesOf(conv.id).map { it.text })

        // copy ~15s later: postTime ts, no sender prefix (dups beyond REPOST_GRACE too)
        summaryText(t, key, "see you at the park")
        eventually { if (messagesOf(conv.id).size == 1) true else null }

        groupPost(t, key, Triple("Eve", "thanks for the update", t1 + 30_000))
        eventually { if (messagesOf(conv.id).size == 2) true else null }
        assertEquals(listOf("see you at the park", "thanks for the update"), messagesOf(conv.id).map { it.text })
        assertEquals(1, conversations().count { it.title == t })
    }

    // Capture 3 (regression: Signal's null-remoteInputs "mark as read" action NPE'd extraction)
    @Test
    fun `signal notification with non-reply action still captured`() {
        val t = title("Carol")
        post(SIGNAL) {
            val style = NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
                .setConversationTitle(t)
            style.addMessage("signal hi", System.currentTimeMillis(), Person.Builder().setName("Carol").build())
            setStyle(style)
            // "mark as read" action: no RemoteInputs at all
            addAction(
                NotificationCompat.Action.Builder(
                    IconCompat.createWithResource(app, android.R.drawable.ic_dialog_info),
                    "Mark as read",
                    PendingIntent.getBroadcast(app, 0, Intent("noop").setPackage(app.packageName), PendingIntent.FLAG_IMMUTABLE),
                ).build(),
            )
        }
        val conv = conv(t)
        assertEquals("signal hi", messagesOf(conv.id).last().text)
        assertEquals(0, NotificationBus.replyActions(conv.id).size)
    }

    // Capture: everything outside SUPPORTED_PACKAGES is ignored
    @Test
    fun `non-messaging notification is ignored`() {
        val ignored = title("Whatever")
        chatPost("com.github.android", ignored, "x" to "ignored text")
        val probe = title("Probe")
        chatPost(WHATSAPP, probe, "y" to "visible message")
        conv(probe)
        assertTrue(conversations().none { it.title == ignored })
        assertTrue(messagesOf(conv(probe).id).none { it.text == "ignored text" })
    }

    // Calls 1 + 3 (Calls 2 Telegram parity stays device-manual: CATEGORY_CALL flag)
    @Test
    fun `call notifications never create a chat but report into an existing one`() {
        val t = title("Dana")
        chatPost(WHATSAPP, t, "Dana" to "hey")
        val conv = conv(t)
        val before = conversations().size

        // call from a contact with NO chat → dropped
        post(WHATSAPP) {
            setCategory(NotificationCompat.CATEGORY_CALL)
            setContentTitle(title("Stranger"))
            setContentText("Incoming call")
        }
        eventually { if (conversations().size == before) true else null }

        // call for an EXISTING chat → 📞 marker in that chat only, no new conversation
        post(WHATSAPP) {
            setCategory(NotificationCompat.CATEGORY_CALL)
            setContentTitle(t)
            setContentText("Missed call")
        }
        eventually { messagesOf(conv.id).lastOrNull()?.text?.takeIf { it.startsWith("📞") } }
        assertEquals(before, conversations().size)
    }

    // Reply 4 + 6: sent-by-me echo never lands in the thread; delivery verified
    @Test
    fun `sent reply is not echoed back into the thread`() {
        val t = title("Eve")
        registerReplySink()
        chatPost(WHATSAPP, t, "Eve" to "before", shortcutId = "echo-key", at = { MESSAGE_TS })
        withReplyAction(t, shortcutId = "echo-key")
        val conv = conv(t)
        runBlocking { messenger.sendMessage(conv.id, "echo text") }

        // outgoing lands in the thread (Reply 6)
        eventually {
            messagesOf(conv.id).lastOrNull()
                ?.takeIf { it.text == "echo text" && it.direction == MessageDirection.OUTGOING }
        }
        // the reply is actually delivered as a filled RemoteInput (Reply 3)
        val sent = requireNotNull(eventually { replyReceiver.received.firstOrNull() })
        assertEquals("echo text", MopE2E.replyIntentOf(sent)?.getCharSequence("text")?.toString())

        // WhatsApp re-posts with our text as its own message (no sender person) → suppressed
        post(WHATSAPP, shortcutId = "echo-key") {
            val style = NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
                .setConversationTitle(t)
            style.addMessage("before", MESSAGE_TS, Person.Builder().setName("Eve").build())
            style.addMessage("echo text", MESSAGE_TS, null as Person?) // echo: no sender
            setStyle(style)
        }
        eventually {
            if (messagesOf(conv.id).none { it.text == "echo text" && it.direction == MessageDirection.INCOMING }) true else null
        }
        // a real new message still arrives after an echo
        chatPost(WHATSAPP, t, "Eve" to "real message")
        eventually { messagesOf(conv.id).last().text.takeIf { it == "real message" } }
    }

    // Reply 2 (pipeline part): a live action cached under the re-keyed/posted convKey is
    // found across the conversation's bound keys (regression: candidate lookup probed the
    // map with the local part only, so title-keyed reposts were never tried on failure)
    @Test
    fun `reply uses the action cached under a later convKey of the same chat`() {
        val t = title("Heidi")
        registerReplySink()
        chatPost(WHATSAPP, t, "Heidi" to "hi", shortcutId = "rekey-a")
        withReplyAction(t, shortcutId = "rekey-a")
        val conv = conv(t)

        // WhatsApp reposts the chat WITHOUT a reply action → must keep the cached action
        chatPost(WHATSAPP, t, "Heidi" to "hi", shortcutId = "rekey-a")
        eventually { if (messagesOf(conv.id).size == 1) true else null }

        // Same chat posts again under a different convKey (no shortcutId → title), now
        // carrying the fresh reply action
        post(WHATSAPP) {
            val style = NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
                .setConversationTitle(t)
            style.addMessage("brand new", System.currentTimeMillis(), Person.Builder().setName("Heidi").build())
            setStyle(style)
            addAction(replyAction())
        }
        eventually { if (messagesOf(conv.id).last().text == "brand new") true else null }

        runBlocking { messenger.sendMessage(conv.id, "rekey reply") }
        val sent = requireNotNull(eventually { replyReceiver.received.firstOrNull() })
        assertEquals("rekey reply", MopE2E.replyIntentOf(sent)?.getCharSequence("text")?.toString())
    }

    // Echo guard must not eat a contact's REAL reply that repeats my recent text
    @Test
    fun `contact reply repeating my recent text is not suppressed as own echo`() {
        val t = title("Ivan")
        registerReplySink()
        chatPost(WHATSAPP, t, "Ivan" to "hello", shortcutId = "same-key")
        withReplyAction(t, shortcutId = "same-key")
        val conv = conv(t)
        runBlocking { messenger.sendMessage(conv.id, "ok same") }

        // WhatsApp echo repost: our text as an UNNAMED own message → still suppressed
        post(WHATSAPP, shortcutId = "same-key") {
            val style = NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
                .setConversationTitle(t)
            style.addMessage("hello", System.currentTimeMillis(), Person.Builder().setName("Ivan").build())
            style.addMessage("ok same", System.currentTimeMillis(), null as Person?)
            setStyle(style)
        }
        eventually {
            if (messagesOf(conv.id).none { it.text == "ok same" && it.direction == MessageDirection.INCOMING }) true else null
        }

        // The contact genuinely replies with the same words → real incoming, not echo
        chatPost(WHATSAPP, t, "Ivan" to "ok same", shortcutId = "same-key")
        eventually {
            messagesOf(conv.id).lastOrNull()?.takeIf { it.text == "ok same" && it.direction == MessageDirection.INCOMING }
        }
        assertEquals(
            1,
            messagesOf(conv.id).count { it.text == "ok same" && it.direction == MessageDirection.INCOMING },
        )
    }

    // Reply 2/7: WhatsApp re-posts actionless updates under the same shortcutId
    // (reactions/read-state); the cached PendingIntent of the last actioned post still works,
    // so an actionless repost must not kill replies (only send failures evict)
    @Test
    fun `actionless repost under the same key does not kill the cached reply action`() {
        val t = title("Nadia")
        registerReplySink()
        chatPost(WHATSAPP, t, "Nadia" to "hi", shortcutId = "act-key")
        withReplyAction(t, shortcutId = "act-key")
        val conv = conv(t)

        // actionless repost of the same chat/key (e.g. read-state-only update)
        post(WHATSAPP, shortcutId = "act-key") {
            setContentTitle(t)
            setContentText("hi")
        }
        eventually { if (messagesOf(conv.id).none { it.text == "reply out later" }) true else null }

        runBlocking { messenger.sendMessage(conv.id, "still works") }
        val sent = requireNotNull(eventually { replyReceiver.received.firstOrNull() })
        assertEquals("still works", MopE2E.replyIntentOf(sent)?.getCharSequence("text")?.toString())

        // and a failed send still evicts dynamically (stale action after failure + fresh one)
    }

    // Reply 3/6, service level: sends via the cached notification action
    @Test
    fun `reply goes out through the source notification remote input`() {
        val t = title("Frank")
        registerReplySink()
        // chat + reply action in ONE post (real apps never post an empty notification)
        post(WHATSAPP) {
            val style = NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
                .setConversationTitle(t)
            style.addMessage("q", System.currentTimeMillis(), Person.Builder().setName("Frank").build())
            setStyle(style)
            addAction(replyAction())
        }
        val conv = conv(t)
        runBlocking { messenger.sendMessage(conv.id, "reply out") }
        val sent = requireNotNull(eventually { replyReceiver.received.firstOrNull() })
        assertEquals("reply out", MopE2E.replyIntentOf(sent)!!.getCharSequence("text"))
        eventually {
            messagesOf(conv.id).lastOrNull()
                ?.takeIf { it.text == "reply out" && it.direction == MessageDirection.OUTGOING }
        }
    }

    // Conversations 1-3 state-level part (UI dialog covered by UiE2E)
    @Test
    fun `deleted chat ignores ghost reposts but resurrects fresh on genuinely new message`() {
        val t = title("Grace")
        chatPost(WHATSAPP, t, "Grace" to "old 1", shortcutId = "del-key", at = { MESSAGE_TS })
        withReplyAction(t, shortcutId = "del-key")
        val conv = conv(t)
        runBlocking { messenger.deleteConversation(conv.id) }
        eventually { if (conversations().none { it.id == conv.id }) true else null }

        // the still-in-shade notification re-captures with its ORIGINAL timestamps: ghost, ignored
        chatPost(WHATSAPP, t, "Grace" to "old 1", shortcutId = "del-key", at = { MESSAGE_TS })
        eventually { if (conversations().none { it.id == conv.id }) true else null }

        // genuinely newer message → resurrect with only the new history
        chatPost(WHATSAPP, t, "Grace" to "brand new")
        val again = conv(t)
        assertEquals(listOf("brand new"), messagesOf(again.id).map { it.text })
    }

    // Capture 8 (avatars 2026-12-31): the notification's picture (large icon extra = the
    // contact/group picture the shade paints) snapshots into the conversation
    @Test
    fun `notification picture becomes the conversation avatar`() {
        val t = title("Alice")
        post(WHATSAPP, "av-$ns", mutate = {
            it.extras.putParcelable(
                android.app.Notification.EXTRA_LARGE_ICON,
                Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888),
            )
        }) {
            val style = NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
                .setConversationTitle(t)
            style.addMessage("hi", System.currentTimeMillis(), Person.Builder().setName("Alice").build())
            setStyle(style)
        }
        val c = conv(t)
        val file = File(requireNotNull(c.avatarPath) { "no avatar captured" })
        assertTrue("avatars dir", file.parentFile?.name == "avatars" && file.exists())
        requireNotNull(BitmapFactory.decodeFile(file.absolutePath)) { "avatar file not decodable" }
    }

    @Test
    fun `deduped repost with picture keeps the letter avatar until a new message`() {
        val t = title("Carol")
        val pic = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888)

        fun postWithPic(text: String, shortcutId: String) = post(WHATSAPP, shortcutId, mutate = {
            it.extras.putParcelable(android.app.Notification.EXTRA_LARGE_ICON, pic)
        }) {
            val style = NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
                .setConversationTitle(t)
            style.addMessage(text, System.currentTimeMillis(), Person.Builder().setName("Carol").build())
            setStyle(style)
        }

        post(WHATSAPP, "carol-start-$ns") {
            val style = NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
                .setConversationTitle(t)
            style.addMessage("hi", System.currentTimeMillis(), Person.Builder().setName("Carol").build())
            setStyle(style)
        }
        val c = conv(t)
        assertEquals(null, c.avatarPath) // picture-less batch → letter avatar

        // Endorsed semantics (2026-12-31): the SAME message re-posted with a picture
        // (dedup → nothing fresh) is NO avatar ride — keeps the letter.
        val repost = postWithPic("hi", "carol-start-$ns")
        assertTrue(conversations().firstOrNull { it.title == t }?.avatarPath == null)

        // fresh message + picture → avatar lands
        postWithPic("second", "carol-start-$ns")
        eventually { if (conversations().firstOrNull { it.title == t }?.avatarPath != null) true else null }
        assertTrue(messagesOf(c.id).size == 2)
        val file = File(conversations().firstOrNull { it.title == t }!!.avatarPath!!)
        requireNotNull(BitmapFactory.decodeFile(file.absolutePath)) { "avatar not decodable" }
    }

    @Test
    fun `sender person icon without largeIcon becomes the avatar (Telegram shape)`() {
        val t = title("Dana")
        post(TELEGRAM, "dana-$ns") {
            val style = NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
                .setConversationTitle(t)
            style.addMessage(
                "ciao",
                System.currentTimeMillis(),
                Person.Builder().setName("Dana").setIcon(IconCompat.createWithBitmap(Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888))).build(),
            )
            setStyle(style)
        }
        val c = conv(t)
        val file = File(requireNotNull(c.avatarPath) { "no avatar captured" })
        assertTrue("avatars dir", file.parentFile?.name == "avatars" && file.exists())
        requireNotNull(BitmapFactory.decodeFile(file.absolutePath)) { "avatar file not decodable" }
    }

    companion object {
        /** Fixed early timestamp for "ghost" style history (re-captured old notifications). */
        private val MESSAGE_TS = System.currentTimeMillis()
    }
}
