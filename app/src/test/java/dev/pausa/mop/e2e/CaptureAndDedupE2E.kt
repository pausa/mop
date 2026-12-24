package dev.pausa.mop.e2e

import android.app.PendingIntent
import android.content.Intent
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

    companion object {
        /** Fixed early timestamp for "ghost" style history (re-captured old notifications). */
        private val MESSAGE_TS = System.currentTimeMillis()
    }
}
